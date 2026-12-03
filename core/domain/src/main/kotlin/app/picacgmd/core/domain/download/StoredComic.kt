package app.picacgmd.core.domain.download

import app.picacgmd.core.data.db.DownloadComic
import app.picacgmd.core.network.ComicInfo
import app.picacgmd.core.network.Ep
import app.picacgmd.core.network.PicaImage
import app.picacgmd.core.network.PicaJson

/** Comic information and catalogue kept independently of the chapters selected for download. */
data class StoredComic(
    val comic: ComicInfo,
    val eps: List<Ep>,
    val complete: Boolean,
    val wholeCatalogue: Boolean,
    val savedAtMillis: Long,
    val cover: DownloadedFileLocation?,
    val avatar: DownloadedFileLocation?,
)

internal fun DownloadComic.storedSnapshot(): ComicInfo = ComicInfo(
    id = comicId, title = title, author = author, description = description,
    categories = categoriesJson.decodeStoredOrNull<List<String>>().orEmpty(),
    tags = tagsJson.decodeStoredOrNull<List<String>>().orEmpty(),
    thumb = if (thumbFileServer.isBlank() && thumbPath.isBlank()) null else PicaImage(thumbFileServer, thumbPath),
)

internal inline fun <reified T> String.decodeStoredOrNull(): T? =
    if (isBlank()) null else try { PicaJson.decodeFromString<T>(this) } catch (_: Exception) { null }
