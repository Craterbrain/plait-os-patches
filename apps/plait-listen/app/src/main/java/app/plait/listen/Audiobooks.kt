package app.plait.listen

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.io.File
import java.io.IOException
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal data class BookPart(
    val id: String,
    val uri: Uri,
    val duration: Long,
    val mediaId: String? = null,
    val path: String? = null,
    val size: Long? = null,
)


internal data class Audiobook(
    val id: String,
    val title: String,
    val author: String?,
    val narrator: String?,
    val parts: List<BookPart>,
    val chapters: List<Chapter>,
    val fileMetadata: TrackMetadata = TrackMetadata(title = title, artist = author),
    val metadata: TrackMetadata = fileMetadata,
    val overrideId: String? = null,
    val embeddedArt: Uri? = null,
    val folderArt: Uri? = null,
    val coverSelection: BookCoverSelection = BookCoverSelection(),
    val source: String = "This device",
    val series: String? = null,
    val serverKey: AbsKey? = null,
    val offlineAvailable: Boolean = true,
) {
    val selectedCoverPath get() = coverSelection.custom ?: coverSelection.apple ?: metadata.art
    val artUri get() = preferredBookCover(coverSelection.custom?.let(::detailsArtUri),
        (coverSelection.apple ?: metadata.art)?.let(::detailsArtUri), embeddedArt, folderArt)
    val detailsSource: DetailsSource get() {
        val part = parts.first()
        return DetailsSource(MediaFingerprint(part.mediaId ?: part.id, part.path, part.size, part.duration),
            fileMetadata, fileMetadata.title ?: title, (embeddedArt ?: folderArt)?.toString())
    }
    val duration = parts.sumOf { it.duration }
    val filterItem = FilterItem(
        FilterText(mapOf(
            TextField.Title to title, TextField.Author to author, TextField.Narrator to narrator,
            TextField.Source to source, TextField.Series to series, TextField.Album to metadata.album, TextField.AlbumArtist to metadata.albumArtist, TextField.Genre to metadata.genre,
        )),
        kind = MediaKind.Book, downloaded = offlineAvailable, duration = duration.takeIf { it > 0 }, year = metadata.year?.toLong(),
        explicit = metadata.explicit == true, hasChapters = chapters.isNotEmpty(),
        numbers = buildMap {
            releaseDateMillis(metadata)?.let { put(NumberField.ReleaseDate, it) }
            if (parts.all { it.size != null }) put(NumberField.FileSize, parts.sumOf { it.size ?: 0 })
        },
    )

    fun resume(state: BookState) = bookResume(parts.map { it.id }, parts.map { it.duration }, state)

    fun progress(state: BookState): Float {
        if (state.finished) return 1f
        if (duration <= 0 || state.partId == null) return 0f
        val part = parts.indexOfFirst { it.id == state.partId }
        if (part < 0) return 0f
        val elapsed = parts.take(part).sumOf { it.duration } + state.offset
        return (elapsed.toDouble() / duration).coerceIn(0.0, 1.0).toFloat()
    }

    fun items(): List<MediaItem> = parts.mapIndexed { index, part ->
        MediaItem.Builder().setUri(part.uri).setMediaId(part.id)
            .setMediaMetadata(
                MediaMetadata.Builder().setTitle(title).setArtist(author).setArtworkUri(artUri)
                    .setMediaType(MediaMetadata.MEDIA_TYPE_AUDIO_BOOK_CHAPTER)
                    .setExtras(Bundle().apply {
                        putString(BOOK_ID, id)
                        putInt(BOOK_PART_INDEX, index)
                        putInt(BOOK_PART_COUNT, parts.size)
                        putLongArray(CHAPTER_STARTS, chapters.filter { it.part == index }.map { it.start }.toLongArray())
                    }).build()
            ).build().withDetails(detailsSource, metadata.copy(art = selectedCoverPath))
    }
}

internal fun BookCatalog.withOverrides(matches: FingerprintMatches): BookCatalog {
    var changed = false
    val merged = books.map { book ->
        val override = matches.find(book.detailsSource.file) ?: return@map book
        val tags = book.fileMetadata.merged(override.values)
        changed = true
        book.copy(title = tags.title ?: book.title, author = tags.artist, metadata = tags, overrideId = override.source.id)
    }.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER, Audiobook::title))
    return if (changed) copy(books = merged) else this
}

private const val BOOK_ID = "app.plait.listen.book"
private const val BOOK_PART_INDEX = "app.plait.listen.bookPartIndex"
private const val BOOK_PART_COUNT = "app.plait.listen.bookPartCount"
private const val CHAPTER_STARTS = "app.plait.listen.chapters"

internal val MediaItem.bookId: String? get() = mediaMetadata.extras?.getString(BOOK_ID)
internal val MediaItem.bookPartIndex: Int? get() = mediaMetadata.extras?.getInt(BOOK_PART_INDEX, -1)?.takeIf { it >= 0 }
internal val MediaItem.bookPartCount get() = mediaMetadata.extras?.getInt(BOOK_PART_COUNT) ?: 0
internal val MediaItem.isLastBookPart get() = bookPartIndex == bookPartCount - 1
internal val MediaItem.chapterStarts: LongArray get() = mediaMetadata.extras?.getLongArray(CHAPTER_STARTS) ?: LongArray(0)

internal data class BookCatalog(
    val books: List<Audiobook>,
    val folderNames: Map<String, String?>,
    /** Copies of listed books left out by [mergeDuplicates], and which listed book each one folded into. */
    val merged: List<Audiobook> = emptyList(),
    val mergedInto: Map<String, String> = emptyMap(),
) {
    private val mediaIds = (books + merged).flatMap { it.parts }.mapNotNull { it.mediaId }.toHashSet()
    private val paths = (books + merged).flatMap { it.parts }.mapNotNull { it.path }.toHashSet()
    private val byId by lazy { (merged + books).associateBy { it.id } }

    /** Any book by id, including a merged copy (an older queue, history or open page may still name it). */
    fun book(id: String?): Audiobook? = id?.let(byId::get)

    fun contains(track: Track): Boolean = contains(track.id, track.path)
    fun contains(uri: String, path: String?): Boolean = uri in mediaIds || path in paths
}

internal object BookFolders {
    private fun prefs(context: Context) = context.getSharedPreferences("library", Context.MODE_PRIVATE)

    fun read(context: Context): Set<String> = prefs(context).getStringSet("bookFolders", null).orEmpty().toSet()

    fun add(context: Context, tree: Uri): Set<String> {
        context.contentResolver.takePersistableUriPermission(tree, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return (read(context) + tree.toString()).also { write(context, it) }
    }

    fun remove(context: Context, tree: String): Set<String> {
        val updated = (read(context) - tree).also { write(context, it) }
        setBookWritePermission(context, tree, false)
        val usedByPodcasts = PodcastFolderStore.read(context).folders.any { it.tree && it.value == tree }
        if (!usedByPodcasts) try {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(tree), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
            // A provider can revoke a grant before the folder is removed from Settings.
        }
        return updated
    }

    private fun write(context: Context, trees: Set<String>) {
        prefs(context).edit().putStringSet("bookFolders", trees).apply()
    }
}

internal suspend fun readBooks(context: Context, mediaAccess: Boolean, folders: Set<String>): BookCatalog =
    withContext(Dispatchers.IO) { BookScanner(context).read(mediaAccess, folders) }

private data class BookFile(
    val id: String,
    val uri: Uri,
    val name: String,
    val mime: String?,
    val mediaId: String? = null,
    val path: String? = null,
    val title: String? = null,
    val artist: String? = null,
    val duration: Long = 0,
    val size: Long? = null,
    val folderArt: Uri? = null,
) {
    val fileTitle get() = name.substringBeforeLast('.')
    val mp4 get() = name.substringAfterLast('.', "").lowercase() in MP4_EXTENSIONS ||
        mime in setOf("audio/mp4", "audio/x-m4a", "audio/m4b", "audio/x-m4b")
    val audio get() = isAudioFile(name, mime)
    val keys get() = listOfNotNull(id, mediaId, path)
}

private val MP4_EXTENSIONS = setOf("m4a", "m4b", "mp4")

/**
 * The author folder of Audiobookshelf's layout (Audiobooks/<Author>/[<Series>/]<Title>/file), for files with no artist tag.
 * Only under a folder named Audiobooks or Books, and only when the book has its own folder under the author.
 */
internal fun folderAuthor(path: String?): String? {
    val parts = path?.split('/')?.filter(String::isNotBlank) ?: return null
    val root = parts.indexOfLast { it.equals("Audiobooks", true) || it.equals("Books", true) }
    if (root < 0 || parts.size - root < 4) return null
    return parts[root + 1].trim().takeIf(String::isNotEmpty)
}
private val AUDIO_EXTENSIONS = setOf("m4a", "m4b", "aac", "aiff", "alac", "amr", "flac", "mka", "mp3", "oga", "ogg", "opus", "wav", "wma")

private fun isAudioFile(name: String, mime: String?) =
    mime?.startsWith("audio/") == true || name.substringAfterLast('.', "").lowercase() in AUDIO_EXTENSIONS

private data class BookTags(val metadata: TrackMetadata, val duration: Long, val embedded: Boolean = false) {
    val title get() = metadata.title
    val author get() = metadata.artist
}

private class BookScanner(private val context: Context) {
    private val resolver = context.contentResolver
    private val collection = Media.getContentUri("external")
    private val pathsByVolume by lazy {
        context.getSystemService(StorageManager::class.java).storageVolumes.mapNotNull { volume ->
            val key = if (volume.isPrimary) "primary" else volume.uuid?.lowercase()
            val path = volume.directory
            if (key == null || path == null) null else key to path
        }.toMap()
    }
    private val seen = mutableSetOf<String>()

    suspend fun read(mediaAccess: Boolean, folders: Set<String>): BookCatalog {
        val folderNames = linkedMapOf<String, String?>()
        val groups = linkedMapOf<String, Pair<String, List<BookFile>>>()
        val singles = mutableListOf<BookFile>()
        for (value in folders.sorted()) {
            coroutineContext.ensureActive()
            val tree = Uri.parse(value)
            try {
                val rootId = DocumentsContract.getTreeDocumentId(tree)
                val root = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
                val name = resolver.query(root, arrayOf(Document.COLUMN_DISPLAY_NAME), null, null, null)
                    ?.use { if (it.moveToFirst()) it.getString(0) else null }
                val children = children(tree, rootId)
                val rootCover = children.folderCover()
                folderNames[value] = name ?: rootId.substringAfterLast('/').substringAfterLast(':')
                for (child in children) {
                    coroutineContext.ensureActive()
                    if (child.mime == Document.MIME_TYPE_DIR) {
                        val files = try {
                            val contents = children(tree, DocumentsContract.getDocumentId(child.uri))
                            val cover = contents.folderCover()
                            contents.filter(BookFile::audio).map { it.copy(folderArt = cover) }
                        } catch (_: SecurityException) {
                            emptyList()
                        } catch (_: IllegalStateException) {
                            emptyList()
                        }
                        if (files.isNotEmpty()) groups.putIfAbsent(child.id, child.name to files)
                    } else if (child.name.substringAfterLast('.', "").lowercase() in setOf("m4a", "m4b")) {
                        singles += child.copy(folderArt = rootCover)
                    }
                }
            } catch (_: SecurityException) {
                folderNames[value] = null
            } catch (_: IllegalArgumentException) {
                folderNames[value] = null
            } catch (_: IllegalStateException) {
                folderNames[value] = null
            }
        }

        val books = buildList {
            for ((id, folder) in groups) {
                val (title, candidates) = folder
                val files = candidates.filter(::claim)
                if (files.isEmpty()) continue
                val tags = files.map { tags(it) }
                val parts = files.zip(tags) { file, tag -> file.part(tag.duration) }
                val chapters = files.mapIndexed { i, file ->
                    Chapter(i, 0, file.fileTitle.replace(Regex("^\\s*\\d+[\\s._-]*"), "").ifBlank { file.fileTitle })
                }
                val first = files.first()
                val narrator = if (first.mp4) mp4Info(first.uri).narrator else null
                val author = tags.firstNotNullOfOrNull { it.author } ?: files.firstNotNullOfOrNull { it.artist } ?: folderAuthor(first.path)
                add(Audiobook(id, title, author, narrator, parts, chapters,
                    fileMetadata = tags.first().metadata.copy(title = title, artist = author),
                    embeddedArt = files.zip(tags).firstOrNull { it.second.embedded }?.first?.uri,
                    folderArt = first.folderArt))
            }
            // Resolve SAF and indexed copies before reading tags so each file is opened only once.
            val indexed = if (mediaAccess) mediaBooks() else emptyList()
            val byKey = buildMap {
                indexed.forEach { file -> file.keys.forEach { put(it, file) } }
            }
            for (candidate in singles + indexed) {
                coroutineContext.ensureActive()
                if (!claim(candidate)) continue
                val indexedCopy = candidate.keys.firstNotNullOfOrNull { byKey[it] }
                val file = candidate.copy(
                    title = indexedCopy?.title ?: candidate.title,
                    artist = indexedCopy?.artist ?: candidate.artist,
                    duration = indexedCopy?.duration ?: candidate.duration,
                    size = indexedCopy?.size ?: candidate.size,
                    mediaId = indexedCopy?.mediaId ?: candidate.mediaId,
                )
                val tag = tags(file)
                val mp4 = if (file.mp4) mp4Info(file.uri) else Mp4BookInfo()
                val chapters = mp4.chapters.filter { tag.duration <= 0 || it.start < tag.duration }
                    .distinctBy { it.start }.mapIndexed { i, mark ->
                        Chapter(0, mark.start, mark.title.ifBlank { "Chapter ${i + 1}" })
                    }
                val author = tag.author ?: file.artist ?: folderAuthor(file.path)
                add(Audiobook(file.id, tag.title ?: file.fileTitle, author, mp4.narrator,
                    listOf(file.part(tag.duration)), chapters, fileMetadata = tag.metadata,
                    embeddedArt = file.uri.takeIf { tag.embedded }, folderArt = file.folderArt))
            }
        }
        return BookCatalog(books.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.title }), folderNames)
    }

    private fun List<BookFile>.folderCover(): Uri? =
        firstOrNull { it.name.equals("cover.jpg", true) }?.uri ?: firstOrNull { it.name.equals("folder.jpg", true) }?.uri

    private fun claim(file: BookFile): Boolean {
        val unique = file.keys.none(seen::contains)
        seen.addAll(file.keys)
        return unique
    }

    private fun BookFile.part(duration: Long) = BookPart(id, uri, duration, mediaId, path, size)

    private fun children(tree: Uri, documentId: String): List<BookFile> {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, documentId)
        val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        return resolver.query(children, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    val id = cursor.getString(0) ?: continue
                    val name = cursor.getString(1) ?: continue
                    val mime = cursor.getString(2)
                    val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                    val key = DocumentsContract.buildDocumentUri(tree.authority!!, id).toString()
                    val mediaId = if (mime == Document.MIME_TYPE_DIR || !isAudioFile(name, mime)) null else resolveMediaId(uri)
                    val path = when {
                        tree.authority == "com.android.externalstorage.documents" ->
                            pathsByVolume[id.substringBefore(':').lowercase()]?.let { File(it, id.substringAfter(':')).absolutePath }
                        tree.authority == "com.android.providers.downloads.documents" && id.startsWith("raw:/") ->
                            id.removePrefix("raw:")
                        else -> null
                    }
                    val identity = if (mime == Document.MIME_TYPE_DIR) key else path?.let(::bookFileId) ?: mediaId ?: key
                    add(BookFile(identity, uri, name, mime, mediaId, path, size = cursor.getLong(3).takeIf { it > 0 }))
                }
            }.sortedWith(compareBy<BookFile, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
        } ?: throw IllegalStateException("Book folder unavailable")
    }

    private fun resolveMediaId(uri: Uri): String? = try {
        MediaStore.getMediaUri(context, uri)?.let { media ->
            // Audio IDs are looked up through the same aggregate URI the music library uses.
            val id = ContentUris.parseId(media)
            ContentUris.withAppendedId(collection, id).toString()
        }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: UnsupportedOperationException) {
        null
    } catch (_: IllegalStateException) {
        null
    }

    private val allFiles by lazy { android.os.Environment.isExternalStorageManager() }

    /** With All files access, the cover.jpg / folder.jpg / cover.png next to an indexed book (MediaStore does not list images by folder). */
    private fun coverBeside(path: String): Uri? {
        val files = java.io.File(path).parentFile?.listFiles()?.filter { it.isFile } ?: return null
        return listOf("cover.jpg", "folder.jpg", "cover.png", "folder.png").firstNotNullOfOrNull { name ->
            files.firstOrNull { it.name.equals(name, true) }
        }?.let(Uri::fromFile)
    }

    private fun mediaBooks(): List<BookFile> {
        val columns = arrayOf(Media._ID, Media.DISPLAY_NAME, Media.MIME_TYPE, Media.DATA, Media.TITLE, Media.ARTIST, Media.DURATION, Media.SIZE)
        return try {
            resolver.query(collection, columns, "${Media.IS_AUDIOBOOK} != 0", null, null)?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        val uri = ContentUris.withAppendedId(collection, cursor.getLong(0))
                        val path = cursor.getString(3)
                        val id = path?.let(::bookFileId) ?: uri.toString()
                        add(BookFile(id, uri, cursor.getString(1) ?: "Untitled audiobook", cursor.getString(2),
                            uri.toString(), path, cursor.getString(4).knownTag(), cursor.getString(5).knownTag(),
                            cursor.getLong(6).coerceAtLeast(0), cursor.getLong(7).takeIf { it > 0 },
                            folderArt = if (allFiles) path?.let(::coverBeside) else null))
                    }
                }
            }.orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
    }

    private val savedPaths by lazy { savedAudioPaths(context) }

    private suspend fun tags(file: BookFile): BookTags {
        coroutineContext.ensureActive()
        val metadata = MediaMetadataRetriever()
        return try {
            metadata.setDataSource(context, file.uri)
            fun tag(key: Int) = metadata.extractMetadata(key).knownTag()
            val track = tag(MediaMetadataRetriever.METADATA_KEY_CD_TRACK_NUMBER)
            val disc = tag(MediaMetadataRetriever.METADATA_KEY_DISC_NUMBER)
            val indexed = TrackMetadata(
                title = tag(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: file.title,
                artist = tag(MediaMetadataRetriever.METADATA_KEY_AUTHOR) ?: tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                    ?: tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST) ?: file.artist,
                album = tag(MediaMetadataRetriever.METADATA_KEY_ALBUM),
                albumArtist = tag(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST),
                genre = tag(MediaMetadataRetriever.METADATA_KEY_GENRE),
                year = tag(MediaMetadataRetriever.METADATA_KEY_YEAR)?.take(4)?.toIntOrNull()?.takeIf { it > 0 },
                track = track?.bookTagNumber(), tracks = track?.bookTagTotal(),
                disc = disc?.bookTagNumber(), discs = disc?.bookTagTotal(),
            )
            val written = if (file.path in savedPaths) runCatching {
                AudioTagFormat.forPath(file.path)?.readTags(resolver, file.uri)
            }.getOrNull() else null
            BookTags(indexed.merged(written),
                tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.coerceAtLeast(0) ?: file.duration,
                embedded = runCatching { metadata.embeddedPicture != null }.getOrDefault(false))

        } catch (_: RuntimeException) {
            BookTags(TrackMetadata(title = file.title, artist = file.artist), file.duration)
        } finally {
            metadata.release()
        }
    }

    private fun mp4Info(uri: Uri): Mp4BookInfo = try {
        resolver.openAssetFileDescriptor(uri, "r")?.use { asset ->
            // Duplicate the descriptor so the stream and the asset each close only their own handle.
            val handle = android.os.ParcelFileDescriptor.dup(asset.fileDescriptor)
            android.os.ParcelFileDescriptor.AutoCloseInputStream(handle).use { stream ->
                val channel = stream.channel
                val length = asset.length.takeIf { it >= 0 } ?: (channel.size() - asset.startOffset)
                readMp4BookInfo(channel, asset.startOffset, length)
            }
        } ?: Mp4BookInfo()
    } catch (_: IOException) {
        Mp4BookInfo()
    } catch (_: SecurityException) {
        Mp4BookInfo()
    }

    private fun bookFileId(path: String): String = "book-file:" + Uri.encode(path)

    private fun String?.knownTag() = this?.takeIf { it.isNotBlank() && it != "<unknown>" }
}


private fun String.bookTagNumber() = substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
private fun String.bookTagTotal() = substringAfter('/', "").trim().toIntOrNull()?.takeIf { it > 0 }
