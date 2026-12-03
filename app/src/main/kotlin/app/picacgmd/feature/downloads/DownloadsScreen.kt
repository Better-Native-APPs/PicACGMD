package app.picacgmd.feature.downloads

import app.picacgmd.core.designsystem.window.secureDialogProperties
import app.picacgmd.core.designsystem.window.securePopupProperties

import android.annotation.SuppressLint
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.outlined.ArrowDropDown
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.DownloadDone
import androidx.compose.material.icons.outlined.Downloading
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Explore
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderOff
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PauseCircle
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.designsystem.component.AppButton
import app.picacgmd.core.designsystem.component.AppFilledIconButton
import app.picacgmd.core.designsystem.component.AppFilledTonalIconButton
import app.picacgmd.core.designsystem.component.AppIconButton
import app.picacgmd.core.designsystem.component.AppTextButton
import app.picacgmd.core.designsystem.component.ComicCover
import app.picacgmd.core.designsystem.component.EmptyState
import app.picacgmd.core.designsystem.component.LoadingState
import app.picacgmd.core.designsystem.component.SelectionMark
import app.picacgmd.core.designsystem.component.SelectionTopAppBar
import app.picacgmd.core.designsystem.component.StatusPane
import app.picacgmd.core.designsystem.theme.PicaTheme
import app.picacgmd.core.domain.download.DownloadManager
import app.picacgmd.core.domain.download.DownloadManagerOwner
import app.picacgmd.core.domain.download.DownloadProgress
import app.picacgmd.core.domain.download.DownloadStorageProblem
import app.picacgmd.core.domain.download.DownloadedFileLocation
import app.picacgmd.di.LocalAppContainer
import app.picacgmd.feature.bookshelf.ToolbarAction
import app.picacgmd.feature.bookshelf.safeImageUrl
import app.picacgmd.feature.settings.formatBytes
import java.text.Collator
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class DoneSort(val label: String) { Recent("最近下载"), Title("按名称"), Size("按大小") }

private fun DownloadStatus.unfinishedRank(): Int = when (this) {
    DownloadStatus.FAILED -> 0
    DownloadStatus.RUNNING -> 1
    DownloadStatus.QUEUED -> 2
    DownloadStatus.PAUSED -> 3
    DownloadStatus.DONE, DownloadStatus.DELETING -> 4
}

/** Reads the application-owned download manager (it survives process death for WorkManager). */
@Composable
internal fun rememberDownloadManager(): DownloadManager {
    val context = LocalContext.current
    return remember(context) { (context.applicationContext as DownloadManagerOwner).downloadManager }
}

/**
 * Unified downloads list: unfinished comics stay at the top ahead of finished comics, each row
 * displays its live status and primary action, and a single contextual status card appears at the
 * top only while something is running, waiting, paused, failed, or the storage location is invalid.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DownloadsScreen(
    onReadDownloaded: (comicId: String) -> Unit,
    onOpenSettings: () -> Unit,
    onBrowse: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenDetail: (comicId: String) -> Unit = {},
) {
    val manager = rememberDownloadManager()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    var folder by rememberSaveable { mutableStateOf<String?>(null) }
    var sortName by rememberSaveable { mutableStateOf(DoneSort.Recent.name) }
    var selection by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var pendingDelete by remember { mutableStateOf<List<DownloadComic>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var sortMenu by remember { mutableStateOf(false) }

    val search = query.trim()
    val comics by remember(manager, search) { manager.observeQueue(search = search) }
        .collectAsStateWithLifecycle(initialValue = null)
    val storageProblem by manager.storageProblem.collectAsStateWithLifecycle()
    val failedPictureCounts by remember(manager) { manager.observeFailedPictureCounts() }
        .collectAsStateWithLifecycle(initialValue = emptyMap())
    // The engine re-measures speed every 250 ms; one refresh per second keeps the display live
    // without waking the screen four times a second for long queues.
    val progressUpdates = remember(manager) { manager.progress.transform { emit(it); delay(1_000) } }
    @SuppressLint("StateFlowValueCalledInComposition") // Only the initial value; later updates come from the flow.
    val firstProgress = manager.progress.value
    val progress by progressUpdates.collectAsStateWithLifecycle(firstProgress)
    val waitingForUnmetered by manager.waitingForUnmetered
        .collectAsStateWithLifecycle(initialValue = progress.waitingForUnmetered)

    val all = remember(comics) { comics.orEmpty().filter { it.status != DownloadStatus.DELETING } }
    val folders = remember(all) { all.map { it.folder }.filter { it.isNotBlank() }.distinct().sorted() }
    val sort = DoneSort.valueOf(sortName)
    val collator = remember { Collator.getInstance(Locale.CHINA) }
    val visible = remember(all, folder, sort) {
        val filtered = all.filter { folder == null || it.folder == folder }
        val unfinished = filtered
            .filter { it.status != DownloadStatus.DONE }
            .sortedBy { it.status.unfinishedRank() }
        val done = filtered
            .filter { it.status == DownloadStatus.DONE }
            .let { list ->
                when (sort) {
                    DoneSort.Recent -> list.sortedByDescending { it.completedAt ?: it.updatedAt }
                    DoneSort.Title -> list.sortedWith { a, b -> collator.compare(a.title, b.title) }
                    DoneSort.Size -> list.sortedByDescending { it.downloadedBytes }
                }
            }
        unfinished + done
    }

    val hasActive = remember(all) { all.any { it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED } }
    val hasPaused = remember(all) { all.any { it.status == DownloadStatus.PAUSED } }
    val failedComics = remember(all) { all.filter { it.status == DownloadStatus.FAILED } }
    val hasFailed = failedComics.isNotEmpty()
    val selecting = selection.isNotEmpty()

    LaunchedEffect(all) {
        if (selection.isNotEmpty()) {
            val present = all.mapTo(mutableSetOf()) { it.comicId }
            val pruned = selection.intersect(present)
            if (pruned.size != selection.size) selection = pruned
        }
    }

    fun act(failure: String = "操作失败", block: suspend DownloadManager.() -> Unit) {
        scope.launch {
            try {
                manager.block()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                snackbar.showSnackbar("$failure：${exception.message ?: "请重试"}")
            }
        }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { act("检查下载位置失败") { validateDownloadLocation() } }

    BackHandler(enabled = selecting) { selection = emptySet() }
    BackHandler(enabled = searching && !selecting) {
        searching = false
        query = ""
    }

    val motion = MaterialTheme.motionScheme
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            AnimatedContent(
                targetState = when {
                    selecting -> 2
                    searching -> 1
                    else -> 0
                },
                transitionSpec = {
                    (fadeIn(motion.fastEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()))
                        .using(SizeTransform { _, _ -> motion.defaultSpatialSpec() })
                },
                label = "downloadsTopBar",
            ) { mode ->
                when (mode) {
                    2 -> SelectionTopAppBar(
                        count = selection.size,
                        onClearSelection = { selection = emptySet() },
                        onSelectAll = { selection = visible.map { it.comicId }.toSet() },
                    )
                    1 -> TopAppBar(
                        title = {
                            val focus = remember { FocusRequester() }
                            LaunchedEffect(Unit) { focus.requestFocus() }
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it },
                                placeholder = { Text("搜索下载的漫画") },
                                singleLine = true,
                                trailingIcon = if (query.isNotEmpty()) {
                                    {
                                        AppIconButton(onClick = { query = "" }) {
                                            Icon(Icons.Outlined.Close, contentDescription = "清除搜索")
                                        }
                                    }
                                } else null,
                                shape = MaterialTheme.shapes.extraLarge,
                                modifier = Modifier.fillMaxWidth().padding(end = 8.dp).focusRequester(focus),
                            )
                        },
                        navigationIcon = {
                            AppIconButton(onClick = { searching = false; query = "" }) {
                                Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "关闭搜索")
                            }
                        },
                    )
                    else -> TopAppBar(
                        title = { Text("下载") },
                        scrollBehavior = scrollBehavior,
                        actions = {
                            AppIconButton(onClick = { searching = true }) {
                                Icon(Icons.Outlined.Search, contentDescription = "搜索")
                            }
                            AppIconButton(onClick = onOpenSettings) {
                                Icon(Icons.Outlined.Settings, contentDescription = "下载设置")
                            }
                            Box {
                                AppIconButton(onClick = { menu = true }) {
                                    Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                                }
                                DropdownMenu(
                                    expanded = menu,
                                    onDismissRequest = { menu = false },
                                    properties = securePopupProperties(focusable = true),
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("全部暂停") },
                                        leadingIcon = { Icon(Icons.Outlined.Pause, null) },
                                        enabled = hasActive,
                                        onClick = { menu = false; act { pauseAll() } },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("全部继续") },
                                        leadingIcon = { Icon(Icons.Outlined.PlayArrow, null) },
                                        enabled = hasPaused,
                                        onClick = { menu = false; act { resumeAll() } },
                                    )
                                    DropdownMenuItem(
                                        text = { Text("全部重试") },
                                        leadingIcon = { Icon(Icons.Outlined.Refresh, null) },
                                        enabled = hasFailed,
                                        onClick = { menu = false; act { retryFailed() } },
                                    )
                                }
                            }
                        },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val topCard = resolveTopStatusCard(
            storageProblem = storageProblem,
            hasActive = hasActive,
            waitingForUnmetered = waitingForUnmetered,
            hasPaused = hasPaused,
            failedComics = failedComics,
            failedPictureCounts = failedPictureCounts,
            progress = progress,
        )
        Box(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
            Column(Modifier.fillMaxSize()) {
                when {
                    comics == null -> LoadingState(Modifier.fillMaxSize())
                    all.isEmpty() && search.isNotBlank() -> EmptyState(
                        title = "未找到「$search」",
                        description = null,
                        icon = Icons.Outlined.Search,
                        shape = MaterialShapes.Clover8Leaf,
                        modifier = Modifier.fillMaxSize(),
                    )
                    all.isEmpty() -> {
                        if (topCard != null) {
                            DownloadsStatusCard(
                                state = topCard,
                                onOpenSettings = onOpenSettings,
                                onPauseAll = { act { pauseAll() } },
                                onResumeAll = { act { resumeAll() } },
                                onRetryAll = { act { retryFailed() } },
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                            )
                        }
                        DownloadsEmpty(onBrowse, Modifier.weight(1f).fillMaxWidth())
                    }
                    else -> {
                        val contentPadding = PaddingValues(
                            bottom = padding.calculateBottomPadding() + if (selecting) 112.dp else 24.dp,
                        )
                        LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding) {
                            item(key = "downloads_chips") {
                                SortAndFolderBar(
                                    sort = sort,
                                    sortMenu = sortMenu,
                                    onSortMenuChange = { sortMenu = it },
                                    onSortSelect = { sortName = it.name; sortMenu = false },
                                    folders = folders,
                                    selectedFolder = folder,
                                    onFolderSelect = { folder = it },
                                )
                            }
                            if (topCard != null) {
                                item(key = "downloads_status_card") {
                                    DownloadsStatusCard(
                                        state = topCard,
                                        onOpenSettings = onOpenSettings,
                                        onPauseAll = { act { pauseAll() } },
                                        onResumeAll = { act { resumeAll() } },
                                        onRetryAll = { act { retryFailed() } },
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                    )
                                }
                            }
                            if (visible.isEmpty()) {
                                item(key = "downloads_filter_empty") {
                                    EmptyState(
                                        title = "该文件夹下暂无下载",
                                        description = null,
                                        icon = Icons.Outlined.Folder,
                                        shape = MaterialShapes.Clover8Leaf,
                                        modifier = Modifier.fillParentMaxHeight(0.75f).fillMaxWidth(),
                                    )
                                }
                            } else {
                                items(visible, key = { it.comicId }) { comic ->
                                    val isSelected = comic.comicId in selection
                                    UnifiedDownloadRow(
                                        comic = comic,
                                        waitingForUnmetered = waitingForUnmetered,
                                        failedPictures = failedPictureCounts[comic.comicId] ?: 0,
                                        selecting = selecting,
                                        selected = isSelected,
                                        modifier = Modifier.animateItem().then(
                                            if (selecting) Modifier.semantics { selected = isSelected } else Modifier,
                                        ),
                                        onClick = {
                                            if (selecting) {
                                                selection = if (isSelected) selection - comic.comicId else selection + comic.comicId
                                            } else {
                                                onOpenDetail(comic.comicId)
                                            }
                                        },
                                        onLongClick = {
                                            selection = if (isSelected) selection - comic.comicId else selection + comic.comicId
                                        },
                                        onPause = { act { pause(comic.comicId) } },
                                        onResume = { act { resume(comic.comicId) } },
                                        onRetry = { act { retryFailed(comic.comicId) } },
                                        onRead = { onReadDownloaded(comic.comicId) },
                                        onSelect = { selection = selection + comic.comicId },
                                        onDelete = { pendingDelete = listOf(comic) },
                                    )
                                }
                            }
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = selecting,
                enter = fadeIn(motion.fastEffectsSpec()),
                exit = fadeOut(motion.fastEffectsSpec()),
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = padding.calculateBottomPadding() + 20.dp),
            ) {
                HorizontalFloatingToolbar(expanded = true) {
                    ToolbarAction(Icons.Outlined.Delete, "删除", destructive = true) {
                        pendingDelete = all.filter { it.comicId in selection }
                    }
                }
            }
        }
    }

    pendingDelete?.let { targets ->
        val finished = targets.all { it.status == DownloadStatus.DONE }
        AlertDialog(
            properties = secureDialogProperties(),
            onDismissRequest = { pendingDelete = null },
            title = { Text(if (targets.size == 1) "删除「${targets.first().title}」？" else "删除 ${targets.size} 本漫画？") },
            text = {
                Text(
                    if (finished) "已下载的文件会一并删除"
                    else "移出下载队列并删除已下载的文件",
                )
            },
            confirmButton = {
                AppButton(
                    onClick = {
                        val ids = targets.map { it.comicId }
                        pendingDelete = null
                        selection = emptySet()
                        act("删除失败") { ids.forEach { delete(it) } }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text("删除") }
            },
            dismissButton = { AppTextButton(onClick = { pendingDelete = null }) { Text("取消") } },
        )
    }
}

private sealed interface TopStatusCardState {
    data class StorageProblem(val problem: DownloadStorageProblem) : TopStatusCardState
    data class Downloading(val progress: DownloadProgress, val throttled: Boolean) : TopStatusCardState
    data object WaitingForUnmetered : TopStatusCardState
    data object Paused : TopStatusCardState
    data class Failed(val comicCount: Int, val pictureCount: Int) : TopStatusCardState
}

private fun resolveTopStatusCard(
    storageProblem: DownloadStorageProblem?,
    hasActive: Boolean,
    waitingForUnmetered: Boolean,
    hasPaused: Boolean,
    failedComics: List<DownloadComic>,
    failedPictureCounts: Map<String, Int>,
    progress: DownloadProgress,
): TopStatusCardState? = when {
    storageProblem != null -> TopStatusCardState.StorageProblem(storageProblem)
    hasActive && !waitingForUnmetered -> TopStatusCardState.Downloading(
        progress = progress,
        throttled = progress.effectiveThreads < progress.configuredThreads,
    )
    hasActive && waitingForUnmetered -> TopStatusCardState.WaitingForUnmetered
    hasPaused -> TopStatusCardState.Paused
    failedComics.isNotEmpty() -> TopStatusCardState.Failed(
        comicCount = failedComics.size,
        pictureCount = failedComics.sumOf { failedPictureCounts[it.comicId] ?: 0 },
    )
    else -> null
}

@Composable
private fun SortAndFolderBar(
    sort: DoneSort,
    sortMenu: Boolean,
    onSortMenuChange: (Boolean) -> Unit,
    onSortSelect: (DoneSort) -> Unit,
    folders: List<String>,
    selectedFolder: String?,
    onFolderSelect: (String?) -> Unit,
) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        item(key = "sort_chip") {
            Box {
                FilterChip(
                    selected = false,
                    onClick = { onSortMenuChange(true) },
                    label = { Text(sort.label) },
                    leadingIcon = {
                        Icon(Icons.AutoMirrored.Outlined.Sort, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                    trailingIcon = {
                        Icon(Icons.Outlined.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
                    },
                )
                DropdownMenu(
                    expanded = sortMenu,
                    onDismissRequest = { onSortMenuChange(false) },
                    properties = securePopupProperties(focusable = true),
                ) {
                    DoneSort.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            leadingIcon = {
                                if (option == sort) {
                                    Icon(Icons.Outlined.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                                } else {
                                    Spacer(Modifier.size(18.dp))
                                }
                            },
                            onClick = { onSortSelect(option) },
                        )
                    }
                }
            }
        }
        if (folders.isNotEmpty()) {
            item(key = "folder_all") {
                FilterChip(
                    selected = selectedFolder == null,
                    onClick = { onFolderSelect(null) },
                    label = { Text("全部文件夹") },
                )
            }
            items(folders, key = { "folder_$it" }) { name ->
                FilterChip(
                    selected = selectedFolder == name,
                    onClick = { onFolderSelect(if (selectedFolder == name) null else name) },
                    label = { Text(name) },
                    leadingIcon = { Icon(Icons.Outlined.Folder, contentDescription = null, modifier = Modifier.size(18.dp)) },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadsStatusCard(
    state: TopStatusCardState,
    onOpenSettings: () -> Unit,
    onPauseAll: () -> Unit,
    onResumeAll: () -> Unit,
    onRetryAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val container: Color
    val content: Color
    val badgeContainer: Color
    val badgeContent: Color
    val badgeIcon: ImageVector
    val title: String
    val subtitle: String

    when (state) {
        is TopStatusCardState.StorageProblem -> {
            container = colors.errorContainer
            content = colors.onErrorContainer
            badgeContainer = colors.error
            badgeContent = colors.onError
            badgeIcon = Icons.Outlined.FolderOff
            title = "下载目录授权已失效"
            subtitle = when {
                state.problem.newDownloadsUseAppStorage && state.problem.unreadableDownloads > 0 ->
                    "新下载会存到应用内部存储，${state.problem.unreadableDownloads} 本需重新授权"
                state.problem.newDownloadsUseAppStorage -> "新下载会存到应用内部存储"
                else -> "${state.problem.unreadableDownloads} 本下载目录无法读取，请重新授权"
            }
        }
        is TopStatusCardState.Downloading -> {
            val speed = "${context.formatBytes(state.progress.bytesPerSecond)}/s"
            if (state.throttled) {
                container = colors.tertiaryContainer
                content = colors.onTertiaryContainer
                badgeContainer = colors.tertiary
                badgeContent = colors.onTertiary
                badgeIcon = Icons.Outlined.Speed
                title = "服务器限流 · $speed"
                subtitle = "当前 ${state.progress.effectiveThreads} 个线程 · 已设 ${state.progress.configuredThreads} 个"
            } else {
                container = colors.primaryContainer
                content = colors.onPrimaryContainer
                badgeContainer = colors.primary
                badgeContent = colors.onPrimary
                badgeIcon = Icons.Outlined.Download
                title = "下载中 · $speed"
                subtitle = buildString {
                    append("${state.progress.effectiveThreads} 个线程 · 剩余 ${state.progress.remainingPictures} 张")
                    eta(state.progress)?.let { append(" · 约 $it") }
                }
            }
        }
        TopStatusCardState.WaitingForUnmetered -> {
            container = colors.surfaceContainerHighest
            content = colors.onSurface
            badgeContainer = colors.surfaceContainerLow
            badgeContent = colors.onSurfaceVariant
            badgeIcon = Icons.Outlined.WifiOff
            title = "等待不计流量的网络"
            subtitle = "连接不计流量的网络后自动继续"
        }
        TopStatusCardState.Paused -> {
            container = colors.surfaceContainerHighest
            content = colors.onSurface
            badgeContainer = colors.surfaceContainerLow
            badgeContent = colors.onSurfaceVariant
            badgeIcon = Icons.Outlined.Pause
            title = "已暂停"
            subtitle = "点按继续全部下载"
        }
        is TopStatusCardState.Failed -> {
            container = colors.errorContainer
            content = colors.onErrorContainer
            badgeContainer = colors.error
            badgeContent = colors.onError
            badgeIcon = Icons.Outlined.ErrorOutline
            title = if (state.pictureCount > 0) {
                "${state.comicCount} 本下载失败 · ${state.pictureCount} 张"
            } else {
                "${state.comicCount} 本下载失败"
            }
            subtitle = "请检查网络或切换分流"
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = container, contentColor = content),
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Static cookie badge so long queues do not redraw on every vsync.
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .background(badgeContainer, MaterialShapes.Cookie9Sided.toShape()),
                contentAlignment = Alignment.Center,
            ) {
                Icon(badgeIcon, contentDescription = null, tint = badgeContent, modifier = Modifier.size(22.dp))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = content.copy(alpha = 0.82f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when (state) {
                is TopStatusCardState.StorageProblem -> AppButton(
                    onClick = onOpenSettings,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                ) { Text("去设置") }
                is TopStatusCardState.Downloading -> AppFilledIconButton(
                    onClick = onPauseAll,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = if (state.throttled) colors.tertiary else colors.primary,
                        contentColor = if (state.throttled) colors.onTertiary else colors.onPrimary,
                    ),
                ) { Icon(Icons.Outlined.Pause, contentDescription = "全部暂停") }
                TopStatusCardState.WaitingForUnmetered -> AppFilledIconButton(
                    onClick = onPauseAll,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                ) { Icon(Icons.Outlined.Pause, contentDescription = "全部暂停") }
                TopStatusCardState.Paused -> AppFilledIconButton(
                    onClick = onResumeAll,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = colors.primary,
                        contentColor = colors.onPrimary,
                    ),
                ) { Icon(Icons.Outlined.PlayArrow, contentDescription = "全部继续") }
                is TopStatusCardState.Failed -> AppButton(
                    onClick = onRetryAll,
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = colors.onError),
                ) { Text("全部重试") }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun UnifiedDownloadRow(
    comic: DownloadComic,
    waitingForUnmetered: Boolean,
    failedPictures: Int,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onRead: () -> Unit,
    onSelect: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val successColor = PicaTheme.extendedColors.success
    val cover = rememberCover(comic)
    val waiting = waitingForUnmetered && (comic.status == DownloadStatus.RUNNING || comic.status == DownloadStatus.QUEUED)
    var rowMenu by remember { mutableStateOf(false) }

    val statusIcon: ImageVector
    val statusIconTint: Color
    val statusTextColor: Color
    val statusText: String
    when {
        waiting -> {
            statusIcon = Icons.Outlined.WifiOff
            statusIconTint = colors.onSurfaceVariant
            statusTextColor = colors.onSurfaceVariant
            statusText = if (comic.selectedEpCount > 0) {
                "等待不计流量的网络 · ${comic.completedEpCount}/${comic.selectedEpCount} 话"
            } else {
                "等待不计流量的网络"
            }
        }
        comic.status == DownloadStatus.RUNNING -> {
            statusIcon = Icons.Outlined.Downloading
            statusIconTint = colors.primary
            statusTextColor = colors.primary
            statusText = if (comic.selectedPictureCount > 0) {
                "下载中 · ${comic.completedEpCount}/${comic.selectedEpCount} 话 · ${comic.completedPictureCount}/${comic.selectedPictureCount} 张"
            } else {
                "正在读取章节"
            }
        }
        comic.status == DownloadStatus.QUEUED -> {
            statusIcon = Icons.Outlined.Schedule
            statusIconTint = colors.onSurfaceVariant
            statusTextColor = colors.onSurfaceVariant
            statusText = if (comic.selectedEpCount > 0) "排队中 · ${comic.selectedEpCount} 话" else "排队中 · 正在读取章节"
        }
        comic.status == DownloadStatus.PAUSED -> {
            statusIcon = Icons.Outlined.PauseCircle
            statusIconTint = colors.onSurfaceVariant
            statusTextColor = colors.onSurfaceVariant
            statusText = when {
                comic.selectedPictureCount > 0 ->
                    "已暂停 · ${comic.completedEpCount}/${comic.selectedEpCount} 话 · ${comic.completedPictureCount}/${comic.selectedPictureCount} 张"
                comic.selectedEpCount > 0 ->
                    "已暂停 · ${comic.completedEpCount}/${comic.selectedEpCount} 话"
                else -> "已暂停"
            }
        }
        comic.status == DownloadStatus.FAILED -> {
            statusIcon = Icons.Filled.Error
            statusIconTint = colors.error
            statusTextColor = colors.error
            val reason = comic.error?.takeIf { it.isNotBlank() }
            statusText = when {
                failedPictures > 0 && reason != null -> "$failedPictures 张失败 · $reason"
                failedPictures > 0 -> "$failedPictures 张失败"
                reason != null -> "下载失败 · $reason"
                else -> "下载失败"
            }
        }
        else -> {
            statusIcon = Icons.Outlined.DownloadDone
            statusIconTint = successColor
            statusTextColor = colors.onSurfaceVariant
            statusText = "${comic.completedEpCount} 话 · ${context.formatBytes(comic.downloadedBytes)}"
        }
    }

    val container = if (selected) colors.secondaryContainer else Color.Transparent
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .clip(MaterialTheme.shapes.large)
            .background(container)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(start = 8.dp, end = if (selecting) 12.dp else 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DownloadCover(coverUrl = cover, selecting = selecting, selected = selected)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = if (selecting) 0.dp else 4.dp)) {
            Text(
                comic.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (comic.author.isNotBlank()) {
                Text(
                    comic.author,
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.padding(top = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(statusIcon, contentDescription = null, tint = statusIconTint, modifier = Modifier.size(16.dp))
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelMedium,
                    color = statusTextColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            when {
                waiting -> {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { comic.fraction() }, modifier = Modifier.fillMaxWidth())
                }
                comic.status == DownloadStatus.RUNNING -> {
                    Spacer(Modifier.height(6.dp))
                    // Still wave: avoids redrawing every frame while a download stays active.
                    LinearWavyProgressIndicator(
                        progress = { comic.fraction() },
                        modifier = Modifier.fillMaxWidth(),
                        waveSpeed = 0.dp,
                    )
                }
                comic.status == DownloadStatus.PAUSED -> {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(progress = { comic.fraction() }, modifier = Modifier.fillMaxWidth())
                }
                comic.status == DownloadStatus.FAILED -> {
                    Spacer(Modifier.height(6.dp))
                    LinearProgressIndicator(
                        progress = { comic.fraction() },
                        color = colors.error,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                else -> Unit
            }
        }
        if (!selecting) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                when {
                    waiting || comic.status == DownloadStatus.RUNNING -> AppFilledTonalIconButton(onClick = onPause) {
                        Icon(Icons.Outlined.Pause, contentDescription = "暂停")
                    }
                    comic.status == DownloadStatus.PAUSED -> OutlinedIconButton(
                        onClick = onResume,
                        shapes = IconButtonDefaults.shapes(),
                    ) {
                        Icon(Icons.Outlined.PlayArrow, contentDescription = "继续")
                    }
                    comic.status == DownloadStatus.FAILED -> AppFilledTonalIconButton(onClick = onRetry) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "重试")
                    }
                    else -> Unit
                }
                Box {
                    AppIconButton(onClick = { rowMenu = true }) {
                        Icon(Icons.Outlined.MoreVert, contentDescription = "更多操作")
                    }
                    DropdownMenu(
                        expanded = rowMenu,
                        onDismissRequest = { rowMenu = false },
                        properties = securePopupProperties(focusable = true),
                    ) {
                        DropdownMenuItem(
                            text = { Text("阅读") },
                            leadingIcon = { Icon(Icons.AutoMirrored.Outlined.MenuBook, contentDescription = null) },
                            enabled = comic.completedEpCount > 0 || comic.status == DownloadStatus.DONE,
                            onClick = { rowMenu = false; onRead() },
                        )
                        DropdownMenuItem(
                            text = { Text("多选") },
                            leadingIcon = { Icon(Icons.Outlined.Checklist, contentDescription = null) },
                            onClick = { rowMenu = false; onSelect() },
                        )
                        DropdownMenuItem(
                            text = { Text("删除") },
                            leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                            onClick = { rowMenu = false; onDelete() },
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadsEmpty(onBrowse: () -> Unit, modifier: Modifier = Modifier) {
    Box(modifier, contentAlignment = Alignment.Center) {
        StatusPane(
            title = "还没有下载",
            description = "在详情页点「下载」",
            icon = Icons.Outlined.Download,
            shape = MaterialShapes.Sunny,
            actions = {
                AppButton(onClick = onBrowse) {
                    Icon(Icons.Outlined.Explore, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("去发现")
                }
            },
        )
    }
}

@Composable
internal fun rememberCover(comic: DownloadComic): String? {
    val container = LocalAppContainer.current
    val manager = rememberDownloadManager()
    val cover by produceState<String?>(null, comic.comicId, comic.storageRoot, comic.thumbFilePath, comic.thumbPath, comic.status) {
        value = withContext(Dispatchers.IO) {
            val local = try { manager.files.coverLocation(comic) } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) { null }
            when (local) {
                is DownloadedFileLocation.OnDisk -> local.file.toURI().toString()
                is DownloadedFileLocation.Document -> local.uri
                null -> container.safeImageUrl(comic.thumbFileServer, comic.thumbPath)
            }
        }
    }
    return cover
}

@Composable
internal fun DownloadStorageNotice(manager: DownloadManager, snackbar: SnackbarHostState) {
    val notice by manager.files.storageNotice.collectAsStateWithLifecycle()
    LaunchedEffect(notice) {
        notice?.let { snackbar.showSnackbar(it); manager.files.clearStorageNotice() }
    }
}

private fun DownloadComic.fraction(): Float =
    if (selectedPictureCount <= 0) 0f else (completedPictureCount.toFloat() / selectedPictureCount).coerceIn(0f, 1f)

/** The row's cover; the selection mark sits on it only while the list is selecting, as on the comic covers. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DownloadCover(coverUrl: String?, selecting: Boolean, selected: Boolean) {
    Box {
        ComicCover(coverUrl = coverUrl, contentDescription = null, modifier = Modifier.width(56.dp))
        AnimatedVisibility(
            visible = selecting,
            enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()),
            exit = scaleOut(MaterialTheme.motionScheme.fastSpatialSpec()),
            modifier = Modifier.align(Alignment.TopEnd).padding(2.dp),
        ) { SelectionMark(selected) }
    }
}

private fun eta(progress: DownloadProgress): String? {
    if (progress.bytesPerSecond <= 0 || progress.completedPictures <= 0) return null
    val average = progress.downloadedBytes / progress.completedPictures
    val seconds = progress.remainingPictures * average / progress.bytesPerSecond
    return when {
        seconds < 60 -> "不到 1 分钟"
        seconds < 3_600 -> "${seconds / 60} 分钟"
        else -> "${seconds / 3_600} 小时 ${(seconds % 3_600) / 60} 分"
    }
}
