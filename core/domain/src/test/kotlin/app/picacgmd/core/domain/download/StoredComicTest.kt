package app.picacgmd.core.domain.download

import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadComicInfo
import app.picacgmd.core.data.db.DownloadEp
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.data.settings.AppSettings
import app.picacgmd.core.network.ComicInfo
import app.picacgmd.core.network.ComicSimple
import app.picacgmd.core.network.Ep
import app.picacgmd.core.network.PicaApi
import app.picacgmd.core.network.PicaImage
import app.picacgmd.core.network.PicaJson
import app.picacgmd.core.network.UserProfile
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.encodeToString
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import sun.misc.Unsafe

@OptIn(ExperimentalCoroutinesApi::class)
internal class StoredComicTest {
    private lateinit var apiServer: MockWebServer
    private lateinit var imageServer: MockWebServer
    private lateinit var client: OkHttpClient
    private lateinit var root: File
    private lateinit var dao: FakeDownloadDao
    private lateinit var settings: MutableStateFlow<AppSettings>

    @BeforeTest
    fun setUp() {
        apiServer = MockWebServer().apply { start() }
        imageServer = MockWebServer().apply {
            start()
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest) = imageResponse(IMAGE + request.url.encodedPath)
            }
        }
        client = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        root = Files.createTempDirectory("picacgmd-stored-comic-").toFile()
        dao = FakeDownloadDao()
        settings = MutableStateFlow(AppSettings.DEFAULT)
        answerComicRequests()
    }

    @AfterTest
    fun tearDown() {
        client.dispatcher.cancelAll()
        apiServer.close()
        imageServer.close()
        client.connectionPool.evictAll()
        client.dispatcher.executorService.shutdown()
        root.deleteRecursively()
    }

    @Test
    fun knownInformationAndWholeCatalogueAreAvailableBeforeAnyRequestWithoutSelectingMoreChapters() = runTest {
        val engine = engine(this)
        val manager = facade(engine)
        engine.enqueue(comic(), selected, catalogue = catalogue.reversed())

        val stored = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertTrue(stored.complete)
        assertTrue(stored.wholeCatalogue)
        assertEquals(comic(), stored.comic)
        assertEquals(catalogue, stored.eps)
        assertEquals(selected.map { it.id }, manager.observeChapters(COMIC).first().map { it.epId })
        assertEquals(0, apiServer.requestCount)
        assertEquals(0, imageServer.requestCount)
        assertEquals(0L, dao.getComicInfo(COMIC)?.checkedAt)
    }

    @Test
    fun aListDownloadStartsWithBasicsThenKeepsTheFullComicCatalogueCoverAndAvatar() = runTest {
        val engine = engine(this)
        val manager = facade(engine)
        engine.enqueue(simple(), selected)
        val queued = assertNotNull(dao.getComic(COMIC))
        val before = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertFalse(before.complete)
        assertFalse(before.wholeCatalogue)
        assertEquals(queued.createdAt, before.savedAtMillis)
        assertEquals("List title", before.comic.title)
        assertEquals(listOf("Tag"), before.comic.tags)
        assertEquals(0, before.comic.likesCount)
        assertNull(before.comic.creator)
        assertEquals(selected, before.eps)

        engine.runUntilIdle()

        val after = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertTrue(after.complete)
        assertTrue(after.wholeCatalogue)
        assertEquals(comic(), after.comic)
        assertEquals(catalogue, after.eps)
        assertNotNull(after.cover)
        val avatar = assertNotNull(after.avatar) as DownloadedFileLocation.OnDisk
        assertEquals(IMAGE + "/avatar.gif", avatar.file.readText())
        assertEquals(2, manager.observeChapters(COMIC).first().size)
        assertEquals(DownloadStatus.DONE, dao.getComic(COMIC)?.status)
        assertNull(dao.getComic(COMIC)?.error)
        assertEquals(2, engine.progress.value.totalPictures)
        assertEquals(2, engine.progress.value.completedPictures)
    }

    @Test
    fun failedInformationAndCatalogueRequestsDoNotRetryOrFailThePictures() = runTest {
        val informationRequests = AtomicInteger()
        val catalogueRequests = AtomicInteger()
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/comics/$COMIC" -> {
                    informationRequests.incrementAndGet()
                    failureResponse()
                }
                "/comics/$COMIC/eps" -> {
                    catalogueRequests.incrementAndGet()
                    failureResponse()
                }
                else -> pictureResponse(request)
            }
        }
        val engine = engine(this)
        engine.enqueue(simple().copy(thumb = null), selected.take(1))

        engine.runUntilIdle()

        assertEquals(1, informationRequests.get())
        assertEquals(1, catalogueRequests.get())
        assertEquals(DownloadStatus.DONE, dao.getComic(COMIC)?.status)
        assertNull(dao.getComic(COMIC)?.error)
        assertEquals(1, dao.getCounts(COMIC)?.completedPictures)
        assertEquals(0, engine.progress.value.failedComics)
        val stored = assertNotNull(facade(engine).observeStoredComic(COMIC).first())
        assertFalse(stored.complete)
        assertFalse(stored.wholeCatalogue)
    }

    @Test
    fun anAllChaptersDownloadReusesItsPagedCatalogueInsteadOfFetchingItAgain() = runTest {
        val catalogueRequests = AtomicInteger()
        answerComicRequests(catalogueRequests)
        val engine = engine(this)
        engine.enqueue(simple())

        engine.runUntilIdle()

        assertEquals(2, catalogueRequests.get())
        val stored = assertNotNull(facade(engine).observeStoredComic(COMIC).first())
        assertTrue(stored.complete)
        assertTrue(stored.wholeCatalogue)
        assertEquals(catalogue, stored.eps)
        assertEquals(5, dao.getCounts(COMIC)?.completedEps)
    }

    @Test
    fun refreshDoesNothingOutsideDownloadsAndPreservesCatalogueWhileReplacingMetadataAndAvatar() = runTest {
        val engine = engine(this)
        val manager = facade(engine)
        manager.refreshStoredComic(comic(), catalogue)
        assertNull(dao.getComicInfo(COMIC))
        assertEquals(0, imageServer.requestCount)

        engine.enqueue(comic(), selected, catalogue = catalogue)
        val changed = comic().copy(title = "Changed title", author = "Changed author", likesCount = 123)
        manager.refreshStoredComic(changed)
        manager.refreshStoredComic(changed)
        var stored = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertEquals(changed, stored.comic)
        assertEquals(catalogue, stored.eps)
        assertEquals("Changed title", dao.getComic(COMIC)?.title)
        assertEquals("Changed author", dao.getComic(COMIC)?.author)
        assertEquals(1, imageServer.requestCount)

        val anotherAvatar = changed.copy(creator = changed.creator?.copy(avatar = PicaImage("images", "other.gif")))
        manager.refreshStoredComic(anotherAvatar)
        stored = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertEquals(2, imageServer.requestCount)
        assertEquals(IMAGE + "/other.gif", (assertNotNull(stored.avatar) as DownloadedFileLocation.OnDisk).file.readText())
        assertEquals(DownloadStatus.QUEUED, dao.getComic(COMIC)?.status)
        assertEquals(2, manager.observeChapters(COMIC).first().size)
    }

    @Test
    fun deletionRemovesTheStoredInformationAndAvatarAndTheComicImmediatelyStopsBeingObservable() = runTest {
        val engine = engine(this)
        val manager = facade(engine)
        engine.enqueue(comic(), selected, catalogue = catalogue)
        manager.refreshStoredComic(comic())
        val avatar = (assertNotNull(manager.observeStoredComic(COMIC).first()?.avatar) as DownloadedFileLocation.OnDisk).file
        assertTrue(avatar.isFile)
        dao.transitionComic(COMIC, DownloadStatus.DELETING, updatedAt = 1)
        assertNull(manager.observeStoredComic(COMIC).first())

        engine.delete(COMIC)

        assertNull(dao.getComic(COMIC))
        assertNull(dao.getComicInfo(COMIC))
        assertFalse(avatar.exists())
        assertNull(manager.observeStoredComic(COMIC).first())
    }

    @Test
    fun corruptInformationAndCatalogueFallBackToTheDownloadWithoutCrashing() = runTest {
        val engine = engine(this)
        engine.enqueue(comic(), selected, catalogue = catalogue)
        val row = assertNotNull(dao.getComic(COMIC))
        dao.upsertComicInfo(DownloadComicInfo(COMIC, infoJson = "{broken", epsJson = "{broken", savedAt = 99))

        val stored = assertNotNull(facade(engine).observeStoredComic(COMIC).first())

        assertFalse(stored.complete)
        assertFalse(stored.wholeCatalogue)
        assertEquals(row.createdAt, stored.savedAtMillis)
        assertEquals(row.title, stored.comic.title)
        assertEquals(selected, stored.eps)
        assertEquals(0, stored.comic.likesCount)
    }

    @Test
    fun observingAStoredComicTracksAddedChaptersRefreshedInformationAndDeletion() = runTest {
        val engine = engine(this)
        val manager = facade(engine)
        val seen = mutableListOf<StoredComic?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            manager.observeStoredComic(COMIC).collect { seen += it }
        }
        runCurrent()
        assertNull(seen.last())
        engine.enqueue(simple(), selected)
        runCurrent()
        assertEquals(selected, assertNotNull(seen.last()).eps)
        dao.upsertEps(listOf(DownloadEp("ep-3", COMIC, 3, "Chapter 3")))
        runCurrent()
        assertEquals(catalogue.take(3), assertNotNull(seen.last()).eps)
        manager.refreshStoredComic(comic(), catalogue)
        runCurrent()
        assertTrue(assertNotNull(seen.last()).complete)
        assertEquals(catalogue, assertNotNull(seen.last()).eps)
        dao.transitionComic(COMIC, DownloadStatus.DELETING, updatedAt = 1)
        runCurrent()
        assertNull(seen.last())
    }

    @Test
    fun unreadableDocumentStorageDoesNotHideTheComicOrThrowFromItsFlow() = runTest {
        val access = FakeDownloadTreeAccess()
        val files = DownloadFileStore({ root }, { root }, { File(root, "staging") }) { TreeDownloadBackend(access) }
        settings.value = settings.value.copy(downloadTreeUri = FakeDownloadTreeAccess.TREE)
        val engine = engine(this, files)
        engine.enqueue(comic(), selected, catalogue = catalogue)
        engine.runUntilIdle()
        val manager = facade(engine)
        assertTrue(assertNotNull(manager.observeStoredComic(COMIC).first()).avatar is DownloadedFileLocation.Document)
        access.readable = false

        val stored = assertNotNull(manager.observeStoredComic(COMIC).first())

        assertTrue(stored.complete)
        assertEquals(comic(), stored.comic)
        assertNull(stored.cover)
        assertNull(stored.avatar)
    }

    @Test
    fun anInformationWriteFailureDoesNotFailEnqueueRefreshOrTheDownload() = runTest {
        dao.comicInfoWriteFailure = IOException("storage full")
        val engine = engine(this)
        engine.enqueue(comic(), selected, catalogue = catalogue)
        val manager = facade(engine)
        manager.refreshStoredComic(comic(), catalogue)
        assertFalse(assertNotNull(manager.observeStoredComic(COMIC).first()).complete)

        engine.runUntilIdle()

        assertEquals(DownloadStatus.DONE, dao.getComic(COMIC)?.status)
        assertNull(dao.getComic(COMIC)?.error)
        assertEquals(2, dao.getCounts(COMIC)?.completedPictures)
    }

    @Test
    fun pausingDuringInformationFetchingDoesNotStoreLateInformationOrChangeThePause() = runTest {
        val entered = CompletableDeferred<Unit>()
        val release = CountDownLatch(1)
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/comics/$COMIC") {
                    entered.complete(Unit)
                    check(release.await(10, TimeUnit.SECONDS))
                    return infoResponse()
                }
                return pictureResponse(request)
            }
        }
        val engine = engine(this)
        engine.enqueue(simple(), selected.take(1))
        val worker = launch { engine.runUntilIdle() }
        try {
            entered.await()
            engine.pause(COMIC)
        } finally {
            release.countDown()
        }
        worker.join()

        assertEquals(DownloadStatus.PAUSED, dao.getComic(COMIC)?.status)
        assertFalse(assertNotNull(facade(engine).observeStoredComic(COMIC).first()).complete)
        assertNull(dao.getComicInfo(COMIC))
        assertEquals(0, imageServer.requestCount)
    }

    @Test
    fun startupCompletesLegacyDownloadsOnceWithoutAddingChaptersOrChangingQueueState() = runTest {
        val manager = facade(engine(this))
        val legacy = DownloadComic(COMIC, "Old title", status = DownloadStatus.DONE,
            completedEpCount = 1, completedPictureCount = 20, downloadedBytes = 1234, completedAt = 10)
        dao.upsertComic(legacy)
        val chapter = DownloadEp("ep-1", COMIC, 1, "Chapter 1", status = DownloadStatus.DONE)
        dao.upsertEps(listOf(chapter))

        assertEquals(1, manager.completeStoredComics())

        val stored = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertTrue(stored.complete)
        assertTrue(stored.wholeCatalogue)
        assertEquals(comic(), stored.comic)
        assertEquals(catalogue, stored.eps)
        assertNotNull(stored.avatar)
        assertTrue(assertNotNull(dao.getComicInfo(COMIC)).checkedAt > 0)
        assertEquals(listOf(chapter), manager.observeChapters(COMIC).first())
        val updated = assertNotNull(dao.getComic(COMIC))
        assertEquals(legacy.copy(title = comic().title, author = comic().author, description = comic().description,
            categoriesJson = PicaJson.encodeToString(comic().categories), tagsJson = PicaJson.encodeToString(comic().tags)), updated)

        assertEquals(3, apiServer.requestCount)
        assertEquals(0, manager.completeStoredComics())
        assertEquals(3, apiServer.requestCount)
    }

    @Test
    fun startupCompletesAnEpisodesOnlyDownloadWithoutRefetchingItsCatalogue() = runTest {
        val manager = facade(engine(this))
        dao.upsertComic(DownloadComic(COMIC, "Old title", status = DownloadStatus.PAUSED))
        dao.upsertComicInfo(DownloadComicInfo(COMIC, epsJson = PicaJson.encodeToString(catalogue)))

        assertEquals(1, manager.completeStoredComics())

        val stored = assertNotNull(manager.observeStoredComic(COMIC).first())
        assertTrue(stored.complete)
        assertTrue(stored.wholeCatalogue)
        assertEquals(catalogue, stored.eps)
        assertEquals(DownloadStatus.PAUSED, dao.getComic(COMIC)?.status)
        assertEquals(1, apiServer.requestCount)
    }

    @Test
    fun startupRecordsServerRejectionAndStillCompletesTheNextDownload() = runTest {
        val manager = facade(engine(this))
        dao.upsertComic(DownloadComic("gone", "Gone", createdAt = 1))
        dao.upsertComic(DownloadComic(COMIC, "Old title", createdAt = 2))
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = when (request.url.encodedPath) {
                "/comics/gone" -> MockResponse.Builder().code(404).body("""{"code":404}""").build()
                "/comics/$COMIC" -> infoResponse()
                "/comics/$COMIC/eps" -> apiResponse("""{"eps":{"docs":${PicaJson.encodeToString(catalogue)},"pages":1}}""")
                else -> error("Unexpected request: ${request.url}")
            }
        }

        assertEquals(1, manager.completeStoredComics())

        assertFalse(assertNotNull(manager.observeStoredComic("gone").first()).complete)
        assertTrue(assertNotNull(dao.getComicInfo("gone")).checkedAt > 0)
        assertTrue(assertNotNull(manager.observeStoredComic(COMIC).first()).complete)
        assertEquals(3, apiServer.requestCount)
        assertEquals(0, manager.completeStoredComics())
        assertEquals(3, apiServer.requestCount)
    }

    @Test
    fun startupStopsAtTransportFailureAndTriesThatDownloadAgainOnTheNextPass() = runTest {
        val manager = facade(engine(this))
        dao.upsertComic(DownloadComic(COMIC, "Old title", createdAt = 1))
        dao.upsertComic(DownloadComic("later", "Later", createdAt = 2))
        dao.upsertComicInfo(DownloadComicInfo(COMIC, epsJson = PicaJson.encodeToString(catalogue)))
        val firstRequest = AtomicInteger()
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/comics/$COMIC" -> if (firstRequest.incrementAndGet() == 1) {
                    MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build()
                } else infoResponse()
                "/comics/later" -> MockResponse.Builder().code(404).body("""{"code":404}""").build()
                else -> error("Unexpected request: ${request.url}")
            }
        }

        assertEquals(0, manager.completeStoredComics())

        assertEquals(0L, dao.getComicInfo(COMIC)?.checkedAt)
        assertNull(dao.getComicInfo("later"))
        assertEquals(1, apiServer.requestCount)
        assertEquals(1, manager.completeStoredComics())
        assertEquals(3, apiServer.requestCount)
    }

    private fun engine(scope: TestScope, files: DownloadFileStore = DownloadFileStore(root)) = DownloadEngine(
        apiProvider = { PicaApi(baseUrl = apiServer.url("/").toString(), client = client) },
        imageClientProvider = { client }, dao = dao, settings = settings,
        network = MutableStateFlow(DownloadNetworkState(connected = true, unmetered = true)),
        files = files, imageUrlProvider = { imageServer.url("/${it.path}").toString() },
        retryPolicy = DownloadRetryPolicy(jitter = { 0 }),
        ioDispatcher = StandardTestDispatcher(scope.testScheduler),
        nowMillis = { scope.testScheduler.currentTime }, progressClockMillis = { scope.testScheduler.currentTime },
    )

    private fun facade(engine: DownloadEngine): DownloadManager {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        return (unsafe.allocateInstance(DownloadManager::class.java) as DownloadManager).apply {
            DownloadManager::class.java.getDeclaredField("dao").apply { isAccessible = true }.set(this, dao)
            DownloadManager::class.java.getDeclaredField("engine").apply { isAccessible = true }.set(this, engine)
        }
    }

    private fun answerComicRequests(catalogueRequests: AtomicInteger = AtomicInteger()) {
        apiServer.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/comics/$COMIC" -> infoResponse()
                "/comics/$COMIC/eps" -> {
                    catalogueRequests.incrementAndGet()
                    val page = request.url.queryParameter("page")?.toInt() ?: 1
                    val eps = if (page == 1) catalogue.take(3) else catalogue.drop(3)
                    apiResponse("""{"eps":{"docs":${PicaJson.encodeToString(eps)},"pages":2}}""")
                }
                else -> pictureResponse(request)
            }
        }
    }

    private fun pictureResponse(request: RecordedRequest): MockResponse {
        val order = request.url.encodedPath.substringAfter("/order/").substringBefore('/').toIntOrNull()
            ?: return failureResponse()
        return apiResponse("""{"pages":{"docs":[{"_id":"picture-$order","media":{"fileServer":"images","path":"page-$order.gif"}}],"pages":1}}""")
    }

    private fun infoResponse() = apiResponse("""{"comic":${PicaJson.encodeToString(comic())}}""")
    private fun apiResponse(data: String) = MockResponse.Builder().body("""{"code":200,"data":$data}""").build()
    private fun failureResponse() = MockResponse.Builder().code(500).body("""{"code":500,"message":"unavailable"}""").build()
    private fun imageResponse(body: String) = MockResponse.Builder().addHeader("Content-Type", "image/gif").body(body).build()

    private fun simple() = ComicSimple(COMIC, "List title", "Author", categories = listOf("Category"),
        thumb = PicaImage("images", "cover.gif"), likesCount = 91, tags = listOf("Tag"))

    private fun comic() = ComicInfo(
        id = COMIC, title = "Full title", author = "Author", pagesCount = 50, epsCount = 5,
        finished = true, categories = listOf("Category"), thumb = PicaImage("images", "cover.gif"), likesCount = 91,
        creator = UserProfile(id = "uploader", name = "Uploader", level = 8, avatar = PicaImage("images", "avatar.gif")),
        description = "Description", chineseTeam = "Team", tags = listOf("Tag"), updatedAt = "2026-11-20",
        allowDownload = true, viewsCount = 1234, isFavourite = true, isLiked = true,
    )

    companion object {
        private const val COMIC = "comic"
        private const val IMAGE = "GIF89aimage"
        private val catalogue = (1..5).map { Ep("ep-$it", "Chapter $it", it) }
        private val selected = catalogue.take(2)
    }
}
