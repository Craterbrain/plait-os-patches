package app.plait.listen

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import android.provider.MediaStore.Audio.Media
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

internal object PodcastFolderStore {
    private fun prefs(context: Context) = context.getSharedPreferences("podcastFolders", Context.MODE_PRIVATE)

    fun read(context: Context): PodcastFolders = prefs(context).let { prefs ->
        val files = JSONObject(prefs.getString("files", "{}") ?: "{}")
        PodcastFolders(prefs.getStringSet("folders", emptySet()).orEmpty().mapTo(linkedSetOf()) {
            PodcastFolder(it.substringAfter(':'), it.startsWith("tree:"))
        }, files.keys().asSequence().associateWith { files.getString(it) }, prefs.getStringSet("dismissed", emptySet()).orEmpty().toSet())
    }

    fun write(context: Context, settings: PodcastFolders): PodcastFolders {
        prefs(context).edit().putStringSet("folders", settings.folders.mapTo(linkedSetOf(), PodcastFolder::key))
            .putString("files", JSONObject(settings.files).toString()).putStringSet("dismissed", settings.dismissed).apply()
        return settings
    }

    fun addTree(context: Context, settings: PodcastFolders, uri: Uri): PodcastFolders {
        context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return write(context, settings.copy(folders = settings.folders + PodcastFolder(uri.toString(), tree = true)))
    }

    fun remove(context: Context, settings: PodcastFolders, folder: PodcastFolder): PodcastFolders {
        if (folder.tree && folder.value !in BookFolders.read(context)) runCatching {
            context.contentResolver.releasePersistableUriPermission(Uri.parse(folder.value), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return write(context, settings.copy(folders = settings.folders - folder))
    }
}

internal data class PodcastTreePaths(val roots: Map<String, String>) {
    fun covers(tree: String, path: String?) = path != null && roots[tree]?.let {
        path.startsWith(it.trimEnd('/') + "/", ignoreCase = true)
    } == true
}

internal fun podcastTreePaths(context: Context, trees: Collection<String>): PodcastTreePaths {
    if (trees.isEmpty()) return PodcastTreePaths(emptyMap())
    val volumes = context.getSystemService(StorageManager::class.java).storageVolumes
    return PodcastTreePaths(trees.mapNotNull { value ->
        val tree = Uri.parse(value)
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return@mapNotNull null
        val root = when {
            tree.authority == "com.android.externalstorage.documents" -> volumes.firstOrNull {
                if (it.isPrimary) id.substringBefore(':').equals("primary", true)
                else it.uuid.equals(id.substringBefore(':'), true)
            }?.directory?.let { java.io.File(it, id.substringAfter(':', "")).absolutePath }
            tree.authority == "com.android.providers.downloads.documents" && id.startsWith("raw:/") -> id.removePrefix("raw:")
            else -> null
        }
        root?.let { value to it }
    }.toMap())
}

internal fun PodcastFolders.excludesMusic(track: Track, paths: PodcastTreePaths): Boolean =
    selects(track.id, track.path, track.folder) { paths.covers(it, track.path) }

/** Read MediaStore metadata and SAF documents. Source files are opened only for reading. */
internal suspend fun readPodcastAudio(context: Context, access: Boolean, settings: PodcastFolders): List<LocalAudio> =
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val scope = coroutineContext
        val collection = Media.getContentUri("external")
        val columns = arrayOf(Media._ID, Media.DATA, Media.RELATIVE_PATH, Media.DISPLAY_NAME, Media.TITLE, Media.ARTIST,
            Media.DURATION, Media.DATE_ADDED, Media.IS_AUDIOBOOK)
        fun query(columns: Array<String>) = resolver.query(collection, columns, null, null, null)
        val indexed = if (!access) emptyList() else {
            try {
                val cursor = try { query(columns + Media.ALBUM_ARTIST) } catch (_: IllegalArgumentException) { query(columns) }
                cursor?.use {
                    buildList {
                        while (it.moveToNext()) {
                            scope.ensureActive()
                            add(LocalAudio(ContentUris.withAppendedId(collection, it.getLong(0)).toString(), it.getString(1),
                                it.getString(2)?.trimEnd('/'), it.getString(3) ?: "Untitled episode",
                                TrackMetadata(title = it.getString(4), artist = it.getString(5),
                                    albumArtist = if (it.columnCount > columns.size) it.getString(columns.size) else null),
                                it.getLong(6).takeIf { duration -> duration > 0 }, it.getLong(7).takeIf { time -> time > 0 }?.times(1000),
                                audiobook = it.getInt(8) != 0))
                        }
                    }
                }.orEmpty()
            } catch (_: SecurityException) {
                emptyList()
            }
        }
        val byPath = indexed.mapNotNull { it.path?.let { path -> path to it } }.toMap()
        val byUri = indexed.associateBy { it.uri }
        val documents = mutableListOf<LocalAudio>()
        val roots = podcastTreePaths(context, settings.folders.filter { it.tree }.map { it.value }).roots
        for (folder in settings.folders.filter { it.tree }) {
            val tree = Uri.parse(folder.value)
            val visited = hashSetOf<String>()
            val children = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
            try {
                val queue = ArrayDeque<String>()
                queue.add(DocumentsContract.getTreeDocumentId(tree))
                while (queue.isNotEmpty()) {
                    scope.ensureActive()
                    val parent = queue.removeFirst()
                    if (!visited.add(parent)) continue
                    resolver.query(DocumentsContract.buildChildDocumentsUriUsingTree(tree, parent), children, null, null, null)?.use { cursor ->
                        while (cursor.moveToNext()) {
                            scope.ensureActive()
                            val id = cursor.getString(0) ?: continue
                            val filename = cursor.getString(1) ?: continue
                            val mime = cursor.getString(2).orEmpty()
                            if (mime == Document.MIME_TYPE_DIR) {
                                queue.add(id)
                                continue
                            }
                            val audioExtension = filename.substringAfterLast('.').lowercase() in
                                setOf("mp3", "m4a", "m4b", "mp4", "aac", "flac", "opus", "ogg", "oga", "wav")
                            val genericMime = mime.isEmpty() || mime == "application/octet-stream"
                            if (!mime.startsWith("audio/") && mime != "application/ogg" && !(genericMime && audioExtension)) continue
                            val uri = DocumentsContract.buildDocumentUriUsingTree(tree, id)
                            val filePath = when {
                                tree.authority == "com.android.externalstorage.documents" -> {
                                    val root = roots[folder.value]
                                    val rootId = DocumentsContract.getTreeDocumentId(tree)
                                    val suffix = id.removePrefix(rootId).trimStart('/', ':')
                                    root?.let { "$it/$suffix" }
                                }
                                id.startsWith("raw:/") -> id.removePrefix("raw:")
                                else -> null
                            }
                            val mediaId = runCatching { MediaStore.getMediaUri(context, uri)?.let(ContentUris::parseId) }.getOrNull()
                            val index = filePath?.let(byPath::get) ?: mediaId?.let { byUri[ContentUris.withAppendedId(collection, it).toString()] }
                            if (index != null) {
                                documents += index.copy(tree = folder.value)
                                continue
                            }
                            val metadata = MediaMetadataRetriever()
                            try {
                                metadata.setDataSource(context, uri)
                                documents += LocalAudio(uri.toString(), filePath, null, filename,
                                    TrackMetadata(title = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE),
                                        artist = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST),
                                        albumArtist = metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUMARTIST)),
                                    metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull(),
                                    added = null, tree = folder.value)
                            } catch (_: RuntimeException) {
                                documents += LocalAudio(uri.toString(), filePath, null, filename, TrackMetadata(), null,
                                    added = null, tree = folder.value)
                            } finally {
                                runCatching { metadata.release() }
                            }
                        }
                    }
                }
            } catch (_: SecurityException) {
                // A revoked grant simply stops contributing episodes until the folder is selected again.
            } catch (_: IllegalArgumentException) {
                // A provider may reject a stale document ID.
            }
        }
        (documents + indexed).distinctBy(LocalAudio::key)
    }
