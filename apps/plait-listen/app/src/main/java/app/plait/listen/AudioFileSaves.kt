package app.plait.listen

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

internal enum class AudioTagFormat(val mime: String) {
    Mp3("audio/mpeg"),
    Mp4("audio/mp4"),
    Flac("audio/flac"),
    VorbisOrOpus("audio/ogg");

    fun stage(source: File, candidate: File, tags: TrackMetadata, cover: ByteArray?): TrackMetadata {
        when (this) {
            Mp3 -> prepareMp3Copy(source, candidate, Mp3Details(tags, cover))
            Mp4 -> prepareMp4Copy(source, candidate, Mp4FileDetails(tags, cover))
            Flac -> prepareFlacCopy(source, candidate, tags, cover)
            VorbisOrOpus -> prepareOggCopy(source, candidate, tags, cover)
        }
        val written = if (this == Mp4) readMp4FileDetails(candidate).tags
            else candidate.inputStream().buffered().use(::readStreamTags)
        // Retire only overrides represented in the verified output.
        return tags.selected(DetailField.entries.filterTo(mutableSetOf()) {
            if (it == DetailField.Artwork) cover != null else tags.value(it) != null && written.sameDetail(tags, it)
        })
    }

    private fun readStreamTags(input: InputStream): TrackMetadata = when (this) {
        Mp3 -> readMp3Details(input).tags
        Flac -> readFlacTags(input)
        VorbisOrOpus -> readOggTags(input)
        Mp4 -> error("MP4 tags require a seekable source.")
    }

    fun readTags(resolver: ContentResolver, uri: Uri): TrackMetadata? = if (this == Mp4) {
        resolver.openFileDescriptor(uri, "r")?.let { descriptor ->
            ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { readMp4FileDetails(it.channel).tags }
        }
    } else resolver.openInputStream(uri)?.buffered()?.use(::readStreamTags)

    companion object {
        fun scanMime(path: String): String? = if (path.endsWith(".opus", ignoreCase = true)) "audio/opus" else forPath(path)?.mime

        fun forPath(path: String?): AudioTagFormat? = when (path?.substringAfterLast('.', "")?.lowercase(java.util.Locale.ROOT)) {
            "mp3" -> Mp3
            "m4a", "m4b", "mp4" -> Mp4
            "flac" -> Flac
            "ogg", "oga", "opus" -> VorbisOrOpus
            else -> null
        }
    }
}

internal data class AudioSaveTarget(val fingerprint: MediaFingerprint, val tags: TrackMetadata) {
    val format get() = AudioTagFormat.forPath(fingerprint.path)?.takeIf {
        Uri.parse(fingerprint.id).authority == MediaStore.AUTHORITY
    }
    val canSave get() = format != null
}

internal enum class AudioSaveAction { Save, Undo, Recover }

internal data class AudioSaveRequest(val action: AudioSaveAction, val targets: List<AudioSaveTarget> = emptyList()) {
    fun encode() = JSONObject().put("action", action.name).put("targets", JSONArray().apply {
        targets.forEach { target ->
            put(JSONObject().put("id", target.fingerprint.id).put("path", target.fingerprint.path)
                .put("size", target.fingerprint.size ?: 0L).put("duration", target.fingerprint.duration)
                .put("tags", DetailsJson.encode(target.tags)))
        }
    }).toString()

    companion object {
        fun decode(raw: String): AudioSaveRequest {
            val json = JSONObject(raw)
            val items = json.getJSONArray("targets")
            return AudioSaveRequest(AudioSaveAction.valueOf(json.getString("action")), List(items.length()) { index ->
                val item = items.getJSONObject(index)
                AudioSaveTarget(MediaFingerprint(item.getString("id"), item.optString("path").takeIf(String::isNotBlank),
                    item.optLong("size").takeIf { it > 0 }, item.optLong("duration")), DetailsJson.decode(item.getString("tags")))
            })
        }
    }
}

internal data class AudioSaveStatus(val undoIds: Set<String> = emptySet(), val needsRecovery: Boolean = false)
private data class MediaFile(val uri: Uri, val path: String, val size: Long)
private data class WriteRecord(
    val uri: String,
    val id: String,
    val path: String,
    val duration: Long,
    val originalSize: Long,
    val originalHash: String,
    val newHash: String,
    val tags: TrackMetadata,
)
private data class WriteBatch(val directory: String, val at: Long, val entries: List<WriteRecord>, val undoing: Boolean = false, val started: Int = 0)
private data class WriteJournal(val recovery: WriteBatch? = null, val undo: WriteBatch? = null, val finalize: WriteBatch? = null)

/** All access to the private backups and destructive writes is serialized across activities and the expiry job. */
internal class AudioFileSaves private constructor(private val context: Context) {
    private val resolver = context.contentResolver
    // Keep the milestone 7 journal paths so pending recovery and undo survive upgrades.
    private val root = File(context.filesDir, "mp3-saves")
    private val journal = AtomicFile(File(root, "journal.json"))
    private val mutex = Mutex()
    private val mutableStatus = MutableStateFlow(AudioSaveStatus())
    val status = mutableStatus.asStateFlow()

    suspend fun inspect() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = cleanExpired(load())
            publish(state)
            if (state.finalize != null) finish(state)
            removeUnreferenced(load())
        }
    }

    suspend fun requestUris(request: AudioSaveRequest): List<Uri> = withContext(Dispatchers.IO) {
        mutex.withLock {
            val state = cleanExpired(load())
            publish(state)
            when (request.action) {
                AudioSaveAction.Save -> {
                    require(state.recovery == null) { "Restore the interrupted save first." }
                    request.targets.distinctBy { it.fingerprint.id }.map { target ->
                        require(target.canSave) { "This audio format can’t be tagged." }
                        val item = locate(Uri.parse(target.fingerprint.id), target.fingerprint.path)
                        requireBookConsent(context, item.path)
                        item.uri
                    }
                }
                AudioSaveAction.Undo -> state.undo?.entries.orEmpty().map {
                    val item = locate(Uri.parse(it.uri), it.path)
                    requireBookConsent(context, item.path)
                    item.uri
                }
                AudioSaveAction.Recover -> state.recovery?.let { it.entries.take(it.started) }.orEmpty().mapNotNull {
                    val item = locate(Uri.parse(it.uri), it.path)
                    if (mediaHash(item.uri) == it.originalHash) null else {
                        requireBookConsent(context, item.path)
                        item.uri
                    }
                }
            }.distinct()
        }
    }

    fun hasWriteAccess(uris: List<Uri>) = uris.all {
        context.checkUriPermission(it, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
    }

    suspend fun perform(request: AudioSaveRequest): Int = withContext(Dispatchers.IO + NonCancellable) {
        mutex.withLock {
            var state = cleanExpired(load())
            if (state.finalize != null) {
                finish(state)
                state = load()
            }
            if (request.action == AudioSaveAction.Recover) {
                val batch = state.recovery ?: return@withLock 0
                restore(batch)
                save(state.copy(recovery = null))
                deletePrivateTree(batchFile(batch))
                return@withLock batch.entries.size
            }
            require(state.recovery == null) { "Restore the interrupted save first." }
            val previous = state.undo
            val batch = when (request.action) {
                AudioSaveAction.Save -> stage(request.targets.distinctBy { it.fingerprint.id })
                AudioSaveAction.Undo -> stageUndo(previous ?: throw IOException("The undo copy has expired."))
                AudioSaveAction.Recover -> error("Handled above")
            }
            if (batch.entries.isEmpty()) return@withLock 0
            syncDirectory(batchFile(batch))
            save(state.copy(recovery = batch))
            try {
                batch.entries.forEachIndexed { index, record ->
                    val item = locate(Uri.parse(record.uri), record.path)
                    requireBookConsent(context, item.path)
                    if (mediaHash(item.uri) != record.originalHash) throw IOException("The original file changed. Try again.")
                    save(state.copy(recovery = batch.copy(started = index + 1)))
                    copyBack(candidate(batch, index), item.uri, record.originalHash, record.newHash)
                    if (mediaHash(item.uri) != record.newHash) throw IOException("The saved copy did not verify.")
                }
            } catch (e: Exception) {
                try {
                    load().recovery?.let { restore(it) }
                    save(state)
                    deletePrivateTree(batchFile(batch))
                } catch (restore: Exception) {
                    e.addSuppressed(restore)
                    throw IOException("The save was interrupted. A recovery copy is available.", e)
                }
                throw e
            }
            val completed = batch.copy(at = System.currentTimeMillis())
            val committed = state.copy(recovery = null, undo = completed.takeUnless { it.undoing }, finalize = completed)
            save(committed)
            try {
                finish(committed)
            } catch (e: Exception) {
                android.util.Log.w("AudioFileSaves", "MediaStore refresh will retry", e)
            } finally {
                removeUnreferenced(load())
            }
            batch.entries.size
        }
    }

    private fun stage(targets: List<AudioSaveTarget>): WriteBatch {
        require(targets.isNotEmpty())
        val batch = newBatch()
        return try {
            val entries = targets.mapIndexed { index, target ->
                val format = requireNotNull(target.format)
                val item = locate(Uri.parse(target.fingerprint.id), target.fingerprint.path)
                requireBookConsent(context, item.path)
                if (target.fingerprint.size != null && target.fingerprint.size != item.size) {
                    throw IOException("A file changed since the library scan. Refresh and try again.")
                }
                val original = backup(batch, index)
                val edited = candidate(batch, index)
                copyFromMedia(item.uri, original)
                if (item.size > 0 && original.length() != item.size) {
                    throw IOException("A file changed while it was being copied.")
                }
                val image = target.tags.art?.let { saveCover(it) }
                val written = format.stage(original, edited, target.tags, image)
                WriteRecord(item.uri.toString(), target.fingerprint.id, item.path, target.fingerprint.duration,
                    original.length(), fileHash(original), fileHash(edited), written)
            }
            batch.copy(entries = entries)
        } catch (e: Exception) {
            deletePrivateTree(batchFile(batch))
            throw e
        }
    }

    private fun stageUndo(previous: WriteBatch): WriteBatch {
        val batch = newBatch().copy(undoing = true)
        return try {
            val entries = previous.entries.mapIndexed { index, old ->
                val item = locate(Uri.parse(old.uri), old.path)
                requireBookConsent(context, item.path)
                val edited = backup(batch, index)
                copyFromMedia(item.uri, edited)
                if (fileHash(edited) != old.newHash) throw IOException("A file changed since the save. Undo was stopped.")
                val original = backup(previous, index)
                if (fileHash(original) != old.originalHash) throw IOException("The undo copy did not verify.")
                val restored = candidate(batch, index)
                original.inputStream().use { copyPrivate(it, restored) }
                if (fileHash(restored) != old.originalHash) throw IOException("The staged undo copy did not verify.")
                old.copy(uri = item.uri.toString(), originalSize = edited.length(), originalHash = old.newHash,
                    newHash = old.originalHash, tags = TrackMetadata())
            }
            batch.copy(entries = entries)
        } catch (e: Exception) {
            deletePrivateTree(batchFile(batch))
            throw e
        }
    }

    private fun restore(batch: WriteBatch) {
        batch.entries.take(batch.started).forEachIndexed { index, record ->
            val item = locate(Uri.parse(record.uri), record.path)
            val currentHash = mediaHash(item.uri)
            if (currentHash == record.originalHash) return@forEachIndexed
            requireBookConsent(context, item.path)
            val original = backup(batch, index)
            val edited = candidate(batch, index)
            if (fileHash(original) != record.originalHash) throw IOException("The recovery copy did not verify.")
            if (!isPrefix(item.uri, edited) && !isPrefix(item.uri, original)) {
                throw IOException("A file was changed outside Listen. Its recovery copy was kept.")
            }
            copyBack(original, item.uri, currentHash, record.originalHash)
            if (mediaHash(item.uri) != record.originalHash) throw IOException("The restored file did not verify.")
            MediaScannerConnection.scanFile(context, arrayOf(item.path), arrayOf(AudioTagFormat.scanMime(item.path)), null)
        }
    }

    private suspend fun finish(state: WriteJournal) {
        val batch = state.finalize ?: return
        val store = DetailsStore(ListenDatabase.get(context))
        val prefs = context.getSharedPreferences("mp3FileDetails", Context.MODE_PRIVATE)
        val paths = prefs.getStringSet("paths", emptySet()).orEmpty() + batch.entries.map { it.path }
        prefs.edit().putStringSet("paths", paths).apply()
        for ((index, record) in batch.entries.withIndex()) {
            val result = withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine<Uri?> { continuation ->
                    MediaScannerConnection.scanFile(context, arrayOf(record.path), arrayOf(AudioTagFormat.scanMime(record.path))) { _, scanned ->
                        continuation.resume(scanned)
                    }
                }
            }
            val found = result?.let { runCatching { locate(it, record.path) }.getOrNull() }
            val afterId = found?.uri?.lastPathSegment?.toLongOrNull()?.let {
                ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, it).toString()
            } ?: record.id
            val size = candidate(batch, index).length().takeIf { it > 0 } ?: found?.size
            store.fileWritten(
                MediaFingerprint(record.id, record.path, record.originalSize, record.duration),
                MediaFingerprint(afterId, record.path, size, record.duration),
                record.tags,
            )
        }
        save(state.copy(finalize = null))
        if (!batch.undoing) {
            batch.entries.indices.forEach { candidate(batch, it).delete() }
            scheduleExpiry(batch.at)
        }
        ArtworkCache.clear()
    }

    private fun locate(uri: Uri, expectedPath: String?): MediaFile {
        if (uri.authority != MediaStore.AUTHORITY || expectedPath == null) throw IOException("The file is outside MediaStore.")
        val columns = arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA, MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.VOLUME_NAME)
        fun find(where: Uri, selection: String?, arguments: Array<String>?): MediaFile? =
            resolver.query(where, columns, selection, arguments, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val path = cursor.getString(1)?.takeIf { it == expectedPath && AudioTagFormat.forPath(it) != null } ?: return@use null
                val volume = cursor.getString(3) ?: return@use null
                val row = MediaFile(ContentUris.withAppendedId(MediaStore.Audio.Media.getContentUri(volume), cursor.getLong(0)),
                    path, cursor.getLong(2))
                row.takeUnless { cursor.moveToNext() }
            }
        return find(uri, null, null) ?: find(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            "${MediaStore.Audio.Media.DATA} = ?", arrayOf(expectedPath))
            ?: throw IOException("The audio file is no longer in MediaStore at the original location.")
    }

    private fun copyFromMedia(uri: Uri, file: File) {
        resolver.openInputStream(uri)?.use { copyPrivate(it, file) } ?: throw IOException("Couldn’t open the audio file.")
    }

    private fun copyPrivate(source: InputStream, file: File) {
        file.outputStream().use { target ->
            source.copyTo(target, 64 * 1024)
            target.fd.sync()
        }
    }

    private fun copyBack(file: File, uri: Uri, expectedTarget: String, expectedSource: String) {
        val descriptor = resolver.openFileDescriptor(uri, "rw") ?: throw IOException("Couldn’t open the audio file for writing.")
        ParcelFileDescriptor.AutoCloseOutputStream(descriptor).use { out ->
            file.inputStream().use { source ->
                if (digest(source) != expectedSource) throw IOException("The staged audio changed.")
                source.channel.position(0)
                // Recheck the exact descriptor that will be truncated, after the journal is durable.
                out.channel.position(0)
                val hash = ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(out.fd)).use(::digest)
                if (hash != expectedTarget) throw IOException("The original file changed. Try again.")
                out.channel.position(0)
                out.channel.truncate(0)
                source.copyTo(out, 64 * 1024)
                out.fd.sync()
            }
        }
    }

    private fun isPrefix(uri: Uri, file: File): Boolean =
        resolver.openInputStream(uri)?.buffered()?.use { partial ->
            file.inputStream().buffered().use compare@{ expected ->
                val buffer = ByteArray(64 * 1024)
                val comparison = ByteArray(buffer.size)
                while (true) {
                    val count = partial.read(buffer)
                    if (count < 0) return@compare true
                    var offset = 0
                    while (offset < count) {
                        val n = expected.read(comparison, offset, count - offset)
                        if (n < 0) return@compare false
                        offset += n
                    }
                    if ((0 until count).any { buffer[it] != comparison[it] }) return@compare false
                }
                @Suppress("UNREACHABLE_CODE")
                false
            }
        } ?: false

    private fun mediaHash(uri: Uri) =
        resolver.openInputStream(uri)?.use(::digest) ?: throw IOException("Couldn’t verify the audio file.")

    private fun newBatch(): WriteBatch = WriteBatch(UUID.randomUUID().toString(), System.currentTimeMillis(), emptyList())
        .also { if (!batchFile(it).mkdirs()) throw IOException("Couldn’t create a private backup.") }

    private fun backup(batch: WriteBatch, i: Int) = privateChild(batchFile(batch), "$i-original.mp3")
    private fun candidate(batch: WriteBatch, i: Int) = privateChild(batchFile(batch), "$i-verified.mp3")
    private fun batchFile(batch: WriteBatch) = privateChild(root, UUID.fromString(batch.directory).toString())

    private fun privateChild(parent: File, name: String): File {
        val child = File(parent, name)
        if (java.nio.file.Files.isSymbolicLink(parent.toPath()) || java.nio.file.Files.isSymbolicLink(child.toPath()) ||
            child.canonicalFile.parentFile != parent.canonicalFile
        ) throw IOException("Invalid private audio backup path.")
        return child
    }

    private fun checkJournalPath() {
        listOf("journal.json", "journal.json.new", "journal.json.bak").forEach { privateChild(root, it) }
    }

    private fun cleanExpired(state: WriteJournal): WriteJournal {
        val undo = state.undo ?: return state
        if (System.currentTimeMillis() - undo.at < 7 * DAY_MILLIS || state.finalize != null) return state
        return state.copy(undo = null).also { save(it); removeUnreferenced(it) }
    }

    private fun removeUnreferenced(state: WriteJournal) {
        val keep = listOfNotNull(state.recovery?.directory, state.undo?.directory, state.finalize?.directory).toSet()
        checkJournalPath()
        root.listFiles()?.filter { it.isDirectory && it.name !in keep }?.forEach(::deletePrivateTree)
    }

    private fun scheduleExpiry(at: Long) {
        val manager = context.getSystemService(JobScheduler::class.java)
        manager.schedule(JobInfo.Builder(72, ComponentName(context, Mp3UndoExpiryJob::class.java))
            .setMinimumLatency((at + 7 * DAY_MILLIS - System.currentTimeMillis()).coerceAtLeast(0))
            .setPersisted(true).build())
    }

    private fun publish(state: WriteJournal) {
        mutableStatus.value = AudioSaveStatus(state.undo?.entries.orEmpty().flatMap { listOf(it.id, it.path) }.toSet(), state.recovery != null)
    }

    private fun load(): WriteJournal {
        checkJournalPath()
        val json = try {
            val bytes = journal.openRead().use { it.readPodcastBytes(2 * 1024 * 1024) }
            if (!boundedJson(bytes)) throw IOException("Invalid recovery record.")
            JSONObject(bytes.toString(Charsets.UTF_8))
        } catch (e: FileNotFoundException) {
            if (journal.baseFile.exists()) throw e
            return WriteJournal()
        }
        return WriteJournal(json.optJSONObject("recovery")?.batch(), json.optJSONObject("undo")?.batch(), json.optJSONObject("finalize")?.batch())
    }

    private fun save(state: WriteJournal) {
        checkJournalPath()
        val json = JSONObject().put("recovery", state.recovery?.json()).put("undo", state.undo?.json())
            .put("finalize", state.finalize?.json())
        root.mkdirs()
        val encoded = json.toString()
        val bytes = encoded.toByteArray(Charsets.UTF_8)
        if (bytes.size > 2 * 1024 * 1024) throw IOException("The recovery record is too large.")
        val stream = journal.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            journal.finishWrite(stream)
        } catch (e: Exception) {
            journal.failWrite(stream)
            throw e
        }
        syncDirectory(root)
        // AtomicFile logs some rename failures rather than throwing them.
        if (!journal.openRead().use { it.readPodcastBytes(2 * 1024 * 1024) }.contentEquals(bytes)) {
            throw IOException("Couldn’t verify the recovery record.")
        }
        publish(state)
    }

    companion object {
        @Volatile private var singleton: AudioFileSaves? = null
        fun get(context: Context) = singleton ?: synchronized(this) {
            singleton ?: AudioFileSaves(context.applicationContext).also { singleton = it }
        }
    }
}

private fun JSONObject.batch(): WriteBatch {
    val entries = getJSONArray("entries")
    return WriteBatch(getString("directory"), getLong("at"), List(entries.length()) { i ->
        val row = entries.getJSONObject(i)
        WriteRecord(row.getString("uri"), row.getString("id"), row.getString("path"), row.getLong("duration"),
            row.getLong("size"), row.getString("before"), row.getString("after"), DetailsJson.decode(row.getString("tags")))
    }, optBoolean("undoing"), optInt("started"))
}

private fun WriteBatch.json(): JSONObject = JSONObject().put("directory", directory).put("at", at).put("undoing", undoing).put("started", started)
    .put("entries", JSONArray().apply {
        entries.forEach { row ->
            put(JSONObject().put("uri", row.uri).put("id", row.id).put("path", row.path).put("duration", row.duration)
                .put("size", row.originalSize).put("before", row.originalHash).put("after", row.newHash)
                .put("tags", DetailsJson.encode(row.tags)))
        }
    })

private fun deletePrivateTree(file: File) {
    if (!java.nio.file.Files.exists(file.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS)) return
    java.nio.file.Files.walk(file.toPath()).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach { java.nio.file.Files.deleteIfExists(it) }
    }
}

private fun syncDirectory(directory: File) {
    try {
        val fd = android.system.Os.open(directory.path, android.system.OsConstants.O_RDONLY, 0)
        try {
            android.system.Os.fsync(fd)
        } finally {
            android.system.Os.close(fd)
        }
    } catch (e: android.system.ErrnoException) {
        throw IOException("Couldn’t sync the private recovery folder.", e)
    }
}

private fun fileHash(file: File) = file.inputStream().use(::digest)
private fun digest(input: InputStream): String {
    val sha = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val size = input.read(buffer)
        if (size < 0) break
        sha.update(buffer, 0, size)
    }
    return sha.digest().joinToString("") { "%02x".format(it) }
}

private fun saveCover(path: String): ByteArray {
    val bitmap = BitmapFactory.decodeFile(path) ?: throw IOException("The cached cover couldn’t be read.")
    val side = minOf(bitmap.width, bitmap.height)
    val square = Bitmap.createBitmap(bitmap, (bitmap.width - side) / 2, (bitmap.height - side) / 2, side, side)
    val scaled = Bitmap.createScaledBitmap(square, 600, 600, true)
    return try {
        ByteArrayOutputStream().use { bytes ->
            if (!scaled.compress(Bitmap.CompressFormat.JPEG, 85, bytes)) throw IOException("Couldn’t encode the cover.")
            bytes.toByteArray()
        }
    } finally {
        if (scaled !== square) scaled.recycle()
        if (square !== bitmap) square.recycle()
        bitmap.recycle()
    }
}

class Mp3UndoExpiryJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var task: kotlinx.coroutines.Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        task = scope.launch {
            val retry = try {
                AudioFileSaves.get(this@Mp3UndoExpiryJob).inspect()
                false
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                android.util.Log.w("AudioFileSaves", "Could not expire undo backup", e)
                true
            }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        task?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
