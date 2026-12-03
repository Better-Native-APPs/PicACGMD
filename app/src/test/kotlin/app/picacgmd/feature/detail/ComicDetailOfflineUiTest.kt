package app.picacgmd.feature.detail

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import app.picacgmd.R
import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadComicInfo
import app.picacgmd.core.data.db.DownloadCounts
import app.picacgmd.core.data.db.DownloadDao
import app.picacgmd.core.data.db.DownloadEp
import app.picacgmd.core.data.db.DownloadPicture
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.data.settings.AppSettings
import app.picacgmd.core.domain.download.DownloadManager
import app.picacgmd.core.network.ComicInfo
import app.picacgmd.core.network.Ep
import app.picacgmd.core.network.PicaApi
import app.picacgmd.testing.ComposeHostRule
import app.picacgmd.testing.failureResponse
import app.picacgmd.testing.respondWith
import app.picacgmd.testing.successResponse
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = DetailTestApplication::class, sdk = [29], qualifiers = "w412dp-h1600dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComicDetailOfflineUiTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ComposeHostRule()).around(composeRule)

    private val fixture = DetailTestFixture()
    private val actions = mutableListOf<String>()
    private val reads = mutableListOf<Pair<Int, Int>>()
    private val offlineReads = mutableListOf<Int?>()

    @After fun closeFixture() = fixture.close()

    @Test
    fun offlineCompleteDownloadShowsOfflineStripDisabledLikeAndFavDownloadMenuDimmedChaptersAndFooter() {
        val savedAt = 1_763_424_000_000L
        val expectedDate = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(savedAt))
        val comic = detailComic.copy(
            isLiked = true,
            isFavourite = true,
            finished = true,
            epsCount = 3,
            pagesCount = 60,
            description = "离线保存的简介",
        )
        val eps = detailChapters(3)
        val dlComic = DownloadComic(
            comicId = comic.id,
            title = comic.title,
            status = DownloadStatus.DONE,
            selectedEpCount = 2,
            completedEpCount = 2,
            downloadedBytes = 96L * 1024L * 1024L,
        )
        val dlEps = mapOf(
            "chapter-1" to DownloadEp("chapter-1", comic.id, 1, "第 1 话", status = DownloadStatus.DONE),
            "chapter-2" to DownloadEp("chapter-2", comic.id, 2, "第 2 话", status = DownloadStatus.DONE),
        )

        composeBody(
            comic = comic,
            state = DetailState(
                loading = false,
                comic = comic,
                eps = eps,
                offline = true,
                storedComplete = true,
                savedAtMillis = savedAt,
            ),
            library = LibraryState(downloadedEpIds = setOf("chapter-1", "chapter-2")),
            download = DetailDownloadState(comic = dlComic, chapters = dlEps),
        )

        // Offline strip with saved date and Retry button
        composeRule.onNodeWithText("离线 · 信息保存于 $expectedDate").assertIsDisplayed()
        composeRule.onNodeWithText("重试").assertIsDisplayed().performClick()
        assertTrue("retryOnline" in actions)

        // Stats row & finished badge are still present for complete stored comic
        composeRule.onNodeWithText(detailString(R.string.comics_finished)).assertIsDisplayed()
        composeRule.onNodeWithText(detailString(R.string.comics_pages_eps, 60, 3)).assertIsDisplayed()

        // Like & Favourite disabled, still showing liked/favourited state
        composeRule.onNodeWithContentDescription(detailString(R.string.detail_liked)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(detailString(R.string.detail_favourited)).assertIsNotEnabled()

        // Subscribe still enabled
        composeRule.onNodeWithContentDescription(detailString(R.string.detail_subscribe)).assertIsEnabled().performClick()
        assertTrue("subscribe" in actions)

        // Fourth button shows 「已下载」 and opens download menu
        composeRule.onNode(
            hasContentDescription("已下载") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
        ).assertIsEnabled().performClick()
        composeRule.onNodeWithText("补充章节").assertIsDisplayed().assertIsNotEnabled()
        composeRule.onNodeWithText("需要联网", useUnmergedTree = true).assertIsDisplayed()
        composeRule.onNodeWithText("删除下载").assertIsDisplayed().assertIsEnabled()
        composeRule.onNodeWithText("已下载 2/2 话", substring = true, useUnmergedTree = true).assertIsDisplayed()

        // Delete confirmation dialog keeps existing wording
        composeRule.onNodeWithText("删除下载").performClick()
        composeRule.onNodeWithText("删除「${comic.title}」？").assertIsDisplayed()
        composeRule.onNodeWithText("移出下载队列并删除这本漫画的全部已下载文件").assertIsDisplayed()
        composeRule.onNode(hasText("删除") and hasAnyAncestor(isDialog())).performClick()
        assertTrue("deleteDownload" in actions)

        // Chapters: downloaded opens offline reader, non-downloaded triggers unavailable callback
        composeRule.onNodeWithText("第 1 话").performClick()
        assertEquals(listOf<Int?>(1), offlineReads)
        composeRule.onNodeWithText("第 3 话").performClick()
        assertTrue("unavailableChapter" in actions)
        assertEquals(listOf<Int?>(1), offlineReads)

        // Bottom primary read button calls onReadDownloaded(null)
        composeRule.onNodeWithText(detailString(R.string.detail_start_reading)).performClick()
        assertEquals(listOf<Int?>(1, null), offlineReads)

        // Offline footer replaces recommendations & comments
        scrollTo("联网后显示相关推荐和评论")
        composeRule.onNodeWithText("联网后显示相关推荐和评论").assertIsDisplayed()
        composeRule.onNodeWithText(detailString(R.string.detail_recommend)).assertDoesNotExist()
        composeRule.onNodeWithText(detailString(R.string.detail_comments_all)).assertDoesNotExist()
    }

    @Test
    fun offlineOldIncompleteDownloadOmitsStatsUploaderTeamFinishedBadgeAndNeverShowsUnknown() {
        val oldComic = ComicInfo(
            id = "old-comic",
            title = "灯塔看守人",
            author = "远野朔",
            description = "看守人每晚点亮灯塔。",
            categories = listOf("悬疑"),
            tags = listOf("灯塔"),
            finished = false,
            pagesCount = 0,
            epsCount = 0,
            likesCount = 0,
            viewsCount = 0,
        )
        val eps = listOf(Ep("e1", "第 1 话 雾", 1), Ep("e2", "第 2 话 交班", 2))
        val dlComic = DownloadComic(comicId = oldComic.id, title = oldComic.title, status = DownloadStatus.DONE, selectedEpCount = 2, completedEpCount = 2)

        composeBody(
            comic = oldComic,
            state = DetailState(
                loading = false,
                comic = oldComic,
                eps = eps,
                offline = true,
                storedComplete = false,
                savedAtMillis = 1_759_449_600_000L,
            ),
            library = LibraryState(downloadedEpIds = setOf("e1", "e2")),
            download = DetailDownloadState(
                comic = dlComic,
                chapters = eps.associate { it.id to DownloadEp(it.id, oldComic.id, it.order, it.title, status = DownloadStatus.DONE) },
            ),
        )

        composeRule.onNodeWithText("灯塔看守人").assertIsDisplayed()
        composeRule.onNodeWithText("远野朔").assertIsDisplayed()
        composeRule.onNodeWithText("看守人每晚点亮灯塔。").assertIsDisplayed()
        composeRule.onNodeWithText("第 1 话 雾").assertIsDisplayed()
        composeRule.onNodeWithText("第 2 话 交班").assertIsDisplayed()

        // Missing blocks are omitted and never show 「未知」
        composeRule.onNodeWithText(detailString(R.string.comics_finished)).assertDoesNotExist()
        composeRule.onNodeWithText(detailString(R.string.comics_pages_eps, 0, 0)).assertDoesNotExist()
        composeRule.onNodeWithText(detailString(R.string.detail_team), useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText(detailString(R.string.detail_uploader), useUnmergedTree = true).assertDoesNotExist()
        composeRule.onNodeWithText("未知", substring = true, useUnmergedTree = true).assertDoesNotExist()

        // Like and favourite are disabled & unhighlighted
        composeRule.onNodeWithContentDescription(detailString(R.string.detail_like)).assertIsNotEnabled()
        composeRule.onNodeWithContentDescription(detailString(R.string.detail_favourite)).assertIsNotEnabled()
    }

    @Test
    fun fourthButtonDisplaysAllFiveAppearancesAcrossDownloadStatuses() {
        var dlState by mutableStateOf(DetailDownloadState())
        composeRule.setContent {
            fixture.Content {
                DetailBody(
                    comic = detailComic,
                    preferences = AppSettings(),
                    state = DetailState(loading = false, comic = detailComic, eps = detailChapters(2), commentsLoaded = true),
                    library = LibraryState(),
                    download = dlState,
                    onBack = {},
                    onRead = { _, _ -> },
                    onLike = {},
                    onFavourite = {},
                    onSubscribe = {},
                    onDownload = {},
                    onCategoryClick = {},
                    onTagClick = {},
                    onAuthorClick = {},
                    onTeamClick = {},
                    onCreatorClick = { _, _ -> },
                    onComicClick = {},
                    onOpenComments = {},
                    onRetryEps = {},
                    hiddenKeywords = emptyList(),
                    onToggleKeyword = {},
                    showTagFavourites = false,
                    favouriteTags = emptySet(),
                    onToggleTagFavourite = {},
                )
            }
        }

        // 1. Not downloaded -> 「下载」
        composeRule.onNodeWithContentDescription("下载").assertIsDisplayed()

        // 2. Running / Queued / Waiting -> 「下载中」
        composeRule.runOnIdle {
            dlState = DetailDownloadState(comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.RUNNING))
        }
        composeRule.onNodeWithContentDescription("下载中").assertIsDisplayed()

        composeRule.runOnIdle {
            dlState = DetailDownloadState(
                comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.QUEUED),
                waitingForUnmetered = true,
            )
        }
        composeRule.onNodeWithContentDescription("下载中").assertIsDisplayed()

        // 3. Paused -> 「已暂停」
        composeRule.runOnIdle {
            dlState = DetailDownloadState(comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.PAUSED))
        }
        composeRule.onNodeWithContentDescription("已暂停").assertIsDisplayed()

        // 4. Failed -> 「下载失败」
        composeRule.runOnIdle {
            dlState = DetailDownloadState(comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.FAILED))
        }
        composeRule.onNodeWithContentDescription("下载失败").assertIsDisplayed()

        // 5. Done -> 「已下载」
        composeRule.runOnIdle {
            dlState = DetailDownloadState(comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.DONE))
        }
        composeRule.onNodeWithContentDescription("已下载").assertIsDisplayed()
    }

    @Test
    fun unfinishedDownloadProgressStripCoversAllStatesAndDisappearsWhenDone() {
        var dlState by mutableStateOf(
            DetailDownloadState(
                comic = DownloadComic(
                    comicId = detailComic.id,
                    title = detailComic.title,
                    status = DownloadStatus.RUNNING,
                    selectedEpCount = 5,
                    completedEpCount = 3,
                    selectedPictureCount = 126,
                    completedPictureCount = 56,
                ),
            ),
        )
        composeRule.setContent {
            fixture.Content {
                DetailBody(
                    comic = detailComic,
                    preferences = AppSettings(),
                    state = DetailState(loading = false, comic = detailComic, eps = detailChapters(5), commentsLoaded = true),
                    library = LibraryState(),
                    download = dlState,
                    onBack = {},
                    onRead = { _, _ -> },
                    onLike = {},
                    onFavourite = {},
                    onSubscribe = {},
                    onDownload = {},
                    onPauseDownload = { actions += "pause" },
                    onResumeDownload = { actions += "resume" },
                    onRetryFailedDownloads = { actions += "retryFailed" },
                    onCategoryClick = {},
                    onTagClick = {},
                    onAuthorClick = {},
                    onTeamClick = {},
                    onCreatorClick = { _, _ -> },
                    onComicClick = {},
                    onOpenComments = {},
                    onRetryEps = {},
                    hiddenKeywords = emptyList(),
                    onToggleKeyword = {},
                    showTagFavourites = false,
                    favouriteTags = emptySet(),
                    onToggleTagFavourite = {},
                )
            }
        }

        // Downloading
        composeRule.onNodeWithText("下载中 · 3/5 话 · 56/126 张").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("暂停").performClick()
        assertEquals(listOf("pause"), actions)

        // Waiting for unmetered
        composeRule.runOnIdle { dlState = dlState.copy(waitingForUnmetered = true) }
        composeRule.onNodeWithText("等待不计流量的网络 · 3/5 话").assertIsDisplayed()

        // Queued
        composeRule.runOnIdle {
            dlState = DetailDownloadState(
                comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.QUEUED, selectedEpCount = 5),
            )
        }
        composeRule.onNodeWithText("排队中 · 5 话").assertIsDisplayed()

        // Paused
        composeRule.runOnIdle {
            dlState = DetailDownloadState(
                comic = DownloadComic(
                    comicId = detailComic.id,
                    title = detailComic.title,
                    status = DownloadStatus.PAUSED,
                    selectedEpCount = 5,
                    completedEpCount = 3,
                    selectedPictureCount = 120,
                    completedPictureCount = 41,
                ),
            )
        }
        composeRule.onNodeWithText("已暂停 · 3/5 话 · 41/120 张").assertIsDisplayed()
        composeRule.onNodeWithContentDescription("继续").performClick()
        assertEquals(listOf("pause", "resume"), actions)

        // Failed
        composeRule.runOnIdle {
            dlState = DetailDownloadState(
                comic = DownloadComic(
                    comicId = detailComic.id,
                    title = detailComic.title,
                    status = DownloadStatus.FAILED,
                    selectedEpCount = 5,
                    completedEpCount = 4,
                    selectedPictureCount = 100,
                    completedPictureCount = 80,
                    error = "fallback error",
                ),
                chapters = mapOf(
                    "chapter-5" to DownloadEp("chapter-5", detailComic.id, 5, "第 5 话", status = DownloadStatus.FAILED, error = "连接超时"),
                ),
            )
        }
        composeRule.onNodeWithText("1 话下载失败 · 连接超时").assertIsDisplayed()
        composeRule.onNodeWithText("重试").performClick()
        assertEquals(listOf("pause", "resume", "retryFailed"), actions)

        // Done -> progress strip disappears
        composeRule.runOnIdle {
            dlState = DetailDownloadState(comic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.DONE))
        }
        composeRule.onNodeWithText("1 话下载失败 · 连接超时").assertDoesNotExist()
        composeRule.onNodeWithText("重试").assertDoesNotExist()
    }

    @Test
    fun chapterMarksAndLongPressMenusWorkInlineAndInChapterPickerSheet() {
        val eps = detailChapters(5)
        val dlComic = DownloadComic(detailComic.id, detailComic.title, status = DownloadStatus.FAILED, selectedEpCount = 4, completedEpCount = 1)
        val dlEps = mapOf(
            "chapter-1" to DownloadEp("chapter-1", detailComic.id, 1, "第 1 话", status = DownloadStatus.DONE),
            "chapter-2" to DownloadEp("chapter-2", detailComic.id, 2, "第 2 话", status = DownloadStatus.RUNNING, selectedPictureCount = 10, completedPictureCount = 6),
            "chapter-3" to DownloadEp("chapter-3", detailComic.id, 3, "第 3 话", status = DownloadStatus.QUEUED),
            "chapter-4" to DownloadEp("chapter-4", detailComic.id, 4, "第 4 话", status = DownloadStatus.FAILED, error = "连接超时"),
        )
        composeBody(
            comic = detailComic.copy(epsCount = 5),
            state = DetailState(loading = false, comic = detailComic.copy(epsCount = 5), eps = eps, commentsLoaded = true),
            library = LibraryState(downloadedEpIds = setOf("chapter-1")),
            download = DetailDownloadState(comic = dlComic, chapters = dlEps),
        )

        // Marks visible for each status
        composeRule.onNode(hasText("第 1 话") and hasContentDescription(detailString(R.string.detail_chapter_downloaded))).assertIsDisplayed()
        composeRule.onNode(hasText("第 2 话") and hasContentDescription("正在下载")).assertIsDisplayed()
        composeRule.onNode(hasText("第 3 话") and hasContentDescription("排队中")).assertIsDisplayed()
        composeRule.onNode(hasText("第 4 话") and hasContentDescription("下载失败")).assertIsDisplayed()

        // Long-press on non-downloaded / queued / running does nothing
        composeRule.onNodeWithText("第 5 话").performTouchInput { longClick() }
        composeRule.onNodeWithText("删除这一话").assertDoesNotExist()
        composeRule.onNodeWithText("第 3 话").performTouchInput { longClick() }
        composeRule.onNodeWithText("删除这一话").assertDoesNotExist()
        composeRule.onNodeWithText("第 2 话").performTouchInput { longClick() }
        composeRule.onNodeWithText("删除这一话").assertDoesNotExist()

        // Long-press on DONE chapter -> 「删除这一话」 -> confirmation dialog -> confirm
        composeRule.onNodeWithText("第 1 话").performTouchInput { longClick() }
        composeRule.onNodeWithText("删除这一话").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("删除「第 1 话」？").assertIsDisplayed()
        composeRule.onNodeWithText("只删除这一话的下载，其他章节不受影响").assertIsDisplayed()
        composeRule.onNode(hasText("删除") and hasAnyAncestor(isDialog())).performClick()
        assertEquals(listOf("deleteChapter:chapter-1"), actions)

        // Long-press on FAILED chapter -> 「重试」 & 「删除这一话」
        composeRule.onNodeWithText("第 4 话").performTouchInput { longClick() }
        composeRule.onNodeWithText("删除这一话").assertIsDisplayed()
        composeRule.onNode(hasText("重试") and hasAnyAncestor(isPopup())).performClick()
        assertEquals(listOf("deleteChapter:chapter-1", "retryChapter:chapter-4"), actions)

        // Open bottom 「选择章节」 sheet and verify marks & long-press menu there too
        composeRule.onNodeWithContentDescription("选择章节").performClick()
        composeRule.onNode(hasText("第 4 话") and hasAnyAncestor(isDialog())).performTouchInput { longClick() }
        composeRule.onNodeWithText("删除这一话").assertIsDisplayed().performClick()
        composeRule.onNodeWithText("只删除这一话的下载，其他章节不受影响").assertIsDisplayed()
    }

    @Test
    fun offlineReadButtonIsDisabledWhenNoChapterIsDownloadedYet() {
        val comic = detailComic.copy(epsCount = 2)
        composeBody(
            comic = comic,
            state = DetailState(loading = false, comic = comic, eps = detailChapters(2), offline = true, storedComplete = true, savedAtMillis = 1_763_424_000_000L),
            library = LibraryState(),
            download = DetailDownloadState(comic = DownloadComic(comic.id, comic.title, status = DownloadStatus.QUEUED, selectedEpCount = 2)),
        )

        composeRule.onNodeWithText(detailString(R.string.detail_start_reading)).assertIsNotEnabled()
    }

    @Test
    fun screenOfflineFallbackShowsSnackbarForMissingChapterAndInvokesOnReadDownloaded() {
        fixture.pica.respondWith { failureResponse() }
        val app = RuntimeEnvironment.getApplication() as DetailTestApplication
        val managerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dao = InMemoryDownloadDao()
        val storedEps = detailChapters(2)
        dao.comics.value = mapOf(
            detailComic.id to DownloadComic(
                comicId = detailComic.id,
                title = detailComic.title,
                author = detailComic.author,
                status = DownloadStatus.DONE,
                selectedEpCount = 1,
                completedEpCount = 1,
                downloadedBytes = 1024L * 1024L,
            ),
        )
        dao.comicInfos.value = mapOf(
            detailComic.id to DownloadComicInfo(
                comicId = detailComic.id,
                infoJson = Json.encodeToString(detailComic),
                epsJson = Json.encodeToString(storedEps),
                savedAt = 1_763_424_000_000L,
            ),
        )
        dao.chapters.value = listOf(
            DownloadEp("chapter-1", detailComic.id, 1, "第 1 话", status = DownloadStatus.DONE),
        )
        app.downloadManager = DownloadManager(
            apiProvider = { PicaApi(tokenProvider = { "" }, baseUrl = fixture.pica.server.url("/").toString()) },
            imageClientProvider = { OkHttpClient() },
            dao = dao,
            settingsRepository = fixture.environment.settings,
            context = app,
            scope = managerScope,
        )
        try {
            composeRule.setContent {
                fixture.Content {
                    ComicDetailScreen(
                        comicId = detailComic.id,
                        onBack = {},
                        onRead = { _, ep, page -> reads += ep to page },
                        onDownloadChapters = { _, _ -> },
                        onCategoryClick = {},
                        onTagClick = {},
                        onAuthorClick = {},
                        onTeamClick = {},
                        onCreatorClick = { _, _ -> },
                        onComicClick = {},
                        onOpenComments = {},
                        onReadDownloaded = { _, epOrder -> offlineReads += epOrder },
                    )
                }
            }
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText("离线 · 信息保存于", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.waitForIdle()

            // Tap downloaded chapter -> calls onReadDownloaded(comicId, 1)
            composeRule.onNodeWithText("第 1 话").performClick()
            assertEquals(listOf<Int?>(1), offlineReads)
            assertTrue(reads.isEmpty())

            // Tap non-downloaded chapter -> shows snackbar 「这一话没有下载」
            composeRule.onNodeWithText("第 2 话").performClick()
            composeRule.waitUntil(10_000) {
                composeRule.onAllNodesWithText("这一话没有下载").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("这一话没有下载").assertIsDisplayed()
        } finally {
            managerScope.cancel()
        }
    }

    @Test
    fun onlineDownloadPickerUsesOnDownloadChaptersWithCatalogueWhenSupplied() {
        val captured = mutableListOf<Triple<ComicInfo, List<Ep>, List<Ep>?>>()
        fixture.pica.respondWith { request ->
            when (request.url.encodedPath) {
                "/comics/${detailComic.id}" -> successResponse("{\"comic\":${Json.encodeToString(detailComic)}}")
                "/comics/${detailComic.id}/eps" -> successResponse("{\"eps\":{\"docs\":${Json.encodeToString(detailChapters(2))},\"page\":1,\"pages\":1}}")
                "/comics/${detailComic.id}/recommendation" -> successResponse("{\"comics\":[]}")
                "/comics/${detailComic.id}/comments" -> successResponse("{\"comments\":{\"docs\":[],\"page\":1,\"pages\":1}}")
                else -> failureResponse()
            }
        }
        (RuntimeEnvironment.getApplication() as DetailTestApplication).downloadManager = fixture.environment.downloads
        composeRule.setContent {
            fixture.Content {
                ComicDetailScreen(
                    comicId = detailComic.id,
                    onBack = {},
                    onRead = { _, _, _ -> },
                    onDownloadChapters = { _, _ -> error("Should call onDownloadChaptersWithCatalogue") },
                    onCategoryClick = {},
                    onTagClick = {},
                    onAuthorClick = {},
                    onTeamClick = {},
                    onCreatorClick = { _, _ -> },
                    onComicClick = {},
                    onOpenComments = {},
                    onDownloadChaptersWithCatalogue = { comic, chosen, catalogue ->
                        captured += Triple(comic, chosen, catalogue)
                    },
                )
            }
        }
        composeRule.waitUntil(10_000) {
            composeRule.onAllNodesWithText(detailString(R.string.detail_chapters_forward)).fetchSemanticsNodes().size == 1
        }
        composeRule.onNodeWithContentDescription(detailString(R.string.detail_download)).performClick()
        composeRule.onNodeWithText(detailString(R.string.detail_download_confirm, 2)).performClick()
        assertEquals(1, captured.size)
        assertEquals(listOf("chapter-1", "chapter-2"), captured.single().third?.map { it.id })
    }

    private fun composeBody(
        comic: ComicInfo,
        state: DetailState,
        library: LibraryState = LibraryState(),
        download: DetailDownloadState = DetailDownloadState(),
    ) {
        composeRule.setContent {
            fixture.Content {
                DetailBody(
                    comic = comic,
                    preferences = AppSettings(),
                    state = state,
                    library = library,
                    download = download,
                    onBack = { actions += "back" },
                    onRead = { ep, page -> reads += ep to page },
                    onReadDownloaded = { epOrder -> offlineReads += epOrder },
                    onUnavailableChapter = { actions += "unavailableChapter" },
                    onRetryOnline = { actions += "retryOnline" },
                    onLike = { actions += "like" },
                    onFavourite = { actions += "favourite" },
                    onSubscribe = { actions += "subscribe" },
                    onDownload = { actions += "download" },
                    onPauseDownload = { actions += "pause" },
                    onResumeDownload = { actions += "resume" },
                    onRetryFailedDownloads = { actions += "retryFailed" },
                    onRetryChapterDownload = { actions += "retryChapter:$it" },
                    onDeleteDownload = { actions += "deleteDownload" },
                    onDeleteChapterDownload = { actions += "deleteChapter:$it" },
                    onCategoryClick = {},
                    onTagClick = {},
                    onAuthorClick = {},
                    onTeamClick = {},
                    onCreatorClick = { _, _ -> },
                    onComicClick = {},
                    onOpenComments = {},
                    onRetryEps = {},
                    hiddenKeywords = emptyList(),
                    onToggleKeyword = {},
                    showTagFavourites = false,
                    favouriteTags = emptySet(),
                    onToggleTagFavourite = {},
                )
            }
        }
    }

    private fun scrollTo(text: String) {
        composeRule.onNode(hasScrollAction()).performScrollToNode(hasText(text))
        composeRule.waitForIdle()
    }

    private class InMemoryDownloadDao : DownloadDao() {
        val comics = MutableStateFlow<Map<String, DownloadComic>>(emptyMap())
        val comicInfos = MutableStateFlow<Map<String, DownloadComicInfo>>(emptyMap())
        val chapters = MutableStateFlow<List<DownloadEp>>(emptyList())
        val pictures = MutableStateFlow<List<DownloadPicture>>(emptyList())

        override fun observeComic(comicId: String) = comics.map { it[comicId] }
        override suspend fun getComic(comicId: String) = comics.value[comicId]
        override fun observeComicInfo(comicId: String) = comicInfos.map { it[comicId] }
        override suspend fun getComicInfo(comicId: String) = comicInfos.value[comicId]
        override fun observeEps(comicId: String) = chapters.map { rows -> rows.filter { it.comicId == comicId }.sortedBy { it.epOrder } }
        override fun observePictures(epId: String) = pictures.map { rows -> rows.filter { it.epId == epId }.sortedBy { it.pictureIndex } }
        override fun observeComics(folder: String?, search: String): Flow<List<DownloadComic>> = comics.map { it.values.toList() }
        override suspend fun getNonDeletingComics() = comics.value.values.filter { it.status != DownloadStatus.DELETING }
        override fun observeFolders(): Flow<List<String>> = flowOf(emptyList())
        override suspend fun getNextComic(): DownloadComic? = null
        override fun observeDeletingComics(): Flow<List<DownloadComic>> = flowOf(emptyList())
        override suspend fun getDeletingComics(): List<DownloadComic> = emptyList()
        override suspend fun getEp(epId: String) = chapters.value.firstOrNull { it.epId == epId }
        override suspend fun getNextUnfetchedEp(comicId: String): DownloadEp? = null
        override suspend fun getPicture(pictureId: String): DownloadPicture? = null
        override fun observeNextPendingPictures(comicId: String, limit: Int): Flow<List<DownloadPicture>> = flowOf(emptyList())
        override suspend fun nextPendingPictures(comicId: String, limit: Int): List<DownloadPicture> = emptyList()
        override fun observeCounts(comicId: String): Flow<DownloadCounts?> = flowOf(null)
        override fun observeFailedPictureCounts() = flowOf(emptyList<app.picacgmd.core.data.db.ComicFailedPictures>())
        override suspend fun getCounts(comicId: String): DownloadCounts? = null
        override suspend fun upsertComic(comic: DownloadComic) { comics.value += comic.comicId to comic }
        override suspend fun upsertComicInfo(info: DownloadComicInfo) { comicInfos.value += info.comicId to info }
        override suspend fun updateComicMetadata(comicId: String, title: String, author: String, description: String, categoriesJson: String, tagsJson: String) {}
        override suspend fun upsertEps(eps: List<DownloadEp>) { chapters.value = eps }
        override suspend fun upsertPictures(pictures: List<DownloadPicture>) { this.pictures.value = pictures }
        override suspend fun claimPicture(pictureId: String, updatedAt: Long) = 0
        override suspend fun updatePictures(pictures: List<DownloadPicture>) = 0
        override suspend fun refreshEpProgress(comicId: String, updatedAt: Long) {}
        override suspend fun refreshComicProgress(comicId: String, updatedAt: Long) {}
        override suspend fun changeComicStatus(comicId: String, expected: DownloadStatus, next: DownloadStatus, error: String?, updatedAt: Long, completedAt: Long?) = 0
        override suspend fun markEpPicturesDeleting(epId: String, updatedAt: Long) {}
        override suspend fun requeueFailedEpPictures(epId: String, updatedAt: Long) = 0
        override suspend fun deleteEp(epId: String) = 0
        override suspend fun pauseEps(comicId: String, updatedAt: Long) {}
        override suspend fun pausePictures(comicId: String, updatedAt: Long) {}
        override suspend fun requeueEps(comicId: String, updatedAt: Long) {}
        override suspend fun requeuePictures(comicId: String, updatedAt: Long) {}
        override suspend fun markEpsDeleting(comicId: String, updatedAt: Long) {}
        override suspend fun markPicturesDeleting(comicId: String, updatedAt: Long) {}
        override suspend fun requeueFailedPictures(updatedAt: Long) = 0
        override suspend fun requeueFailedEps(updatedAt: Long) {}
        override suspend fun requeueFailedComics(updatedAt: Long) {}
        override suspend fun recoverRunningPictures(updatedAt: Long) = 0
        override suspend fun recoverRunningEps(updatedAt: Long) {}
        override suspend fun recoverRunningComics(updatedAt: Long) {}
        override suspend fun moveComics(comicIds: List<String>, folder: String, updatedAt: Long) = 0
        override suspend fun deleteComic(comicId: String) = 0
    }
}
