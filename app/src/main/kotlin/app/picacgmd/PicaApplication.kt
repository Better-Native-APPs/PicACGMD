package app.picacgmd

import android.app.Application
import android.util.Log
import coil3.SingletonImageLoader
import app.picacgmd.backup.SystemBackupRestore
import app.picacgmd.core.domain.di.AppContainer
import app.picacgmd.core.domain.download.DownloadManager
import app.picacgmd.core.domain.download.DownloadManagerOwner
import app.picacgmd.core.domain.session.SessionState
import app.picacgmd.feature.sync.isSyncWifiAvailable
import app.picacgmd.feature.sync.requestHistorySyncAfterSessionReady
import app.picacgmd.reader.ReaderPersistence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class PicaApplication : Application(), DownloadManagerOwner {
    lateinit var appContainer: AppContainer
        private set
    override val downloadManager: DownloadManager by lazy {
        DownloadManager(
            apiProvider = { appContainer.networkConfigProvider.current.api },
            imageClientProvider = { appContainer.networkConfigProvider.current.imageClient },
            dao = appContainer.database.downloadDao(),
            settingsRepository = appContainer.settingsRepository,
            context = this,
            scope = applicationScope,
            imageUrlProvider = appContainer.networkConfigProvider::imageUrl,
        )
    }
    /** Outlives every screen; use for work that must finish even if the UI is swapped out (e.g. by the app lock). */
    internal val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        SystemBackupRestore.onApplicationCreate(this)
        appContainer = AppContainer(this, syncWifiAvailable = { isSyncWifiAvailable(this) })
        ReaderPersistence.bindHistorySync(appContainer.webDavSync::requestAutomaticSync)
        SingletonImageLoader.setSafe { appContainer.imageLoader }
        applicationScope.launch { downloadManager.start() }
        applicationScope.launch {
            try {
                val session = appContainer.sessionManager
                session.awaitReady()
                if (session.state.value is SessionState.SignedIn) downloadManager.completeStoredComics()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Log.w("PicACGMD", "Stored download metadata completion failed", exception)
            }
        }
        applicationScope.launch {
            requestHistorySyncAfterSessionReady(appContainer.webDavSync, appContainer.sessionManager::awaitReady,
                appContainer.webDavSync::recordAutomaticFailure)
        }
        applicationScope.launch {
            try {
                appContainer.onAppOpen()
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                // Optional sign-in/punch-in/subscription refresh must not crash the application.
                Log.w("PicACGMD", "App-open refresh failed", exception)
            }
        }
    }
}
