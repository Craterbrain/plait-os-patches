package app.plait.listen

import android.content.Context
import android.net.Uri
import android.content.res.AssetFileDescriptor
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Read container headers from the same local URI playback opens, including extensionless downloads. */
internal suspend fun localEpisodeChapters(context: Context, address: String?, duration: Long?): List<Chapter> =
    withContext(Dispatchers.IO) {
        val uri = address?.let(Uri::parse) ?: return@withContext emptyList()
        if (uri.scheme != "file" && uri.scheme != "content") return@withContext emptyList()
        val resolver = context.contentResolver
        try {
            val source = resolver.openInputStream(uri)?.buffered() ?: return@withContext emptyList()
            source.use {
                it.mark(8)
                val magic = ByteArray(8)
                var size = 0
                while (size < magic.size) {
                    val count = it.read(magic, size, magic.size - size)
                    if (count <= 0) break
                    size += count
                }
                it.reset()
                if (size >= 3 && String(magic, 0, 3, Charsets.US_ASCII) == "ID3") return@withContext readId3Chapters(it, duration)
                if (size >= 4) when (String(magic, 0, 4, Charsets.US_ASCII)) {
                    "OggS" -> return@withContext readOggChapters(it, duration)
                    "fLaC" -> return@withContext readFlacChapters(it, duration)
                }
                if (size < 8 || String(magic, 4, 4, Charsets.US_ASCII) !in setOf("ftyp", "moov", "mdat", "free", "skip", "wide")) {
                    return@withContext emptyList()
                }
            }
            val asset = resolver.openAssetFileDescriptor(uri, "r") ?: return@withContext emptyList()
            val offset = asset.startOffset
            val length = asset.length
            AssetFileDescriptor.AutoCloseInputStream(asset).use {
                val limit = if (length >= 0) length else it.channel.size() - offset
                normalizeEpisodeChapters(readMp4BookInfo(it.channel, offset, limit).chapters.map { mark ->
                    Chapter(0, mark.start, mark.title)
                }, duration)
            }
        } catch (_: IOException) {
            emptyList()
        } catch (_: RuntimeException) {
            emptyList()
        }
    }

internal suspend fun localYoutubeSource(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    if (uri.scheme !in setOf("file", "content")) return@withContext null
    val resolver = context.contentResolver
    val filename = if (uri.scheme == "file") uri.lastPathSegment else try {
        resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) it.getString(0) else null
        }
    } catch (_: RuntimeException) {
        null
    }
    val tags = try {
        resolver.openInputStream(uri)?.buffered()?.use { stream ->
            stream.mark(8)
            val header = ByteArray(8)
            val size = stream.read(header)
            val magic = String(header, 0, size.coerceAtLeast(0), Charsets.ISO_8859_1)
            stream.reset()
            when {
                magic.startsWith("ID3") -> readId3YoutubeTags(stream)
                magic.startsWith("OggS") -> readOggYoutubeTags(stream)
                magic.startsWith("fLaC") -> readFlacYoutubeTags(stream)
                magic.length == 8 && magic.substring(4) in setOf("ftyp", "moov", "mdat", "free", "skip", "wide") -> {
                    val asset = resolver.openAssetFileDescriptor(uri, "r") ?: return@use emptyList()
                    AssetFileDescriptor.AutoCloseInputStream(asset).use {
                        readMp4YoutubeTags(it.channel, asset.startOffset, asset.length.takeIf { size -> size >= 0 }
                            ?: (it.channel.size() - asset.startOffset))
                    }
                }
                else -> emptyList()
            }
        }.orEmpty()
    } catch (_: IOException) {
        emptyList()
    } catch (_: RuntimeException) {
        emptyList()
    }
    youtubeSourceId(tags, filename ?: uri.lastPathSegment)
}
