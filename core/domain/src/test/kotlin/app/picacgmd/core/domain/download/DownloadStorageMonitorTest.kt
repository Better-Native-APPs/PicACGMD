package app.picacgmd.core.domain.download

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.data.settings.SettingsRepository
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
internal class DownloadStorageMonitorTest {
    private val root = Files.createTempDirectory("picacgmd-storage-monitor-").toFile()
    private val tree = FakeDownloadTreeAccess()
    private val files = DownloadFileStore({ root }, { root }, { File(root, "staging") }) {
        TreeDownloadBackend(tree)
    }
    private val dao = FakeDownloadDao()
    private val settings = SettingsRepository(object : DataStore<Preferences> {
        override val data = MutableStateFlow(emptyPreferences())
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            transform(data.value).also { data.value = it }
    })

    @AfterTest
    fun tearDown() { root.deleteRecursively() }

    @Test
    fun aRevokedSelectionKeepsTheFallbackNoticeUntilAnExplicitChoiceAndCountsTheAffectedDownloads() = runTest {
        val monitor = DownloadStorageMonitor(dao, files, settings)
        monitor.setDownloadLocation(tree.treeUri)
        dao.upsertComic(DownloadComic("kept", "Kept", storageRoot = tree.treeUri))
        dao.upsertComic(DownloadComic("removing", "Removing", storageRoot = tree.treeUri, status = DownloadStatus.DELETING))
        tree.readable = false

        monitor.validateDownloadLocation()
        assertNull(settings.settings.first().downloadTreeUri)
        assertEquals(DownloadStorageProblem(true, 1), monitor.storageProblem.value)
        assertNotNull(files.storageNotice.value)
        files.clearStorageNotice()
        monitor.validateDownloadLocation()
        assertEquals(DownloadStorageProblem(true, 1), monitor.storageProblem.value)

        monitor.setDownloadLocation(null)
        assertEquals(DownloadStorageProblem(false, 1), monitor.storageProblem.value)
        tree.readable = true
        monitor.validateDownloadLocation()
        assertNull(monitor.storageProblem.value)
    }

    @Test
    fun repeatedReadFailuresRecheckOldRootsWithoutChangingTheCurrentInternalLocation() = runTest {
        val monitor = DownloadStorageMonitor(dao, files, settings)
        val comic = DownloadComic("old", "Old", storageRoot = tree.treeUri)
        dao.upsertComic(comic)
        backgroundScope.launch { monitor.observeAccessFailures() }
        runCurrent()

        repeat(2) {
            tree.readable = false
            assertFailsWith<DownloadStorageAccessException> { files.requireReadAccess(comic) }
            runCurrent()
            assertEquals(DownloadStorageProblem(false, 1), monitor.storageProblem.value)
            assertNull(settings.settings.first().downloadTreeUri)

            tree.readable = true
            monitor.validateDownloadLocation()
            assertNull(monitor.storageProblem.value)
            assertNotNull(files.storageNotice.value)
        }
    }
}
