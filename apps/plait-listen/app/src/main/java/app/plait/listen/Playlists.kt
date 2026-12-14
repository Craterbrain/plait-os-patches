package app.plait.listen

import android.app.DownloadManager
import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException

/** An ordered app playlist. Music keeps its original content addresses and spoken items use typed references. */
internal data class Playlist(
    val id: Long,
    val name: String,
    val trackIds: List<String>,
    val smart: SmartPlaylist? = null,
    val builtin: String? = null,
    val originalJson: String? = null,
    val remote: MusicKey? = null,
    val sourceName: String? = null,
) {
    val filterText = FilterText(mapOf(TextField.Title to name, TextField.Source to (sourceName ?: "This device")))
    val key get() = "playlist:$id"
    val hasSpokenItems get() = trackIds.any(::isSpokenPlaylistId)

    /** The songs still in the library, in playlist order. */
    fun tracks(library: Library?): List<Track> = trackIds.mapNotNull { library?.track(it) }
}

/** Playlists live in one JSON file in the app's private storage (MediaStore's playlists are deprecated). */
internal object PlaylistStore {
    private fun file(context: Context) = File(context.filesDir, "playlists.json")

    suspend fun load(context: Context): List<Playlist> = writing.withLock {
        val source = file(context)
        val existing = try {
            if (source.exists()) PlaylistJson.decode(source.inputStream().use { it.readPodcastBytes() }.toString(Charsets.UTF_8)) else emptyList()
        } catch (_: IOException) {
            return@withLock emptyList()
        } catch (_: JSONException) {
            return@withLock emptyList()
        }
        val preferences = context.getSharedPreferences("library", Context.MODE_PRIVATE)
        if (preferences.getBoolean("smartPlaylistsInitialized", false)) return@withLock existing
        val seeded = existing + BuiltInPlaylist.entries.mapIndexedNotNull { index, preset ->
            if (existing.any { it.builtin == preset.name }) null else preset.create(-1L - index)
        }
        try {
            write(context, seeded)
            preferences.edit().putBoolean("smartPlaylistsInitialized", true).apply()
        } catch (_: IOException) {
            // The defaults are still usable and the next launch can retry persisting them.
        }
        seeded
    }

    private val writing = kotlinx.coroutines.sync.Mutex()
    @Volatile private var newest: List<Playlist>? = null

    /**
     * Saves [playlists]. Saves one after another can overlap: they take turns, and each turn writes the newest list
     * asked for, so an older list never lands after a newer one and the temporary file has one writer.
     */
    suspend fun save(context: Context, playlists: List<Playlist>) {
        newest = playlists
        withContext(Dispatchers.IO + NonCancellable) {
            writing.withLock {
                val list = newest ?: return@withLock
                newest = null
                write(context, list)
                context.getSharedPreferences("library", Context.MODE_PRIVATE).edit()
                    .putBoolean("smartPlaylistsInitialized", true).apply()
            }
        }
    }

    private fun write(context: Context, playlists: List<Playlist>) {
        // Written beside and renamed over, so a crash mid-write never leaves half a file
        val target = file(context)
        val temp = File(target.parentFile, target.name + ".tmp")
        val previous = target.takeIf { it.isFile }?.inputStream()?.use { it.readPodcastBytes() }?.toString(Charsets.UTF_8)
        val document = PlaylistJson.encodePreservingSource(playlists, previous)
        if (document == previous) return
        val bytes = document.toByteArray(Charsets.UTF_8)
        if (bytes.size > 16 * 1024 * 1024) throw IOException("The playlist file is too large.")
        try {
            temp.writeBytes(bytes)
            if (!temp.renameTo(target)) throw IOException("Couldn’t replace the playlist file")
        } finally {
            temp.delete()
        }
    }

    fun newId(existing: List<Playlist>) = maxOf(System.currentTimeMillis(), (existing.maxOfOrNull { it.id } ?: 0) + 1)
}

/** One entry of a playlist file: where it points and, from #EXTINF or PLS Title, what it is called. */
internal data class Entry(val location: String, val title: String?)

internal data class ImportResult(val name: String, val tracks: List<Track>, val total: Int)

/**
 * Reads an M3U / M3U8 or PLS playlist and finds its songs in the library: by full path, then by the longest matching
 * end of the path (a playlist made on a computer has other folders above), then by file name, then by "Artist - Title".
 */
internal suspend fun importPlaylist(resolver: ContentResolver, uri: Uri, library: Library): ImportResult =
    withContext(Dispatchers.IO) {
        if (uri.scheme != "content") throw IOException("Choose a playlist through Files")
        val bytes = resolver.openInputStream(uri)?.use { it.readPodcastBytes(MAX_PLAYLIST_BYTES) }
            ?: throw IOException("Couldn’t open the playlist")
        val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: uri.lastPathSegment?.substringAfterLast('/')?.take(256)
        val (name, entries) = parsePlaylist(bytes, fileName)
        val matcher = PathMatcher(library.tracks)
        ImportResult(name, entries.mapNotNull { matcher.match(it) }, entries.size)
    }

private const val MAX_PLAYLIST_BYTES = 2 * 1024 * 1024

internal fun parsePlaylist(bytes: ByteArray, fileName: String?): Pair<String, List<Entry>> {
    if (bytes.size > MAX_PLAYLIST_BYTES || bytes.any { it == 0.toByte() }) throw IOException("Invalid playlist data")
    val text = Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")
    var name = fileName?.take(256)?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Imported playlist"

    val lines = text.lineSequence().map { it.trim() }.filter(String::isNotEmpty).take(20_001).toList()
    if (lines.size > 20_000 || lines.any { it.length > 8192 }) throw IOException("Playlist has too many or oversized entries")
    val entries = mutableListOf<Entry>()
    if (lines.firstOrNull { it.isNotEmpty() }?.equals("[playlist]", ignoreCase = true) == true) {
        // PLS: File1=..., Title1=...
        val files = sortedMapOf<Int, String>()
        val field = Regex("^(File|Title)(\\d+)=(.*)$", RegexOption.IGNORE_CASE)
        val titles = mutableMapOf<Int, String>()
        for (line in lines) {
            val m = field.find(line) ?: continue
            val n = m.groupValues[2].toIntOrNull() ?: continue
            if (m.groupValues[1].equals("File", true)) files[n] = m.groupValues[3] else titles[n] = m.groupValues[3]
        }
        files.forEach { (n, location) -> if (playlistLocation(location)) entries += Entry(location, titles[n]) }
    } else {
        var title: String? = null
        for (line in lines) {
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", ignoreCase = true) -> title = line.substringAfter(',', "").trim().ifEmpty { null }
                line.startsWith("#PLAYLIST:", ignoreCase = true) -> line.substringAfter(':').trim().ifEmpty { null }?.let { name = it }
                line.startsWith("#") -> Unit
                else -> {
                    if (!playlistLocation(line)) throw IOException("File is not an M3U or PLS playlist")
                    entries += Entry(line, title)
                    title = null
                }
            }
        }
    }
    return name.take(256) to entries
}

private fun playlistLocation(path: String): Boolean {
    if (path.isBlank() || path.any(Char::isISOControl)) return false
    val normalized = path.replace('\\', '/')
    if (normalized.startsWith("http://", true) || normalized.startsWith("https://", true)) return true
    val fileName = normalized.substringAfterLast('/')
    return fileName.substringAfterLast('.', "").length in 2..8 && !fileName.contains('<') && !fileName.contains('>')
}

private class PathMatcher(tracks: List<Track>) {
    private val byPath = HashMap<String, Track>()
    private val bySuffix = HashMap<String, Track>()   // the last 2–4 path parts
    private val byFileName = HashMap<String, MutableList<Track>>()
    private val byLabel = HashMap<String, Track>()    // "artist - title" and the bare title

    init {
        for (t in tracks) {
            val parts = t.path?.let(::parts).orEmpty()
            if (parts.isNotEmpty()) {
                byPath.putIfAbsent(parts.joinToString("/"), t)
                for (k in 2..minOf(4, parts.size)) bySuffix.putIfAbsent(parts.takeLast(k).joinToString("/"), t)
                byFileName.getOrPut(parts.last()) { mutableListOf() } += t
            }
            t.artist?.let { byLabel.putIfAbsent(label("$it - ${t.title}"), t) }
            byLabel.putIfAbsent(label(t.title), t)
        }
    }

    fun match(entry: Entry): Track? {
        val location = entry.location
        if (Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE).containsMatchIn(location) &&
            !location.startsWith("file://", ignoreCase = true)
        ) return entry.title?.let { byLabel[label(it)] } // a stream address: only a title can match
        val parts = parts(location)
        if (parts.isNotEmpty()) {
            byPath[parts.joinToString("/")]?.let { return it }
            for (k in minOf(4, parts.size) downTo 2) bySuffix[parts.takeLast(k).joinToString("/")]?.let { return it }
            byFileName[parts.last()]?.let { if (it.size == 1) return it[0] }
        }
        return entry.title?.let { byLabel[label(it)] }
            ?: parts.lastOrNull()?.substringBeforeLast('.')?.let { byLabel[label(it)] }
            ?: byFileName[parts.lastOrNull()]?.firstOrNull()
    }

    private fun parts(path: String): List<String> {
        var p = path.trim().removePrefix("file://").replace('\\', '/')
        p = runCatching { Uri.decode(p) }.getOrDefault(p)
        p = p.replace(Regex("^[A-Za-z]:"), "") // C:\Music\... from a Windows player
        return p.lowercase().split('/').takeUnless { ".." in it }.orEmpty().filter { it.isNotEmpty() && it != "." }
    }

    private fun label(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}

/** An M3U8 with titles and the songs' full paths, for other players and computers. */
internal suspend fun exportPlaylist(resolver: ContentResolver, uri: Uri, playlist: Playlist, tracks: List<Track>) =
    withContext(Dispatchers.IO) {
        val text = buildString {
            append("#EXTM3U\n#PLAYLIST:").append(playlist.name.m3uLine()).append('\n')
            for (t in tracks) {
                val path = t.path ?: continue
                append("#EXTINF:").append(t.duration / 1000).append(',')
                t.artist?.let { append(it.m3uLine()).append(" - ") }
                append(t.title.m3uLine()).append('\n').append(path.m3uLine()).append('\n')
            }
        }
        resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
            ?: throw IOException("Couldn’t write the playlist")
    }


internal data class PlaylistExportResult(val files: Int, val skippedItems: Int, val streamingEpisodes: Int)
private data class ExportFile(val title: String, val path: String, val duration: Long?)

internal suspend fun exportSmartPlaylist(
    context: Context, uri: Uri, playlist: Playlist, items: List<SmartEntry>,
): PlaylistExportResult = withContext(Dispatchers.IO) {
    val manager = context.getSystemService(DownloadManager::class.java)
    var skipped = 0
    var streams = 0
    val files = items.flatMap { entry ->
        val local = when (entry) {
            is SmartEntry.Song -> listOfNotNull(entry.track.path?.let { path ->
                ExportFile(listOfNotNull(entry.track.artist, entry.title).joinToString(" - "), path, entry.track.duration)
            })
            is SmartEntry.Book -> entry.book.parts.mapNotNull { part ->
                val path = part.path ?: part.uri.path?.takeIf { part.uri.scheme == "file" }
                    ?: return@mapNotNull null
                ExportFile(entry.title, path, part.duration)
            }
            is SmartEntry.Episode -> {
                if (entry.episode.localUri == null) streams++
                listOfNotNull((entry.episode.sourcePath ?: downloadPath(manager, entry.episode))?.let { path ->
                    ExportFile(entry.title, path, entry.episode.duration)
                })
            }
        }
        if (local.isEmpty()) skipped++
        local
    }
    writePlaylistFiles(context, uri, playlist.name, files)
    PlaylistExportResult(files.size, skipped, streams)
}

internal suspend fun exportMixedPlaylist(
    context: Context, uri: Uri, playlist: Playlist, music: Library?, books: BookCatalog?, podcasts: PodcastCatalog?,
): PlaylistExportResult = withContext(Dispatchers.IO) {
    val manager = context.getSystemService(DownloadManager::class.java)
    val booksById = books?.books.orEmpty().associateBy(Audiobook::id)
    var streams = 0
    val files = playlist.trackIds.mapNotNull { id ->
        val ref = spokenPlaylistRef(id)
        when (ref?.owner?.kind) {
            MediaKind.Book -> {
                val book = booksById[ref.owner.id] ?: return@mapNotNull null
                val part = book.parts.firstOrNull { it.id == ref.mediaId } ?: return@mapNotNull null
                val path = part.path ?: part.uri.path?.takeIf { part.uri.scheme == "file" } ?: return@mapNotNull null
                ExportFile(book.title, path, part.duration)
            }
            MediaKind.Podcast -> {
                val episode = ref.owner.id.toLongOrNull()?.let { podcasts?.episode(it) } ?: return@mapNotNull null
                if (episode.localUri == null) streams++
                val path = episode.sourcePath ?: downloadPath(manager, episode) ?: return@mapNotNull null
                ExportFile(episode.title, path, episode.duration)
            }
            else -> {
                val track = music?.track(id) ?: return@mapNotNull null
                val path = track.path ?: return@mapNotNull null
                ExportFile(listOfNotNull(track.artist, track.title).joinToString(" - "), path, track.duration)
            }
        }
    }
    writePlaylistFiles(context, uri, playlist.name, files)
    PlaylistExportResult(files.size, playlist.trackIds.size - files.size, streams)
}

private fun writePlaylistFiles(context: Context, uri: Uri, name: String, files: List<ExportFile>) {
    context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { writer ->
        writer.appendLine("#EXTM3U")
        writer.appendLine("#PLAYLIST:${name.m3uLine()}")
        for (file in files) {
            val display = file.title.m3uLine()
            writer.appendLine("#EXTINF:${file.duration?.div(1_000) ?: -1},$display")
            writer.appendLine(file.path.m3uLine())
        }
    } ?: throw IOException("Couldn’t write the playlist")
}

private fun String.m3uLine() = replace('\r', ' ').replace('\n', ' ')

private fun downloadPath(manager: DownloadManager, episode: PodcastEpisode): String? {
    if (episode.localUri == null) return null
    val id = episode.downloadId ?: return Uri.parse(episode.localUri).takeIf { it.scheme == "file" }?.path
    return manager.query(DownloadManager.Query().setFilterById(id))?.use { row ->
        val local = row.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
        if (local < 0 || !row.moveToFirst()) return@use null
        row.getString(local)?.let(Uri::parse)?.takeIf { it.scheme == "file" }?.path
    }
}


internal fun safePlaylistName(name: String): String =
    name.map { if (it in "\\/:*?\"<>|" || it.isISOControl()) '_' else it }.joinToString("")
