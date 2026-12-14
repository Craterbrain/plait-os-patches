package app.plait.listen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Network
import android.net.Uri
import android.os.SystemClock
import android.util.AtomicFile
import android.util.LruCache
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.platform.LocalContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Cache feed artwork by address. Feed notes never pass image addresses here. */
internal object PodcastArtwork {
    private val writers = Array(8) { Mutex() }
    private val failedAt = LruCache<String, Long>(128)

    suspend fun find(context: Context, primary: String?, fallback: String? = null): File? {
        val urls = listOfNotNull(httpUrl(primary), httpUrl(fallback)).distinct()
        return urls.firstNotNullOfOrNull { load(context, it) }
    }

    suspend fun apple(context: Context, url: String?, network: Network? = null): File? =
        httpUrl(url)?.takeIf { it.startsWith("https://") }?.let { load(context, it, "apple", 600, network) }

    suspend fun chapter(context: Context, url: String): File? = load(context, url, "chapter", maxBytes = MAX_CHAPTER_BYTES)

    private suspend fun load(
        context: Context, url: String, prefix: String = "podcast", maxSize: Int = 512, network: Network? = null, maxBytes: Int = 16 * 1024 * 1024,
    ): File? {
        val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
        val key = "$prefix-$digest"
        val directory = File(context.filesDir, "art")
        val destination = File(directory, "$key.jpg")
        val writer = writers[key.hashCode() and (writers.size - 1)]
        return writer.withLock {
            withContext(Dispatchers.IO) {
                if (destination.isFile) return@withContext destination
                val now = SystemClock.elapsedRealtime()
                if (failedAt.get(key)?.let { now - it < 300_000 } == true) return@withContext null
                val result = try {
                    val bytes = PodcastNetwork.fetch(url, network = network, maxBytes = maxBytes, httpsOnly = prefix == "apple").bytes ?: return@withContext null
                    val bitmap = decode(bytes, maxSize) ?: throw IOException("Invalid podcast artwork")
                    directory.mkdirs()
                    val file = AtomicFile(destination)
                    val output = file.startWrite()
                    try {
                        if (!bitmap.compress(Bitmap.CompressFormat.JPEG, if (prefix == "apple") 75 else 80, output)) throw IOException("Could not write artwork")
                        file.finishWrite(output)
                    } catch (e: Exception) {
                        file.failWrite(output)
                        throw e
                    } finally {
                        bitmap.recycle()
                    }
                    destination
                } catch (_: IOException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
                if (result == null) failedAt.put(key, now)
                result
            }
        }
    }

    private fun decode(bytes: ByteArray, maxSize: Int): Bitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        val extent = maxOf(options.outWidth, options.outHeight)
        var sample = 1
        while (extent / sample / 2 >= maxSize) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return null
        val edge = maxOf(bitmap.width, bitmap.height)
        if (edge <= maxSize) return bitmap
        val scaled = Bitmap.createScaledBitmap(bitmap, (bitmap.width * maxSize.toLong() / edge).toInt().coerceAtLeast(1),
            (bitmap.height * maxSize.toLong() / edge).toInt().coerceAtLeast(1), true)
        bitmap.recycle()
        return scaled
    }
}

@Composable
internal fun PodcastCover(primary: String?, fallback: String? = null) {
    val context = LocalContext.current
    val uri by produceState<Uri?>(null, primary, fallback) {
        val abs = listOfNotNull(primary, fallback).firstOrNull { it.startsWith("abs://") }
        value = if (abs != null) Uri.parse(abs) else PodcastArtwork.find(context, primary, fallback)?.let(Uri::fromFile)
    }
    CoverArt(uri, fallbackIcon = app.plait.design.PlaitIcon.Podcasts)
}
