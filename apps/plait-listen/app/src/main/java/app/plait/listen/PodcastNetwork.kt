package app.plait.listen

import android.net.Network
import android.util.Xml
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser

internal val listenUserAgent get() = "PlaitListen/${BuildConfig.VERSION_NAME}"

internal data class PodcastSearchResult(val name: String, val author: String?, val feedUrl: String, val image: String?)
internal data class FeedValidators(val url: String, val etag: String?, val lastModified: String?)
internal data class PodcastResponse(val bytes: ByteArray?, val validators: FeedValidators)

internal class HttpStatus(val code: Int, val retryAfterMillis: Long? = null) : IOException("HTTP $code")

internal object PodcastNetwork {
    suspend fun search(context: android.content.Context, query: String): List<PodcastSearchResult> =
        AppleClient(context).search(AppleEntity.Podcast, query).mapNotNull { candidate ->
            val feed = candidate.feed ?: return@mapNotNull null
            PodcastSearchResult(candidate.metadata.album ?: candidate.metadata.title ?: feed, candidate.metadata.artist, feed, candidate.image)
        }.distinctBy { it.feedUrl }

    suspend fun fetch(
        url: String,
        cached: FeedValidators? = null,
        network: Network? = null,
        maxBytes: Int = 16 * 1024 * 1024,
        redirectHost: String? = null,
        httpsOnly: Boolean = false,
    ): PodcastResponse = withContext(Dispatchers.IO) {
        var current = httpUrl(url) ?: throw IOException("Invalid feed URL")
        repeat(8) {
            val address = URI(current)
            if (httpsOnly && address.scheme != "https") throw IOException("HTTPS is required")
            if (redirectHost != null && (address.scheme != "https" || address.host != redirectHost || address.port !in listOf(-1, 443))) {
                throw IOException("Unexpected redirect")
            }
            val endpoint = address.toURL()
            val connection = (network?.openConnection(endpoint) ?: endpoint.openConnection()) as HttpURLConnection
            try {
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 10_000
                connection.readTimeout = 20_000
                connection.useCaches = false
                connection.setRequestProperty("User-Agent", listenUserAgent)
                if (current == cached?.url) {
                    cached.etag?.let { connection.setRequestProperty("If-None-Match", it) }
                    cached.lastModified?.let { connection.setRequestProperty("If-Modified-Since", it) }
                }
                val code = connection.responseCode
                val etag = connection.getHeaderField("ETag")
                val modified = connection.getHeaderField("Last-Modified")
                when {
                    code == HttpURLConnection.HTTP_NOT_MODIFIED && current == cached?.url -> {
                        return@withContext PodcastResponse(null, FeedValidators(current, etag ?: cached.etag, modified ?: cached.lastModified))
                    }
                    code in 200..299 -> {
                        val bytes = connection.inputStream.use { it.readPodcastBytes(maxBytes) }
                        return@withContext PodcastResponse(bytes, FeedValidators(current, etag, modified))
                    }
                    code in setOf(301, 302, 303, 307, 308) -> {
                        current = httpUrl(connection.getHeaderField("Location"), current)
                            ?: throw IOException("Invalid redirect")
                    }
                    else -> throw HttpStatus(code, retryAfter(connection.getHeaderField("Retry-After")))
                }
            } finally {
                connection.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}

private fun retryAfter(value: String?): Long? {
    if (value.isNullOrBlank()) return null
    value.trim().toLongOrNull()?.takeIf { it >= 0 && it <= Long.MAX_VALUE / 1_000 }?.let { return it * 1_000 }
    return try {
        val date = java.time.ZonedDateTime.parse(value, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME)
        (date.toInstant().toEpochMilli() - System.currentTimeMillis()).coerceAtLeast(0)
    } catch (_: java.time.DateTimeException) {
        null
    }
}

internal fun InputStream.readPodcastBytes(maxBytes: Int = 16 * 1024 * 1024): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8_192)
    while (true) {
        val count = read(buffer)
        if (count < 0) return output.toByteArray()
        if (output.size() + count > maxBytes) throw IOException("Podcast document is too large")
        output.write(buffer, 0, count)
    }
}

/** A short stream with a forged length must not allocate the declared metadata size. */
internal fun java.io.DataInputStream.readMetadataBytes(size: Int): ByteArray {
    if (size <= 64 * 1024) return ByteArray(size).also(::readFully)
    val output = ByteArrayOutputStream(64 * 1024)
    val block = ByteArray(64 * 1024)
    var remaining = size
    while (remaining > 0) {
        val length = minOf(remaining, block.size)
        readFully(block, 0, length)
        output.write(block, 0, length)
        remaining -= length
    }
    return output.toByteArray()
}

internal fun podcastXml(bytes: ByteArray): XmlPullParser = Xml.newPullParser().apply {
    setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
    setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
    setInput(bytes.inputStream(), null)
}
