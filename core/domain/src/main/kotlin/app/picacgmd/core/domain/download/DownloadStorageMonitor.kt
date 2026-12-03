package app.picacgmd.core.domain.download

import app.picacgmd.core.data.db.DownloadDao
import app.picacgmd.core.data.settings.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

internal class DownloadStorageMonitor(
    private val dao: DownloadDao,
    private val files: DownloadFileStore,
    private val settings: SettingsRepository,
) {
    private val mutex = Mutex()
    private val mutableStorageProblem = MutableStateFlow<DownloadStorageProblem?>(null)
    val storageProblem: StateFlow<DownloadStorageProblem?> = mutableStorageProblem.asStateFlow()
    private var usingFallback = false

    suspend fun setDownloadLocation(treeUri: String?) = mutex.withLock {
        if (treeUri != null) files.validateTree(treeUri)
        settings.setDownloadTreeUri(treeUri)
        usingFallback = false
        refreshUnreadableDownloads()
    }

    suspend fun validateDownloadLocation() = mutex.withLock {
        settings.settings.first().downloadTreeUri?.let { tree ->
            usingFallback = files.selectStorageRoot(tree).unavailableTree != null
            if (usingFallback) settings.clearDownloadTreeUriIfMatches(tree)
        }
        refreshUnreadableDownloads()
    }

    suspend fun observeAccessFailures() {
        files.storageAccessFailures.collect { failures ->
            if (failures != 0L) validateDownloadLocation()
        }
    }

    private suspend fun refreshUnreadableDownloads() {
        val unreadable = dao.getNonDeletingComics()
            .mapNotNull { it.storageRoot?.takeIf { root -> root.startsWith("content://") } }
            .groupingBy { it }.eachCount()
            .entries.sumOf { (root, count) -> if (files.canReadRoot(root)) 0 else count }
        mutableStorageProblem.value =
            if (usingFallback || unreadable > 0) DownloadStorageProblem(usingFallback, unreadable) else null
    }
}
