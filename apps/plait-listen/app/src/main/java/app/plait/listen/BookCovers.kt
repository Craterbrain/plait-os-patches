package app.plait.listen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal fun <T> preferredBookCover(custom: T?, apple: T?, embedded: T?, folder: T?, placeholder: T? = null): T? =
    custom ?: apple ?: embedded ?: folder ?: placeholder

internal data class SquareCrop(val width: Int, val height: Int, val left: Int, val top: Int, val side: Int)

/** Limit decode dimensions, then take the centered square in the oriented image. */
internal fun squareCrop(width: Int, height: Int, maxSide: Int = 1000): SquareCrop {
    require(width > 0 && height > 0 && maxSide in 1..1000)
    val scale = minOf(1.0, maxSide.toDouble() / minOf(width, height), maxSide * 4.0 / maxOf(width, height))
    val w = (width * scale).roundToInt().coerceAtLeast(1)
    val h = (height * scale).roundToInt().coerceAtLeast(1)
    val side = minOf(w, h)
    return SquareCrop(w, h, (w - side) / 2, (h - side) / 2, side)
}

internal data class BookCoverSelection(val custom: String? = null, val apple: String? = null)

internal object BookCoverStore {
    private fun prefs(context: Context) = context.getSharedPreferences("bookCovers", Context.MODE_PRIVATE)

    fun read(context: Context, id: String): BookCoverSelection {
        val prefs = prefs(context)
        fun get(key: String) = prefs.getString(key, null)?.takeIf { File(it).isFile }
        return BookCoverSelection(get("custom:$id"), get("apple:$id"))
    }

    fun select(context: Context, id: String, path: String, apple: Boolean) {
        val key = if (apple) "apple:$id" else "custom:$id"
        val prior = prefs(context).getString(key, null)
        prefs(context).edit().putString(key, path).apply()
        if (prior != path) removePrivate(prior)
        ListenDatabase.get(context).detailsChanged()
    }

    fun remove(context: Context, id: String) {
        val current = read(context, id)
        if (current.custom != null) {
            prefs(context).edit().remove("custom:$id").apply()
            removePrivate(current.custom)
        } else prefs(context).edit().remove("apple:$id").apply()
        ListenDatabase.get(context).detailsChanged()
    }

    private fun removePrivate(path: String?) {
        path?.let(::File)?.takeIf { it.name.startsWith("book-cover-") }?.delete()
    }

    private fun bitmap(context: Context, uri: Uri, embedded: Boolean, maxSide: Int): Bitmap {
        val source = if (embedded) {
            val bytes = MediaMetadataRetriever().use {
                it.setDataSource(context, uri)
                it.embeddedPicture
            } ?: throw IOException("That book has no embedded cover")
            ImageDecoder.createSource(ByteBuffer.wrap(bytes))
        } else if (uri.scheme == "file") ImageDecoder.createSource(File(requireNotNull(uri.path)))
        else ImageDecoder.createSource(context.contentResolver, uri)
        return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
            val crop = squareCrop(info.size.width, info.size.height, maxSide)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            decoder.setTargetSize(crop.width, crop.height)
            decoder.setCrop(Rect(crop.left, crop.top, crop.left + crop.side, crop.top + crop.side))
        }
    }

    fun sessionArtwork(context: Context, uri: Uri, embedded: Boolean): ByteArray? {
        val image = bitmap(context, uri, embedded, 480)
        return try {
            java.io.ByteArrayOutputStream().use { out ->
                for (quality in listOf(85, 65, 45)) {
                    out.reset()
                    if (image.compress(Bitmap.CompressFormat.JPEG, quality, out) && out.size() <= 256_000) {
                        return@use out.toByteArray()
                    }
                }
                null
            }
        } finally {
            image.recycle()
        }
    }

    suspend fun image(context: Context, uri: Uri, embedded: Boolean = false): File = withContext(Dispatchers.IO) {
        val bitmap = bitmap(context, uri, embedded, 1000)
        try {
            val directory = File(context.filesDir, "art")
            directory.mkdirs()
            val file = File(directory, "book-cover-${UUID.randomUUID()}.jpg")
            val atomic = AtomicFile(file)
            val stream = atomic.startWrite()
            try {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 86, stream)) throw IOException("Couldn’t save the cover")
                atomic.finishWrite(stream)
            } catch (e: Exception) {
                atomic.failWrite(stream)
                throw e
            }
            file
        } finally {
            bitmap.recycle()
        }
    }
}
