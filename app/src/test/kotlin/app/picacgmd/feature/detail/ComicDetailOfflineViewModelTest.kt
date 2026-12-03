package app.picacgmd.feature.detail

import androidx.lifecycle.viewModelScope
import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadEp
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.domain.download.DownloadedFileLocation
import app.picacgmd.core.domain.download.StoredComic
import app.picacgmd.core.network.ComicInfo
import app.picacgmd.core.network.Ep
import app.picacgmd.core.network.UserProfile
import app.picacgmd.testing.MainDispatcherRule
import app.picacgmd.testing.TestAppEnvironment
import app.picacgmd.testing.TestPicaServer
import app.picacgmd.testing.awaitRealTime
import app.picacgmd.testing.awaitValue
import app.picacgmd.testing.failureResponse
import app.picacgmd.testing.respondWith
import app.picacgmd.testing.successResponse
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Rule

@OptIn(ExperimentalCoroutinesApi::class)
internal class ComicDetailOfflineViewModelTest {
    @get:Rule val main = MainDispatcherRule()
    private val pica = TestPicaServer()

    @AfterTest fun closeServer() = pica.close()

    @Test
    fun onlineLoadForDownloadedComicRefreshesStoredComicWithComicAndEps() = runTest {
        pica.respondWith { standardResponse(it.url.encodedPath) }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val downloads = FakeDetailDownloads(
            comic = DownloadComic(comicId = "comic", title = "Stored", status = DownloadStatus.DONE),
            stored = storedComic(complete = true),
        )
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        try {
            testScheduler.runCurrent()
            val ready = viewModel.state.awaitValue { it.commentsLoaded }
            assertFalse(ready.offline)
            assertEquals("Online Comic", ready.comic?.title)
            assertEquals(listOf("ep1", "ep2"), ready.eps?.map { it.id })
            val finalRefresh = downloads.refreshes.lastOrNull { it.second != null }
            assertNotNull(finalRefresh, "Expected refreshStoredComic(comic, eps) to be called")
            assertEquals("Online Comic", finalRefresh.first.title)
            assertEquals(listOf("ep1", "ep2"), finalRefresh.second?.map { it.id })
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun onlineLoadFailureWithStoredComicShowsOfflineStateWithoutFullScreenError() = runTest {
        pica.respondWith { MockResponse.Builder().code(404).body("""{"code":404,"message":"not found"}""").build() }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val coverFile = File("/tmp/fake-cover")
        val avatarFile = File("/tmp/fake-avatar")
        val downloads = FakeDetailDownloads(
            comic = DownloadComic(comicId = "comic", title = "Stored Comic", status = DownloadStatus.DONE),
            stored = storedComic(
                complete = true,
                savedAtMillis = 1_763_424_000_000L,
                cover = DownloadedFileLocation.OnDisk(coverFile),
                avatar = DownloadedFileLocation.OnDisk(avatarFile),
            ),
        )
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        try {
            testScheduler.runCurrent()
            val state = viewModel.state.awaitValue { !it.loading }
            assertTrue(state.offline)
            assertNull(state.error)
            assertTrue(state.storedComplete)
            assertEquals(1_763_424_000_000L, state.savedAtMillis)
            assertEquals("Stored Comic", state.comic?.title)
            assertEquals(listOf("ep1", "ep2"), state.eps?.map { it.id })
            assertEquals(coverFile.toURI().toString(), state.localCover)
            assertEquals(avatarFile.toURI().toString(), state.localAvatar)
            assertTrue(state.recommendations.isEmpty())
            assertTrue(state.comments.isEmpty())
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun onlineLoadFailureWithoutStoredComicEmitsNormalErrorState() = runTest {
        pica.respondWith { failureResponse() }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val downloads = FakeDetailDownloads(comic = null, stored = null)
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        try {
            testScheduler.runCurrent()
            val state = viewModel.state.awaitValue { !it.loading }
            assertFalse(state.offline)
            assertNull(state.comic)
            assertNotNull(state.error)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun retryingFromOfflineWhenOnlineReturnsSwitchesToOnlineAndRefreshesStoredCopy() = runTest {
        var online = false
        pica.respondWith { request ->
            if (!online) failureResponse() else standardResponse(request.url.encodedPath)
        }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val downloads = FakeDetailDownloads(
            comic = DownloadComic(comicId = "comic", title = "Stored Comic", status = DownloadStatus.DONE),
            stored = storedComic(complete = false, savedAtMillis = 1_763_000_000_000L),
        )
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        try {
            testScheduler.runCurrent()
            val offlineState = viewModel.state.awaitValue { !it.loading && it.offline }
            assertFalse(offlineState.storedComplete)
            assertEquals("Stored Comic", offlineState.comic?.title)

            online = true
            viewModel.load()
            val onlineState = viewModel.state.awaitValue { !it.offline && it.commentsLoaded }
            assertNull(onlineState.error)
            assertTrue(onlineState.storedComplete)
            assertEquals("Online Comic", onlineState.comic?.title)
            assertEquals(listOf("ep1", "ep2"), onlineState.eps?.map { it.id })
            assertEquals(listOf("rec1"), onlineState.recommendations.map { it.id })
            val refreshed = downloads.refreshes.lastOrNull { it.second != null }
            assertNotNull(refreshed)
            assertEquals("Online Comic", refreshed.first.title)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun retryingFromOfflineWhenStillOfflineKeepsOfflinePageAndEmitsErrorMessage() = runTest {
        pica.respondWith { failureResponse() }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val downloads = FakeDetailDownloads(
            comic = DownloadComic(comicId = "comic", title = "Stored Comic", status = DownloadStatus.DONE),
            stored = storedComic(complete = true, savedAtMillis = 1_763_424_000_000L),
        )
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.toList(messages) }
        try {
            testScheduler.runCurrent()
            viewModel.state.awaitValue { !it.loading && it.offline }
            assertTrue(messages.isEmpty())

            val firstMessage = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.first() }
            viewModel.load()
            val message = awaitRealTime { firstMessage.await() }
            viewModel.state.awaitValue { !it.retryingOnline }
            val state = viewModel.state.value
            assertTrue(state.offline)
            assertNull(state.error)
            assertEquals("Stored Comic", state.comic?.title)
            assertEquals("failure", message)
            assertEquals(listOf("failure"), messages)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun downloadControlMethodsForwardToDownloadsAndSurfaceFailuresAsMessages() = runTest {
        pica.respondWith { standardResponse(it.url.encodedPath) }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val downloads = FakeDetailDownloads(
            comic = DownloadComic(comicId = "comic", title = "Online Comic", status = DownloadStatus.RUNNING),
            chapters = listOf(
                DownloadEp("ep1", "comic", 1, "第 1 话", status = DownloadStatus.DONE),
                DownloadEp("ep2", "comic", 2, "第 2 话", status = DownloadStatus.FAILED, error = "连接超时"),
            ),
            stored = storedComic(complete = true),
        )
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        val messages = mutableListOf<String>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.messages.toList(messages) }
        try {
            testScheduler.runCurrent()
            viewModel.state.awaitValue { it.commentsLoaded }
            val dl = viewModel.download.awaitValue { it.hasDownload && it.chapters.size == 2 }
            assertEquals(1, dl.failedChapterCount)
            assertEquals("连接超时", dl.firstFailureReason)

            viewModel.pauseDownload()
            viewModel.resumeDownload()
            viewModel.retryFailedDownloads()
            viewModel.retryChapterDownload("ep2")
            viewModel.deleteChapterDownload("ep1")
            viewModel.deleteDownload()
            testScheduler.runCurrent()
            assertEquals(
                listOf("pause:comic", "resume:comic", "retryFailed:comic", "retryChapter:ep2", "deleteChapter:ep1", "delete:comic"),
                downloads.actions,
            )

            downloads.failNextAction = IllegalStateException("disk busy")
            viewModel.deleteDownload()
            testScheduler.runCurrent()
            assertEquals(listOf("disk busy"), messages)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    @Test
    fun offlineModeIgnoresLikeAndFavouriteToggles() = runTest {
        pica.respondWith { failureResponse() }
        val environment = TestAppEnvironment(pica, backgroundScope)
        val downloads = FakeDetailDownloads(
            comic = DownloadComic(comicId = "comic", title = "Stored Comic", status = DownloadStatus.DONE),
            stored = storedComic(complete = true),
        )
        val viewModel = ComicDetailViewModel(environment.container, "comic", downloads)
        try {
            testScheduler.runCurrent()
            viewModel.state.awaitValue { !it.loading && it.offline }
            val callsBefore = pica.requestCount

            viewModel.toggleLike()
            viewModel.toggleFavourite()
            testScheduler.runCurrent()

            assertEquals(callsBefore, pica.requestCount)
            assertFalse(viewModel.state.value.liking)
            assertFalse(viewModel.state.value.favouriting)
        } finally {
            viewModel.viewModelScope.cancel()
        }
    }

    private fun storedComic(
        complete: Boolean,
        savedAtMillis: Long = 1_763_424_000_000L,
        cover: DownloadedFileLocation? = null,
        avatar: DownloadedFileLocation? = null,
    ) = StoredComic(
        comic = ComicInfo(
            id = "comic",
            title = "Stored Comic",
            author = "白川凪",
            chineseTeam = if (complete) "晨光汉化组" else "",
            creator = if (complete) UserProfile(id = "u1", name = "鹿角面包", level = 12, title = "见习骑士") else null,
            description = "离线简介",
            categories = listOf("全彩"),
            tags = listOf("列车"),
            pagesCount = if (complete) 214 else 0,
            epsCount = if (complete) 2 else 0,
            likesCount = if (complete) 124 else 0,
            viewsCount = if (complete) 862 else 0,
            isLiked = complete,
            isFavourite = complete,
            finished = complete,
            updatedAt = if (complete) "2026-11-12T08:00:00.000Z" else null,
        ),
        eps = listOf(Ep("ep1", "第 1 话", 1), Ep("ep2", "第 2 话", 2)),
        complete = complete,
        wholeCatalogue = complete,
        savedAtMillis = savedAtMillis,
        cover = cover,
        avatar = avatar,
    )

    private fun standardResponse(path: String) = successResponse(when (path) {
        "/comics/comic" -> """{"comic":{"_id":"comic","title":"Online Comic","likesCount":9,"epsCount":2}}"""
        "/comics/comic/eps" -> """{"eps":{"docs":[{"_id":"ep2","title":"第 2 话","order":2},{"_id":"ep1","title":"第 1 话","order":1}],"page":1,"pages":1}}"""
        "/comics/comic/recommendation" -> """{"comics":[{"_id":"rec1","title":"Rec"}]}"""
        "/comics/comic/comments" -> """{"topComments":[],"comments":{"docs":[],"page":1,"pages":1}}"""
        else -> error("Unexpected request $path")
    })

    private class FakeDetailDownloads(
        comic: DownloadComic? = null,
        chapters: List<DownloadEp> = emptyList(),
        stored: StoredComic? = null,
        waiting: Boolean = false,
    ) : DetailDownloads {
        val comicFlow = MutableStateFlow(comic)
        val chaptersFlow = MutableStateFlow(chapters)
        val storedFlow = MutableStateFlow(stored)
        override val waitingForUnmetered = MutableStateFlow(waiting)
        val refreshes = mutableListOf<Pair<ComicInfo, List<Ep>?>>()
        val actions = mutableListOf<String>()
        var failNextAction: Exception? = null

        override fun observeComic(comicId: String): Flow<DownloadComic?> = comicFlow
        override fun observeChapters(comicId: String): Flow<List<DownloadEp>> = chaptersFlow
        override fun observeStoredComic(comicId: String): Flow<StoredComic?> = storedFlow
        override suspend fun refreshStoredComic(comic: ComicInfo, eps: List<Ep>?) {
            refreshes += comic to eps
        }

        private fun record(entry: String) {
            failNextAction?.let { err ->
                failNextAction = null
                throw err
            }
            actions += entry
        }

        override suspend fun pause(comicId: String) = record("pause:$comicId")
        override suspend fun resume(comicId: String) = record("resume:$comicId")
        override suspend fun retryFailed(comicId: String) = record("retryFailed:$comicId")
        override suspend fun retryChapter(epId: String) = record("retryChapter:$epId")
        override suspend fun delete(comicId: String) = record("delete:$comicId")
        override suspend fun deleteChapter(epId: String) = record("deleteChapter:$epId")
    }
}
