package app.plait.music

import android.content.ContentResolver
import android.content.Context
import android.net.Uri
import android.os.storage.StorageManager
import android.provider.OpenableColumns
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A playlist of the app's own: songs by content address, in order (a song may appear more than once). */
internal data class Playlist(val id: Long, val name: String, val trackIds: List<String>) {
    val key get() = "playlist:$id"

    /** The songs still in the library, in playlist order. */
    fun tracks(library: Library?): List<Track> = trackIds.mapNotNull { library?.track(it) }
}

internal fun List<Playlist>.restorePlaylist(playlist: Playlist, index: Int): List<Playlist> =
    if (any { it.id == playlist.id }) this
    else toMutableList().apply { add(index.coerceIn(0, size), playlist) }

/** Playlists live in one JSON file in the app's private storage (MediaStore's playlists are deprecated). */
internal object PlaylistStore {
    private fun file(context: Context) = File(context.filesDir, "playlists.json")

    private fun read(context: Context): List<Playlist> = try {
        val array = JSONArray(file(context).readText())
        List(array.length()) { i ->
            val o = array.getJSONObject(i)
            val ids = o.getJSONArray("tracks")
            Playlist(o.getLong("id"), o.getString("name"), List(ids.length()) { ids.getString(it) })
        }
    } catch (e: FileNotFoundException) {
        if (file(context).exists()) throw e
        emptyList()
    } catch (e: JSONException) {
        throw IOException("Couldn’t read playlists", e)
    }

    private val writing = Mutex()
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val stored = MutableStateFlow<List<Playlist>?>(null)
    private var revision = 0L
    val playlists = stored.asStateFlow()

    suspend fun load(context: Context) = writing.withLock {
        if (stored.value == null) stored.value = withContext(Dispatchers.IO) { read(context) }
    }

    /** Enqueue the write before returning, so it survives recreation and subsequent edits see it. */
    fun save(context: Context, playlists: List<Playlist>): Deferred<Unit> {
        val version = ++revision
        stored.value = playlists
        return storeScope.async(start = CoroutineStart.UNDISPATCHED) {
            writing.withLock { if (revision == version) write(context, playlists) }
        }
    }

    private suspend fun write(context: Context, playlists: List<Playlist>) = withContext(Dispatchers.IO) {
        val array = JSONArray()
        playlists.forEach { p ->
            array.put(JSONObject().put("id", p.id).put("name", p.name).put("tracks", JSONArray(p.trackIds)))
        }
        // Written beside and renamed over, so a crash mid-write never leaves half a file
        val target = file(context)
        val temp = File(target.parentFile, target.name + ".tmp")
        try {
            temp.writeText(array.toString())
            if (!temp.renameTo(target)) throw IOException("Couldn’t replace the playlist file")
        } finally {
            temp.delete()
        }
    }

    fun newId(existing: List<Playlist>) = maxOf(System.currentTimeMillis(), (existing.maxOfOrNull { it.id } ?: 0) + 1)
}

/** One entry of a playlist file: where it points and, from #EXTINF or PLS Title, what it is called. */
internal data class Entry(val location: String, val title: String?)

private val plsEntry = Regex("^(File|Title)(\\d+)=(.*)$", RegexOption.IGNORE_CASE)
private val uriScheme = Regex("^[a-z][a-z0-9+.-]*://", RegexOption.IGNORE_CASE)

internal data class ImportResult(val name: String, val tracks: List<Track>, val total: Int)

/**
 * Reads an M3U / M3U8 or PLS playlist and finds its songs in the library: by full path, then by the longest matching
 * end of the path (a playlist made on a computer has other folders above), then by file name, then by "Artist - Title".
 */
internal suspend fun importPlaylist(context: Context, uri: Uri, library: Library): ImportResult =
    withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val source = if (uri.scheme == ContentResolver.SCHEME_FILE) {
            val path = uri.path ?: throw IOException("Missing playlist path")
            val file = File(path).canonicalFile
            val volumes = context.getSystemService(StorageManager::class.java).storageVolumes
            if (!file.isFile || volumes.none { volume -> volume.directory?.canonicalFile?.let { isSharedPlaylistPath(file, it) } == true }) {
                throw IOException("Playlist file is outside shared storage")
            }
            file.toUri()
        } else if (uri.scheme == ContentResolver.SCHEME_CONTENT) uri
        else throw IOException("Unsupported playlist URI")

        val text = resolver.openInputStream(source)?.use { readPlaylistText(it) { coroutineContext.ensureActive() } }
            ?: throw IOException("Couldn’t open the playlist")
        val fileName = if (source.scheme == ContentResolver.SCHEME_CONTENT) {
            try {
                resolver.query(source, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    if (it.moveToFirst()) it.getString(0) else null
                }
            } catch (_: UnsupportedOperationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        } else null
        val displayName = fileName ?: source.lastPathSegment?.substringAfterLast('/')
        val importContext = coroutineContext
        val (name, entries) = parsePlaylist(text, displayName) { importContext.ensureActive() }
        val matcher = PathMatcher(library.tracks)
        ImportResult(name, entries.mapNotNull {
            importContext.ensureActive()
            matcher.match(it)
        }, entries.size)
    }

internal fun parsePlaylist(
    text: String,
    displayName: String?,
    checkCancelled: () -> Unit,
): Pair<String, List<Entry>> {
    var name = displayName?.substringBeforeLast('.')?.takeIf { it.isNotBlank() } ?: "Imported playlist"

    val lines = text.lineSequence().mapIndexed { index, line ->
        checkCancelled()
        if (index >= 300_001) throw IOException("Playlist has too many lines")
        line.trim()
    }
    val entries = mutableListOf<Entry>()
    if (lines.firstOrNull { it.isNotEmpty() }?.equals("[playlist]", ignoreCase = true) == true) {
        // PLS: File1=..., Title1=...
        val files = sortedMapOf<Int, String>()
        val titles = mutableMapOf<Int, String>()
        for (line in lines) {
            val m = plsEntry.find(line) ?: continue
            val n = m.groupValues[2].toIntOrNull() ?: continue
            if (m.groupValues[1].equals("File", true)) files[n] = m.groupValues[3] else titles[n] = m.groupValues[3]
        }
        files.forEach { (n, location) -> entries += Entry(location, titles[n]) }
    } else {
        var title: String? = null
        for (line in lines) {
            when {
                line.isEmpty() -> Unit
                line.startsWith("#EXTINF", ignoreCase = true) -> title = line.substringAfter(',', "").trim().ifEmpty { null }
                line.startsWith("#PLAYLIST:", ignoreCase = true) -> line.substringAfter(':').trim().ifEmpty { null }?.let { name = it }
                line.startsWith("#") -> Unit
                else -> {
                    entries += Entry(line, title)
                    title = null
                }
            }
        }
    }
    return name to entries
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
        if (uriScheme.containsMatchIn(location) &&
            !location.startsWith("file://", ignoreCase = true)
        ) return entry.title?.let { byLabel[label(it)] } // a stream address: only a title can match
        val parts = parts(location)
        matchPath(parts)?.let { return it }
        if ('%' in location && !location.startsWith("file://", ignoreCase = true)) {
            matchPath(playlistPathParts(Uri.decode(location.trim())))?.let { return it }
        }
        return entry.title?.let { byLabel[label(it)] }
            ?: parts.lastOrNull()?.substringBeforeLast('.')?.let { byLabel[label(it)] }
            ?: byFileName[parts.lastOrNull()]?.firstOrNull()
    }

    private fun matchPath(parts: List<String>): Track? {
        if (parts.isEmpty()) return null
        byPath[parts.joinToString("/")]?.let { return it }
        for (k in minOf(4, parts.size) downTo 2) bySuffix[parts.takeLast(k).joinToString("/")]?.let { return it }
        return byFileName[parts.last()]?.singleOrNull()
    }

    private fun parts(path: String): List<String> {
        val trimmed = path.trim()
        val decoded = if (trimmed.startsWith("file://", ignoreCase = true)) Uri.decode(trimmed.substring(7)) else trimmed
        return playlistPathParts(decoded)
    }

    private fun label(s: String) = s.lowercase().replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()
}

internal fun isSharedPlaylistPath(file: File, root: File): Boolean {
    val path = file.toPath()
    val rootPath = root.toPath()
    if (path == rootPath || !path.startsWith(rootPath)) return false
    val relative = rootPath.relativize(path)
    return !(relative.nameCount >= 2 && relative.getName(0).toString().equals("Android", ignoreCase = true) &&
        relative.getName(1).toString().lowercase() in setOf("data", "obb", "sandbox"))
}

internal fun playlistPathParts(path: String): List<String> {
    val normalized = path.replace('\\', '/').replace(Regex("^[A-Za-z]:"), "")
    return normalized.lowercase().split('/').filter { it.isNotEmpty() && it != "." && it != ".." }
}

internal fun readPlaylistText(input: InputStream, checkCancelled: () -> Unit): String {
    val limit = 8 * 1024 * 1024
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        checkCancelled()
        val count = input.read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
        if (count == -1) break
        if (output.size() + count > limit) throw IOException("Playlist is too large")
        output.write(buffer, 0, count)
    }
    return output.toString(Charsets.UTF_8.name()).removePrefix("\uFEFF")
}

/** An M3U8 with titles and the songs' full paths, for other players and computers. */
internal suspend fun exportPlaylist(resolver: ContentResolver, uri: Uri, playlist: Playlist, tracks: List<Track>) =
    withContext(Dispatchers.IO) {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) throw IOException("Unsupported export URI")
        val text = buildString {
            append("#EXTM3U\n#PLAYLIST:").append(m3uLine(playlist.name)).append('\n')
            for (t in tracks) appendM3uTrack(t.path, t.duration, t.artist, t.title)
        }
        resolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) }
            ?: throw IOException("Couldn’t write the playlist")
    }

internal fun StringBuilder.appendM3uTrack(path: String?, duration: Long, artist: String?, title: String) {
    if (path == null || '\r' in path || '\n' in path) return
    append("#EXTINF:").append(duration / 1000).append(',')
    if (artist != null) append(m3uLine(artist)).append(" - ")
    append(m3uLine(title)).append('\n').append(path).append('\n')
}

internal fun m3uLine(text: String) = text.replace('\r', ' ').replace('\n', ' ')
