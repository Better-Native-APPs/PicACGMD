package app.picacgmd.feature.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.data.db.DownloadEp
import app.picacgmd.core.data.db.DownloadStatus
import app.picacgmd.core.domain.di.AppContainer
import app.picacgmd.core.domain.download.DownloadManager
import app.picacgmd.core.domain.download.DownloadedFileLocation
import app.picacgmd.core.domain.download.StoredComic
import app.picacgmd.core.domain.repository.ReadingProgress
import app.picacgmd.core.domain.repository.containsKeyword
import app.picacgmd.core.domain.repository.isComicHidden
import app.picacgmd.core.domain.repository.minusKeywords
import app.picacgmd.core.domain.repository.plusKeywords
import app.picacgmd.core.domain.repository.toSimple
import app.picacgmd.core.network.ComicInfo
import app.picacgmd.core.network.ComicSimple
import app.picacgmd.core.network.Comment
import app.picacgmd.core.network.Ep
import app.picacgmd.feature.comics.readable
import app.picacgmd.util.suspendRunCatching
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

data class DetailState(
    val loading: Boolean = true,
    val error: String? = null,
    val comic: ComicInfo? = null,
    val hiddenByRule: Boolean = false,
    val eps: List<Ep>? = null,
    val epsError: String? = null,
    val recommendations: List<ComicSimple> = emptyList(),
    val comments: List<Comment> = emptyList(),
    val commentsLoaded: Boolean = false,
    val liking: Boolean = false,
    val favouriting: Boolean = false,
    val offline: Boolean = false,
    val retryingOnline: Boolean = false,
    val storedComplete: Boolean = true,
    val savedAtMillis: Long? = null,
    val localCover: String? = null,
    val localAvatar: String? = null,
)

/** Library-side state that lives in the local database and updates live. */
data class LibraryState(
    val progress: ReadingProgress? = null,
    val subscribed: Boolean = false,
    /** Chapters whose download has finished. */
    val downloadedEpIds: Set<String> = emptySet(),
    /** Pictures in the chapter being read, the 22 of 「看到 14/22」; null until the API has answered. */
    val currentEpPages: Int? = null,
)

/** Live download state of this comic on the device. */
data class DetailDownloadState(
    val comic: DownloadComic? = null,
    val chapters: Map<String, DownloadEp> = emptyMap(),
    val waitingForUnmetered: Boolean = false,
) {
    val activeComic: DownloadComic? get() = comic?.takeUnless { it.status == DownloadStatus.DELETING }
    val hasDownload: Boolean get() = activeComic != null
    val failedChapterCount: Int get() = chapters.values.count { it.status == DownloadStatus.FAILED }
    val firstFailureReason: String? get() =
        chapters.values.firstOrNull { it.status == DownloadStatus.FAILED && !it.error.isNullOrBlank() }?.error
            ?: activeComic?.error?.takeIf { it.isNotBlank() }
    val downloadedChapterCount: Int get() = chapters.values.count { it.status == DownloadStatus.DONE }
}

/** A tag or category that has just been put into the hidden keywords ([blocked]) or taken out. */
data class KeywordChange(val keyword: String, val blocked: Boolean)

data class TagFavouriteChange(val tag: String, val added: Boolean)

internal interface DetailDownloads {
    val waitingForUnmetered: Flow<Boolean>
    fun observeComic(comicId: String): Flow<DownloadComic?>
    fun observeChapters(comicId: String): Flow<List<DownloadEp>>
    fun observeStoredComic(comicId: String): Flow<StoredComic?>
    suspend fun refreshStoredComic(comic: ComicInfo, eps: List<Ep>? = null)
    suspend fun pause(comicId: String)
    suspend fun resume(comicId: String)
    suspend fun retryFailed(comicId: String)
    suspend fun retryChapter(epId: String)
    suspend fun delete(comicId: String)
    suspend fun deleteChapter(epId: String)
}

private class DownloadManagerDetailDownloads(private val manager: DownloadManager) : DetailDownloads {
    // Some unit tests allocate a DAO-only DownloadManager shell without running its constructor.
    private val hasEngine: Boolean = try {
        val progress: Any? = manager.progress
        progress != null
    } catch (_: Throwable) {
        false
    }

    override val waitingForUnmetered: Flow<Boolean> = if (hasEngine) manager.waitingForUnmetered else flowOf(false)
    override fun observeComic(comicId: String): Flow<DownloadComic?> = manager.observeComic(comicId)
    override fun observeChapters(comicId: String): Flow<List<DownloadEp>> = manager.observeChapters(comicId)
    override fun observeStoredComic(comicId: String): Flow<StoredComic?> =
        if (hasEngine) manager.observeStoredComic(comicId) else flowOf(null)

    override suspend fun refreshStoredComic(comic: ComicInfo, eps: List<Ep>?) {
        if (hasEngine) manager.refreshStoredComic(comic, eps)
    }

    override suspend fun pause(comicId: String) = manager.pause(comicId)
    override suspend fun resume(comicId: String) = manager.resume(comicId)
    override suspend fun retryFailed(comicId: String) {
        manager.retryFailed(comicId)
    }

    override suspend fun retryChapter(epId: String) {
        manager.retryChapter(epId)
    }

    override suspend fun delete(comicId: String) = manager.delete(comicId)
    override suspend fun deleteChapter(epId: String) = manager.deleteChapter(epId)
}

private fun DownloadedFileLocation?.toModelUrl(): String? = when (this) {
    is DownloadedFileLocation.OnDisk -> file.toURI().toString()
    is DownloadedFileLocation.Document -> uri
    null -> null
}

class ComicDetailViewModel internal constructor(
    private val container: AppContainer,
    val comicId: String,
    private val downloads: DetailDownloads,
) : ViewModel() {
    constructor(
        container: AppContainer,
        comicId: String,
        downloads: DownloadManager,
    ) : this(container, comicId, DownloadManagerDetailDownloads(downloads))

    private val comics = container.comicRepository
    private val mutableState = MutableStateFlow(DetailState())
    val state: StateFlow<DetailState> = mutableState.asStateFlow()
    private val mutableMessages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = mutableMessages.asSharedFlow()
    private val mutableNotices = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val notices: SharedFlow<String> = mutableNotices.asSharedFlow()

    val showTagFavourites: StateFlow<Boolean> = container.settingsRepository.settings
        .map { it.showTagFavourites }.distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)
    val favouriteTags: StateFlow<Set<String>> = container.tagFavouriteRepository.favourites
        .map { tags -> tags.mapTo(HashSet()) { it.tag } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())
    private val mutableTagFavouriteChanges = MutableSharedFlow<TagFavouriteChange>(extraBufferCapacity = 4)
    val tagFavouriteChanges: SharedFlow<TagFavouriteChange> = mutableTagFavouriteChanges.asSharedFlow()

    val download: StateFlow<DetailDownloadState> = combine(
        downloads.observeComic(comicId),
        downloads.observeChapters(comicId).map { eps -> eps.associateBy(DownloadEp::epId) },
        downloads.waitingForUnmetered,
    ) { comic, chapters, waiting ->
        DetailDownloadState(comic = comic, chapters = chapters, waitingForUnmetered = waiting)
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DetailDownloadState())

    fun toggleTagFavourite(tag: String) {
        viewModelScope.launch {
            try {
                val added = container.tagFavouriteRepository.toggle(tag)
                mutableTagFavouriteChanges.tryEmit(TagFavouriteChange(tag, added))
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (exception: Exception) {
                mutableMessages.tryEmit(exception.readable())
            }
        }
    }

    /** Chapter order → picture count, so coming back from the reader does not ask again. */
    private val epPageCounts = HashMap<Int, Int>()

    @OptIn(ExperimentalCoroutinesApi::class)
    val library: StateFlow<LibraryState> = combine(
        container.historyRepository.observeProgress(comicId),
        container.subscriptionRepository.observe(comicId).map { it != null },
        // Download progress rewrites these rows constantly; only the set of finished chapters matters here.
        downloads.observeChapters(comicId)
            .map { eps -> eps.filter { it.status == DownloadStatus.DONE }.mapTo(HashSet(), DownloadEp::epId) }
            .distinctUntilChanged(),
    ) { progress, subscribed, downloaded ->
        LibraryState(progress, subscribed, downloaded)
    }.transformLatest { library ->
        // The count travels with the progress it belongs to, so a new chapter never shows the old total.
        val epOrder = library.progress?.epOrder
        val known = epOrder?.let { epPageCounts[it] }
        emit(library.copy(currentEpPages = known))
        if (epOrder != null && known == null) {
            fetchEpPages(epOrder)?.let { emit(library.copy(currentEpPages = it)) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LibraryState())

    /** The hidden keywords, for marking the tag and category chips that are blocked. */
    val hiddenKeywords: StateFlow<List<String>> = container.settingsRepository.settings
        .map { it.hiddenKeywords }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val mutableKeywordChanges = MutableSharedFlow<KeywordChange>(extraBufferCapacity = 4)
    val keywordChanges: SharedFlow<KeywordChange> = mutableKeywordChanges.asSharedFlow()
    private val keywordWrites = Mutex()

    init {
        load()
        // Keep local cover/avatar fresh and mirror stored chapter updates while viewing offline.
        viewModelScope.launch {
            downloads.observeStoredComic(comicId).collect { stored ->
                mutableState.update { current ->
                    val cover = stored?.cover.toModelUrl()
                    val avatar = stored?.avatar.toModelUrl()
                    if (stored != null && current.offline) {
                        current.copy(
                            comic = stored.comic,
                            eps = stored.eps,
                            storedComplete = stored.complete,
                            savedAtMillis = stored.savedAtMillis,
                            localCover = cover,
                            localAvatar = avatar,
                        )
                    } else {
                        current.copy(localCover = cover, localAvatar = avatar)
                    }
                }
            }
        }
        // Follows the settings, so blocking a tag here changes the notice straight away. The
        // 「隐藏看过的漫画」 rule is left out: it is about lists, and every comic opened here counts as viewed.
        viewModelScope.launch {
            combine(mutableState.map { it.comic }.distinctUntilChanged(), container.settingsRepository.settings) { comic, settings ->
                comic != null && isComicHidden(comic.toSimple(), settings)
            }.distinctUntilChanged().collect { hidden -> mutableState.update { it.copy(hiddenByRule = hidden) } }
        }
    }

    /** Puts [word] into the hidden keywords, or takes it out when it is in there already, and reports which. */
    fun toggleHiddenKeyword(word: String) {
        val keyword = word.trim()
        if (keyword.isEmpty()) return
        viewModelScope.launch {
            writeHiddenKeyword(keyword, blocked = null)?.let { mutableKeywordChanges.tryEmit(KeywordChange(keyword, it)) }
        }
    }

    /**
     * Takes [change] back: the word it blocked is let through again, the word it let through is blocked
     * again. Nothing is reported, so the message offering the undo is not followed by another one.
     */
    fun undoKeywordChange(change: KeywordChange) {
        viewModelScope.launch { writeHiddenKeyword(change.keyword, blocked = !change.blocked) }
    }

    /**
     * Sets whether [keyword] is hidden, or flips it when [blocked] is null. Returns what it is now, or
     * null when the write failed and the failure went to [messages].
     */
    private suspend fun writeHiddenKeyword(keyword: String, blocked: Boolean?): Boolean? = try {
        // Read and written under one lock, so quick changes to several words never undo each other.
        keywordWrites.withLock {
            val current = container.settingsRepository.settings.first().hiddenKeywords
            val hidden = current.containsKeyword(keyword)
            val target = blocked ?: !hidden
            if (target != hidden) {
                container.settingsRepository.setHiddenKeywords(
                    if (target) current.plusKeywords(listOf(keyword)) else current.minusKeywords(listOf(keyword)),
                )
            }
            target
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        mutableMessages.tryEmit(error.readable())
        null
    }

    /** Best effort: without an answer the chapter row just says 「看到第 N 页」. */
    private suspend fun fetchEpPages(epOrder: Int): Int? {
        download.value.chapters.values.firstOrNull { it.epOrder == epOrder }
            ?.selectedPictureCount?.takeIf { it > 0 }
            ?.let { count ->
                epPageCounts[epOrder] = count
                return count
            }
        if (mutableState.value.offline) return null
        return try {
            comics.pictures(comicId, epOrder).pages.total.takeIf { it > 0 }?.also { epPageCounts[epOrder] = it }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            null
        }
    }

    fun load() {
        val wasOffline = mutableState.value.offline && mutableState.value.comic != null
        if (wasOffline) {
            mutableState.update { it.copy(retryingOnline = true, error = null) }
        } else {
            mutableState.update { it.copy(loading = true, error = null) }
        }
        viewModelScope.launch {
            try {
                val comic = comics.comicInfo(comicId)
                mutableState.update {
                    it.copy(
                        loading = false,
                        error = null,
                        comic = comic,
                        eps = if (wasOffline) null else it.eps,
                        epsError = null,
                        recommendations = if (wasOffline) emptyList() else it.recommendations,
                        comments = if (wasOffline) emptyList() else it.comments,
                        commentsLoaded = if (wasOffline) false else it.commentsLoaded,
                        offline = false,
                        retryingOnline = false,
                        storedComplete = true,
                        savedAtMillis = null,
                    )
                }
                suspendRunCatching { container.historyRepository.recordDetailView(comic) }
                suspendRunCatching { downloads.refreshStoredComic(comic) }
                val eps = async { suspendRunCatching { comics.allEps(comicId) } }
                val recommend = async { suspendRunCatching { comics.recommendations(comicId).items } }
                val comments = async { suspendRunCatching { container.commentRepository.comments(comicId) } }
                eps.await().fold(
                    { list ->
                        mutableState.update { it.copy(eps = list, epsError = null) }
                        suspendRunCatching { downloads.refreshStoredComic(comic, list) }
                    },
                    { error -> mutableState.update { it.copy(epsError = error.readable()) } },
                )
                recommend.await().onSuccess { list -> mutableState.update { it.copy(recommendations = list) } }
                comments.await().onSuccess { page ->
                    val preview = (page.topComments + page.comments.docs).distinctBy(Comment::id).take(3)
                    mutableState.update { it.copy(comments = preview, commentsLoaded = true) }
                }.onFailure { mutableState.update { it.copy(commentsLoaded = true) } }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Exception) {
                val stored = suspendRunCatching { downloads.observeStoredComic(comicId).first() }.getOrNull()
                when {
                    stored != null -> {
                        mutableState.update {
                            it.copy(
                                loading = false,
                                error = null,
                                comic = stored.comic,
                                eps = stored.eps,
                                epsError = null,
                                recommendations = emptyList(),
                                comments = emptyList(),
                                commentsLoaded = false,
                                offline = true,
                                retryingOnline = false,
                                storedComplete = stored.complete,
                                savedAtMillis = stored.savedAtMillis,
                                localCover = stored.cover.toModelUrl(),
                                localAvatar = stored.avatar.toModelUrl(),
                            )
                        }
                        if (wasOffline) mutableMessages.tryEmit(error.readable())
                    }
                    wasOffline -> {
                        mutableState.update { it.copy(loading = false, retryingOnline = false, error = null) }
                        mutableMessages.tryEmit(error.readable())
                    }
                    else -> {
                        mutableState.update { it.copy(loading = false, retryingOnline = false, error = error.readable()) }
                    }
                }
            }
        }
    }

    fun retryEps() {
        mutableState.update { it.copy(epsError = null) }
        viewModelScope.launch {
            suspendRunCatching { comics.allEps(comicId) }.fold(
                { list ->
                    mutableState.update { it.copy(eps = list) }
                    val comic = mutableState.value.comic
                    if (comic != null && !mutableState.value.offline) {
                        suspendRunCatching { downloads.refreshStoredComic(comic, list) }
                    }
                },
                { error -> mutableState.update { it.copy(epsError = error.readable()) } },
            )
        }
    }

    fun toggleLike() {
        val current = mutableState.value
        val comic = current.comic ?: return
        if (current.offline || current.liking) return
        // Optimistic: flip now, settle on the server answer.
        mutableState.update { it.copy(liking = true, comic = comic.copy(isLiked = !comic.isLiked, likesCount = comic.likesCount + if (comic.isLiked) -1 else 1)) }
        viewModelScope.launch {
            suspendRunCatching { comics.toggleLike(comicId) }
                .onSuccess { liked ->
                    mutableState.update { s ->
                        val c = s.comic ?: comic
                        s.copy(liking = false, comic = if (c.isLiked == liked) c else c.copy(isLiked = liked))
                    }
                    mutableState.value.comic?.let { updated -> suspendRunCatching { downloads.refreshStoredComic(updated) } }
                }
                .onFailure { error ->
                    mutableState.update { it.copy(liking = false, comic = comic) }
                    mutableMessages.tryEmit(error.readable())
                }
        }
    }

    fun toggleFavourite() {
        val current = mutableState.value
        val comic = current.comic ?: return
        if (current.offline || current.favouriting) return
        mutableState.update { it.copy(favouriting = true, comic = comic.copy(isFavourite = !comic.isFavourite)) }
        viewModelScope.launch {
            suspendRunCatching { comics.toggleFavourite(comicId) }
                .onSuccess { fav ->
                    mutableState.update { s -> s.copy(favouriting = false, comic = s.comic?.copy(isFavourite = fav)) }
                    mutableState.value.comic?.let { updated -> suspendRunCatching { downloads.refreshStoredComic(updated) } }
                    if (fav) {
                        try {
                            container.favouriteDownloads.onAdded(comic)?.let { mutableNotices.emit(it) }
                        } catch (cancel: CancellationException) {
                            throw cancel
                        } catch (exception: Exception) {
                            // The server favourite succeeded; a failed download must not roll it back.
                            mutableNotices.emit("已收藏，自动下载失败：${exception.readable()}")
                        }
                    }
                }
                .onFailure { error ->
                    mutableState.update { it.copy(favouriting = false, comic = comic) }
                    mutableMessages.tryEmit(error.readable())
                }
        }
    }

    fun toggleSubscribe() {
        val comic = mutableState.value.comic ?: return
        viewModelScope.launch {
            suspendRunCatching {
                if (library.value.subscribed) container.subscriptionRepository.unsubscribe(listOf(comicId))
                else container.subscriptionRepository.subscribe(comic)
            }.onFailure { mutableMessages.tryEmit(it.readable()) }
        }
    }

    fun pauseDownload() = runDownloadAction { downloads.pause(comicId) }
    fun resumeDownload() = runDownloadAction { downloads.resume(comicId) }
    fun retryFailedDownloads() = runDownloadAction { downloads.retryFailed(comicId) }
    fun retryChapterDownload(epId: String) = runDownloadAction { downloads.retryChapter(epId) }
    fun deleteDownload() = runDownloadAction { downloads.delete(comicId) }
    fun deleteChapterDownload(epId: String) = runDownloadAction { downloads.deleteChapter(epId) }

    private fun runDownloadAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            suspendRunCatching { action() }.onFailure { mutableMessages.tryEmit(it.readable()) }
        }
    }
}
