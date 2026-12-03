package app.picacgmd.feature.downloads

import android.app.Application
import android.content.Context
import android.net.NetworkCapabilities
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.room.Room
import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadEp
import app.picacgmd.core.data.db.DownloadPicture
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.data.db.PicaDatabase
import app.picacgmd.core.data.settings.SettingsRepository
import app.picacgmd.core.designsystem.theme.PicaTheme
import app.picacgmd.core.domain.di.AppContainer
import app.picacgmd.core.domain.download.DownloadManager
import app.picacgmd.core.domain.download.DownloadManagerOwner
import app.picacgmd.di.LocalAppContainer
import app.picacgmd.testing.ComposeHostRule
import app.picacgmd.testing.MemoryPreferencesStore
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import sun.misc.Unsafe

@RunWith(RobolectricTestRunner::class)
@Config(application = DownloadsScreenTestApplication::class, sdk = [29], qualifiers = "w412dp-h1600dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DownloadsScreenTest {
    private val composeRule = createComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(ComposeHostRule()).around(composeRule)

    @Test
    fun singleListHasNoTabsAndOrdersUnfinishedAboveFinished() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("done-1", "已完成作品", status = DownloadStatus.DONE, completedEpCount = 6, downloadedBytes = 96_000_000L),
                comic("paused-1", "暂停作品", status = DownloadStatus.PAUSED, selectedEpCount = 9, completedEpCount = 3, selectedPictureCount = 120, completedPictureCount = 41),
                comic("queued-1", "排队作品", status = DownloadStatus.QUEUED, selectedEpCount = 22),
                comic("running-1", "下载中作品", status = DownloadStatus.RUNNING, selectedEpCount = 9, completedEpCount = 4, selectedPictureCount = 126, completedPictureCount = 56),
                comic("failed-1", "失败作品", status = DownloadStatus.FAILED, selectedEpCount = 5, completedEpCount = 3, selectedPictureCount = 50, completedPictureCount = 48, error = "连接超时"),
            )
            compose(fixture)

            composeRule.onAllNodesWithText("进行中", substring = true).assertCountEquals(0)
            composeRule.onAllNodesWithText("已完成").assertCountEquals(0)
            composeRule.onAllNodesWithText("已完成 1").assertCountEquals(0)
            composeRule.onAllNodesWithText("失败 1").assertCountEquals(0)

            val order = listOf("失败作品", "下载中作品", "排队作品", "暂停作品", "已完成作品")
            val tops = order.map { title ->
                composeRule.onNodeWithText(title).assertIsDisplayed().getBoundsInRoot().top
            }
            for (i in 0 until tops.lastIndex) {
                assertTrue(tops[i] < tops[i + 1], "Expected ${order[i]} above ${order[i + 1]}, got $tops")
            }
        }
    }

    @Test
    fun sortChangesOrderOfDoneComicsOnlyLeavingUnfinishedAboveThem() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("paused-z", "Z暂停中", status = DownloadStatus.PAUSED, selectedEpCount = 4, completedEpCount = 1, selectedPictureCount = 20, completedPictureCount = 5),
                comic("done-a", "A小文件", status = DownloadStatus.DONE, completedEpCount = 2, downloadedBytes = 10_000_000L, completedAt = 1_000L),
                comic("done-b", "B大文件", status = DownloadStatus.DONE, completedEpCount = 8, downloadedBytes = 200_000_000L, completedAt = 2_000L),
            )
            compose(fixture)

            // Default: 最近下载 (done-b newer than done-a), paused still above both.
            assertAbove("Z暂停中", "B大文件")
            assertAbove("B大文件", "A小文件")

            // Switch to 按名称: done-a moves above done-b, paused stays at top.
            composeRule.onNodeWithText("最近下载").performClick()
            composeRule.onNodeWithText("按名称").performClick()
            composeRule.waitForIdle()
            assertAbove("Z暂停中", "A小文件")
            assertAbove("A小文件", "B大文件")

            // Switch to 按大小: done-b moves back above done-a, paused stays at top.
            composeRule.onNodeWithText("按名称").performClick()
            composeRule.onNodeWithText("按大小").performClick()
            composeRule.waitForIdle()
            assertAbove("Z暂停中", "B大文件")
            assertAbove("B大文件", "A小文件")
        }
    }

    @Test
    fun storageProblemCardOverridesDownloadingAndFailedAndOpensSettings() {
        var openedSettings = 0
        DownloadsScreenFixture(downloadTreeUri = "content://com.example.revoked/tree/comics").use { fixture ->
            fixture.seed(
                comic("running-1", "下载中作品", status = DownloadStatus.RUNNING, selectedEpCount = 5, completedEpCount = 2, selectedPictureCount = 50, completedPictureCount = 20),
                comic("failed-1", "失败作品", status = DownloadStatus.FAILED, error = "连接超时"),
                comic("done-1", "已下完作品", status = DownloadStatus.DONE, completedEpCount = 3, storageRoot = "content://com.example.revoked/tree/comics"),
            )
            runBlocking { fixture.manager.validateDownloadLocation() }
            compose(fixture, onOpenSettings = { openedSettings++ })

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("下载目录授权已失效").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("下载目录授权已失效").assertIsDisplayed()
            composeRule.onNodeWithText("去设置").assertIsDisplayed().performClick()
            composeRule.onAllNodesWithText("全部重试").assertCountEquals(0)
            assertEquals(1, openedSettings)
        }
    }

    @Test
    fun downloadingCardShowsSpeedThreadsAndPauseAll() {
        DownloadsScreenFixture(wifiOnly = false).use { fixture ->
            fixture.seed(
                comic("running-1", "下载中作品", status = DownloadStatus.RUNNING, selectedEpCount = 9, completedEpCount = 4, selectedPictureCount = 126, completedPictureCount = 56),
                comic("failed-1", "失败作品", status = DownloadStatus.FAILED, error = "连接超时"),
            )
            compose(fixture)

            composeRule.onNodeWithText("/s", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("4 个线程", substring = true).assertIsDisplayed()
            composeRule.onNodeWithContentDescription("全部暂停").assertIsDisplayed()
            composeRule.onAllNodesWithText("全部重试").assertCountEquals(0)
        }
    }

    @Test
    fun waitingForUnmeteredCardShowsWaitingReasonAndPauseAll() {
        DownloadsScreenFixture(wifiOnly = true, unmeteredNetwork = false).use { fixture ->
            fixture.seed(
                comic("running-1", "等待网络作品", status = DownloadStatus.RUNNING, selectedEpCount = 5, completedEpCount = 2, selectedPictureCount = 50, completedPictureCount = 20),
            )
            compose(fixture)

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("连接不计流量的网络后自动继续").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("等待不计流量的网络").assertIsDisplayed()
            composeRule.onNodeWithText("连接不计流量的网络后自动继续").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("全部暂停").assertIsDisplayed()
            composeRule.onNodeWithText("等待不计流量的网络 · 2/5 话").assertIsDisplayed()
        }
    }

    @Test
    fun onlyPausedShowsPausedCardAndResumeAll() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("paused-1", "暂停作品", status = DownloadStatus.PAUSED, selectedEpCount = 9, completedEpCount = 3, selectedPictureCount = 120, completedPictureCount = 41),
                comic("done-1", "完成作品", status = DownloadStatus.DONE, completedEpCount = 4, downloadedBytes = 48_000_000L),
            )
            compose(fixture)

            composeRule.onNodeWithText("已暂停").assertIsDisplayed()
            composeRule.onNodeWithText("点按继续全部下载").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("全部继续").assertIsDisplayed()
        }
    }

    @Test
    fun onlyFailedShowsFailedCardAndRetryAll() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("failed-1", "失败甲", status = DownloadStatus.FAILED, selectedEpCount = 2, completedEpCount = 1, selectedPictureCount = 20, completedPictureCount = 18, error = "连接超时"),
                comic("failed-2", "失败乙", status = DownloadStatus.FAILED, selectedEpCount = 3, completedEpCount = 0, selectedPictureCount = 30, completedPictureCount = 27, error = "服务器无响应"),
                comic("done-1", "完成作品", status = DownloadStatus.DONE, completedEpCount = 6, downloadedBytes = 96_000_000L),
            )
            compose(fixture)

            composeRule.onNodeWithText("2 本下载失败", substring = true).assertIsDisplayed()
            composeRule.onNodeWithText("请检查网络或切换分流").assertIsDisplayed()
            composeRule.onNodeWithText("全部重试").assertIsDisplayed()
        }
    }

    @Test
    fun allDoneWithoutStorageProblemShowsNoStatusCard() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("done-1", "午后猫咖物语", author = "栗原千夏", status = DownloadStatus.DONE, completedEpCount = 6, downloadedBytes = 96_000_000L),
                comic("done-2", "海边的第七天", author = "望月澄", status = DownloadStatus.DONE, completedEpCount = 1, downloadedBytes = 38_000_000L),
            )
            compose(fixture)

            composeRule.onNodeWithText("午后猫咖物语").assertIsDisplayed()
            composeRule.onAllNodesWithText("下载目录授权已失效").assertCountEquals(0)
            composeRule.onAllNodesWithText("等待不计流量的网络").assertCountEquals(0)
            composeRule.onAllNodesWithText("点按继续全部下载").assertCountEquals(0)
            composeRule.onAllNodesWithText("请检查网络或切换分流").assertCountEquals(0)
            composeRule.onAllNodesWithContentDescription("全部暂停").assertCountEquals(0)
            composeRule.onAllNodesWithContentDescription("全部继续").assertCountEquals(0)
        }
    }

    @Test
    fun rowStatesAndInlineActionsWorkAndTappingOpensDetail() {
        val opened = mutableListOf<String>()
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("failed-1", "机巧图书馆", author = "八云透", status = DownloadStatus.FAILED, selectedEpCount = 5, completedEpCount = 3, selectedPictureCount = 50, completedPictureCount = 48, error = "连接超时"),
                comic("running-1", "星屑列车", author = "白川凪", status = DownloadStatus.RUNNING, selectedEpCount = 9, completedEpCount = 4, selectedPictureCount = 126, completedPictureCount = 56),
                comic("paused-1", "灯塔看守人", author = "远野朔", status = DownloadStatus.PAUSED, selectedEpCount = 9, completedEpCount = 3, selectedPictureCount = 120, completedPictureCount = 41),
                comic("done-1", "午后猫咖物语", author = "栗原千夏", status = DownloadStatus.DONE, completedEpCount = 6, downloadedBytes = 96_000_000L),
            )
            fixture.seedFailedPictures("failed-1", count = 2)
            compose(fixture, onOpenDetail = { opened += it })

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("2 张失败 · 连接超时").fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithText("2 张失败 · 连接超时").assertIsDisplayed()
            composeRule.onNodeWithText("下载中 · 4/9 话 · 56/126 张").assertIsDisplayed()
            composeRule.onNodeWithText("已暂停 · 3/9 话 · 41/120 张").assertIsDisplayed()
            composeRule.onNodeWithText("6 话 · ", substring = true).assertIsDisplayed()

            // Exactly one Pause (running), one Resume (paused), one Retry (failed) — none on Done.
            composeRule.onAllNodesWithContentDescription("暂停").assertCountEquals(1)
            composeRule.onAllNodesWithContentDescription("继续").assertCountEquals(1)
            composeRule.onAllNodesWithContentDescription("重试").assertCountEquals(1)

            // Tapping a row opens comic detail.
            composeRule.onNodeWithText("午后猫咖物语").performClick()
            composeRule.waitForIdle()
            assertEquals(listOf("done-1"), opened)

            // Retrying the failed comic moves it back to QUEUED.
            composeRule.onNodeWithContentDescription("重试").performClick()
            composeRule.waitUntil(5_000) {
                runBlocking { fixture.database.downloadDao().getComic("failed-1")?.status == DownloadStatus.QUEUED }
            }
        }
    }

    @Test
    fun multiSelectWorksAcrossUnfinishedAndFinishedRowsAndDeletesBoth() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("paused-1", "暂停作品", status = DownloadStatus.PAUSED, selectedEpCount = 5, completedEpCount = 1, selectedPictureCount = 50, completedPictureCount = 10),
                comic("done-1", "完成作品", status = DownloadStatus.DONE, completedEpCount = 6, downloadedBytes = 96_000_000L),
                comic("done-2", "保留作品", status = DownloadStatus.DONE, completedEpCount = 2, downloadedBytes = 20_000_000L),
            )
            compose(fixture)

            composeRule.onNodeWithText("暂停作品").performTouchInput { longClick() }
            composeRule.waitForIdle()
            composeRule.onNodeWithText("完成作品").performClick()
            composeRule.waitForIdle()

            composeRule.onNodeWithText("已选 2 本").assertIsDisplayed()
            composeRule.onNodeWithText("删除").performClick()
            composeRule.waitForIdle()

            composeRule.onNode(hasText("删除 2 本漫画？") and hasAnyAncestor(isDialog())).assertIsDisplayed()
            composeRule.onNode(hasText("移出下载队列并删除已下载的文件") and hasAnyAncestor(isDialog())).assertIsDisplayed()
            composeRule.onNode(hasText("删除") and hasAnyAncestor(isDialog())).performClick()

            composeRule.waitUntil(5_000) {
                runBlocking {
                    fixture.database.downloadDao().getComic("paused-1") == null &&
                        fixture.database.downloadDao().getComic("done-1") == null
                }
            }
            composeRule.waitForIdle()
            assertNull(runBlocking { fixture.database.downloadDao().getComic("paused-1") })
            assertNull(runBlocking { fixture.database.downloadDao().getComic("done-1") })
            composeRule.onNodeWithText("保留作品").assertIsDisplayed()
        }
    }

    @Test
    fun searchUsesUnifiedPlaceholderAndFiltersUnfinishedAndFinishedComics() {
        DownloadsScreenFixture().use { fixture ->
            fixture.seed(
                comic("paused-1", "灯塔看守人", status = DownloadStatus.PAUSED, selectedEpCount = 9, completedEpCount = 3, selectedPictureCount = 120, completedPictureCount = 41),
                comic("done-1", "灯塔下的面包店", status = DownloadStatus.DONE, completedEpCount = 5, downloadedBytes = 64_000_000L),
                comic("done-2", "午后猫咖物语", status = DownloadStatus.DONE, completedEpCount = 6, downloadedBytes = 96_000_000L),
            )
            compose(fixture)

            composeRule.onNodeWithContentDescription("搜索").performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("搜索下载的漫画").assertIsDisplayed()
            composeRule.onNode(hasSetTextAction()).performTextInput("灯塔")

            composeRule.waitUntil(5_000) {
                composeRule.onAllNodesWithText("午后猫咖物语").fetchSemanticsNodes().isEmpty()
            }
            composeRule.onNodeWithText("灯塔看守人").assertIsDisplayed()
            composeRule.onNodeWithText("灯塔下的面包店").assertIsDisplayed()
        }
    }

    private fun assertAbove(upper: String, lower: String) {
        val upperTop = composeRule.onNodeWithText(upper).assertIsDisplayed().getBoundsInRoot().top
        val lowerTop = composeRule.onNodeWithText(lower).assertIsDisplayed().getBoundsInRoot().top
        assertTrue(upperTop < lowerTop, "Expected '$upper' ($upperTop) above '$lower' ($lowerTop)")
    }

    private fun compose(
        fixture: DownloadsScreenFixture,
        onReadDownloaded: (String) -> Unit = {},
        onOpenSettings: () -> Unit = {},
        onBrowse: () -> Unit = {},
        onOpenDetail: (String) -> Unit = {},
        waitForText: String? = null,
    ) {
        composeRule.setContent {
            CompositionLocalProvider(LocalAppContainer provides fixture.container) {
                PicaTheme {
                    DownloadsScreen(
                        onReadDownloaded = onReadDownloaded,
                        onOpenSettings = onOpenSettings,
                        onBrowse = onBrowse,
                        onOpenDetail = onOpenDetail,
                    )
                }
            }
        }
        composeRule.waitUntil(5_000) {
            val target = waitForText ?: "最近下载"
            composeRule.onAllNodesWithText(target, substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.waitForIdle()
    }

    private fun comic(
        id: String,
        title: String,
        author: String = "",
        status: DownloadStatus = DownloadStatus.DONE,
        selectedEpCount: Int = 1,
        completedEpCount: Int = if (status == DownloadStatus.DONE) selectedEpCount else 0,
        selectedPictureCount: Int = 0,
        completedPictureCount: Int = 0,
        downloadedBytes: Long = 0L,
        folder: String = "",
        storageRoot: String? = null,
        error: String? = null,
        createdAt: Long = 1_000L,
        completedAt: Long? = if (status == DownloadStatus.DONE) createdAt else null,
    ) = DownloadComic(
        comicId = id,
        title = title,
        author = author,
        status = status,
        selectedEpCount = selectedEpCount,
        completedEpCount = completedEpCount,
        selectedPictureCount = selectedPictureCount,
        completedPictureCount = completedPictureCount,
        downloadedBytes = downloadedBytes,
        folder = folder,
        storageRoot = storageRoot,
        error = error,
        createdAt = createdAt,
        updatedAt = createdAt,
        completedAt = completedAt,
    )
}

class DownloadsScreenTestApplication : Application(), DownloadManagerOwner {
    override lateinit var downloadManager: DownloadManager
}

private class DownloadsScreenFixture(
    wifiOnly: Boolean = false,
    unmeteredNetwork: Boolean = true,
    downloadTreeUri: String? = null,
) : AutoCloseable {
    private val context = RuntimeEnvironment.getApplication() as DownloadsScreenTestApplication
    private val taskExecutor: ExecutorService = Executors.newSingleThreadExecutor()
    private val workQueue: Any = initializeWorkQueue(context, taskExecutor)
    val preferences = MemoryPreferencesStore().apply {
        data.value = mutablePreferencesOf(booleanPreferencesKey("download_wifi_only") to wifiOnly).apply {
            if (downloadTreeUri != null) this[stringPreferencesKey("download_tree_uri")] = downloadTreeUri
        }
    }
    val settings = SettingsRepository(preferences)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val database: PicaDatabase = Room.inMemoryDatabaseBuilder(context, PicaDatabase::class.java)
        .allowMainThreadQueries()
        .build()
    val container: AppContainer = run {
        val unsafe = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as Unsafe
        (unsafe.allocateInstance(AppContainer::class.java) as AppContainer).also { container ->
            AppContainer::class.java.getDeclaredField("settingsRepository").apply { isAccessible = true; set(container, settings) }
            AppContainer::class.java.getDeclaredField("defaultDownloadConcurrency").apply { isAccessible = true; setInt(container, 4) }
        }
    }
    val manager: DownloadManager

    init {
        setDownloadTestNetwork(
            transport = if (unmeteredNetwork) NetworkCapabilities.TRANSPORT_WIFI else NetworkCapabilities.TRANSPORT_CELLULAR,
            unmetered = unmeteredNetwork,
        )
        manager = DownloadManager(
            apiProvider = { error("Downloads screen test must not call API") },
            imageClientProvider = { error("Downloads screen test must not download images") },
            dao = database.downloadDao(),
            settingsRepository = settings,
            context = context,
            scope = scope,
        )
        context.downloadManager = manager
    }

    fun seed(vararg comics: DownloadComic) = runBlocking {
        comics.forEach { database.downloadDao().upsertComic(it) }
    }

    fun seedFailedPictures(comicId: String, count: Int) = runBlocking {
        val epId = "$comicId-ep-1"
        database.downloadDao().upsertEps(
            listOf(
                DownloadEp(
                    epId = epId,
                    comicId = comicId,
                    epOrder = 1,
                    title = "第 1 话",
                    picturesFetched = true,
                    status = DownloadStatus.FAILED,
                    selectedPictureCount = count,
                ),
            ),
        )
        database.downloadDao().upsertPictures(
            (1..count).map { index ->
                DownloadPicture(
                    pictureId = "$epId-pic-$index",
                    comicId = comicId,
                    epId = epId,
                    epOrder = 1,
                    pictureIndex = index,
                    fileServer = "https://img.example",
                    path = "p/$index.jpg",
                    status = DownloadStatus.FAILED,
                    error = "连接超时",
                )
            },
        )
    }

    override fun close() {
        scope.cancel()
        val operation = workQueue.javaClass.getMethod("cancelAllWork").invoke(workQueue)
        val result = Class.forName("androidx.work.Operation").getMethod("getResult").invoke(operation) as Future<*>
        result.get(5, TimeUnit.SECONDS)
        val workScope = workQueue.javaClass.getDeclaredMethod("getWorkManagerScope").apply { isAccessible = true }
            .invoke(workQueue) as CoroutineScope
        workScope.cancel()
        workQueue.javaClass.getMethod("closeDatabase").invoke(workQueue)
        taskExecutor.shutdownNow()
        resetWorkQueue()
        database.close()
    }

    companion object {
        private fun initializeWorkQueue(context: Context, taskExecutor: ExecutorService): Any {
            resetWorkQueue()
            val builder = Class.forName("androidx.work.Configuration\$Builder").getConstructor().newInstance()
            builder.javaClass.getMethod("setExecutor", Executor::class.java).invoke(builder, Executor { })
            builder.javaClass.getMethod("setTaskExecutor", Executor::class.java).invoke(builder, taskExecutor)
            val configuration = builder.javaClass.getMethod("build").invoke(builder)
            val type = Class.forName("androidx.work.WorkManager")
            type.getMethod("initialize", Context::class.java, configuration.javaClass).invoke(null, context, configuration)
            return requireNotNull(type.getMethod("getInstance", Context::class.java).invoke(null, context))
        }

        private fun resetWorkQueue() {
            val type = Class.forName("androidx.work.impl.WorkManagerImpl")
            type.getMethod("setDelegate", type).invoke(null, null)
            type.getDeclaredField("sDefaultInstance").apply { isAccessible = true }.set(null, null)
        }
    }
}
