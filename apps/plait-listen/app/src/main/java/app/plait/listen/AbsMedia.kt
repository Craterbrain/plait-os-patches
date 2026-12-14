package app.plait.listen

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.InputStream
import java.io.IOException
import java.net.HttpURLConnection

@UnstableApi
internal class AbsMediaFactory(private val repository: ServerRepository, private val other: DataSource.Factory) : DataSource.Factory {
    override fun createDataSource(): DataSource = object : DataSource {
        private var active: DataSource? = null
        private val qualities = MusicStreamQuality(repository::musicQuality)
        private val mediaFiles = MediaPeriodFile(repository::downloadedTrack)
        private val listeners = mutableListOf<TransferListener>()
        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            active?.addTransferListener(transferListener)
        }
        override fun open(dataSpec: DataSpec): Long {
            val source = if (dataSpec.uri.scheme in setOf("abs", "musicserver")) AbsMediaSource(repository, qualities, mediaFiles) else other.createDataSource()
            active = source
            listeners.forEach(source::addTransferListener)
            return try { source.open(dataSpec) } catch (e: Exception) {
                runCatching { close() }
                throw e
            }
        }
        override fun read(buffer: ByteArray, offset: Int, length: Int) = requireNotNull(active).read(buffer, offset, length)
        override fun getUri(): Uri? = active?.uri
        override fun getResponseHeaders(): Map<String, List<String>> = active?.responseHeaders.orEmpty()
        override fun close() { try { active?.close() } finally { active = null } }
    }
}

@UnstableApi
private class AbsMediaSource(
    private val repository: ServerRepository,
    private val qualities: MusicStreamQuality,
    private val mediaFiles: MediaPeriodFile,
) : BaseDataSource(true) {
    private var input: InputStream? = null
    private var http: HttpURLConnection? = null
    private var address: Uri? = null
    private var remaining = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        transferInitializing(dataSpec)
        val music = MusicKey.from(dataSpec.uri.toString())
        val (key, name) = music?.let { it.storage to "0" } ?: AbsKey.source(dataSpec.uri.toString())
            ?: throw IOException("Invalid server track.")
        val index = name.toIntOrNull() ?: throw IOException("Invalid server track index.")
        val cached = mediaFiles.forTrack(key, index)
        val length: Long
        val skip: Long
        if (cached != null) {
            val file = cached.inputStream()
            input = file
            file.channel.position(dataSpec.position)
            skip = 0
            length = (cached.length() - dataSpec.position).coerceAtLeast(0)
        } else {
            val range = if (dataSpec.position == 0L && dataSpec.length == C.LENGTH_UNSET.toLong()) null else {
                val end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) "" else (dataSpec.position + dataSpec.length - 1).toString()
                "bytes=${dataSpec.position}-$end"
            }
            val connection = if (music == null) repository.openTrack(key, index, range)
                else repository.musicStream(music, range, qualities.forItem(music))
            http = connection
            input = try { connection.inputStream }
            catch (_: IOException) {
                connection.disconnect()
                http = null
                throw IOException("Couldn’t open the server audio.")
            }
            skip = if (connection.responseCode == 200) dataSpec.position else 0
            length = connection.contentLengthLong.let { if (it < 0) it else (it - skip).coerceAtLeast(0) }
        }
        var unread = skip
        val source = requireNotNull(input)
        while (unread > 0) {
            val skipped = try {
                source.skip(unread).takeIf { it > 0 } ?: if (source.read() >= 0) 1 else -1
            } catch (_: IOException) {
                throw IOException("Couldn’t seek in the server audio.")
            }
            if (skipped < 0) throw IOException("Server track ended before the requested position.")
            unread -= skipped
        }
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) length else
            if (length < 0) dataSpec.length else minOf(dataSpec.length, length)
        address = dataSpec.uri
        opened = true
        transferStarted(dataSpec)
        return remaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        val count = try {
            requireNotNull(input).read(buffer, offset, if (remaining < 0) length else minOf(remaining, length.toLong()).toInt())
        } catch (_: IOException) {
            throw IOException("Couldn’t read the server audio.")
        }
        if (count < 0) return C.RESULT_END_OF_INPUT
        if (remaining >= 0) remaining -= count
        bytesTransferred(count)
        return count
    }

    override fun getUri(): Uri? = address
    override fun getResponseHeaders(): Map<String, List<String>> = http?.headerFields?.filterKeys { it != null }.orEmpty()
    override fun close() {
        try { input?.close() } finally {
            input = null
            http?.disconnect()
            http = null
            address = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }
}
