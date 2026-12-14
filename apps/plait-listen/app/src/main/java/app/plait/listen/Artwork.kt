package app.plait.listen

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.plait.design.PlaitIcon
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Cover art from MediaStore's thumbnails (the picture embedded in the file, or the album's), cached in memory. Files
 * without art are remembered too, so a long list does not ask again on every scroll.
 */
internal object ArtworkCache {
    private object None
    private val cache = object : LruCache<String, Any>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Any) =
            if (value is ImageBitmap) value.width * value.height * 4 else 64
    }

    fun peek(uri: Uri, px: Int, embeddedAudio: Boolean): ImageBitmap? =
        cache.get(key(uri, px, embeddedAudio)) as? ImageBitmap

    suspend fun load(context: Context, uri: Uri, px: Int, embeddedAudio: Boolean): ImageBitmap? {
        val key = key(uri, px, embeddedAudio)
        when (val hit = cache.get(key)) {
            is ImageBitmap -> return hit
            None -> return null
        }
        val bitmap = withContext(Dispatchers.IO) {
            val thumbnail = try {
                if (uri.scheme == "musicserver") {
                    MusicKey.from(uri.toString())?.let { ServerRepository.get(context).musicCover(it) }
                        ?.let { file -> sampledBitmap(px) { BitmapFactory.decodeFile(file.path, it) } }
                } else if (uri.scheme == "abs") {
                    val cover = AbsKey.source(uri.toString())?.first?.let { ServerRepository.get(context).cover(it) }
                    cover?.let { file -> sampledBitmap(px) { BitmapFactory.decodeFile(file.path, it) } }
                } else if (uri.scheme == "file") {
                    sampledBitmap(px) { BitmapFactory.decodeFile(uri.path, it) }
                } else context.contentResolver.loadThumbnail(uri, Size(px, px), null).asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
            thumbnail ?: if (embeddedAudio && uri.scheme != "abs") {
                val image = try {
                    if (context.contentResolver.getType(uri)?.startsWith("image/") == true) {
                        sampledBitmap(px) { options ->
                            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
                        }
                    } else null
                } catch (_: IOException) {
                    null
                } catch (_: SecurityException) {
                    null
                } catch (_: IllegalArgumentException) {
                    null
                }
                image ?: embeddedCover(context, uri, px)
            } else null
        }
        cache.put(key, bitmap ?: None)
        return bitmap
    }

    fun clear() = cache.evictAll()

    private fun embeddedCover(context: Context, uri: Uri, px: Int): ImageBitmap? {
        val bytes = try {
            MediaMetadataRetriever().use { retriever ->
                retriever.setDataSource(context, uri)
                retriever.embeddedPicture
            }
        } catch (_: RuntimeException) {
            null
        } catch (_: IOException) {
            null
        } ?: return null
        return sampledBitmap(px) { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
    }

    private fun sampledBitmap(px: Int, decode: (BitmapFactory.Options) -> android.graphics.Bitmap?): ImageBitmap? {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        decode(options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return null
        var sample = 1
        val edge = maxOf(options.outWidth, options.outHeight)
        while (edge / sample / 2 >= px) sample *= 2
        options.inJustDecodeBounds = false
        options.inSampleSize = sample
        return decode(options)?.asImageBitmap()
    }

    private fun key(uri: Uri, px: Int, embeddedAudio: Boolean) = "$embeddedAudio|$px|$uri"
}

/** The art for [uri] (a song or an album), or the music tile while there is none. */
@Composable
internal fun CoverArt(
    uri: Uri?,
    modifier: Modifier = Modifier,
    /** null: [modifier] sets the size (the big player art). */
    size: Dp? = 40.dp,
    shape: Shape = MaterialTheme.shapes.medium,
    px: Int = 160,
    fallbackIcon: Int = PlaitIcon.Music,
    embeddedAudio: Boolean = false,
) {
    val context = LocalContext.current
    val art = produceState(uri?.let { ArtworkCache.peek(it, px, embeddedAudio) }, uri, px, embeddedAudio) {
        value = uri?.let { ArtworkCache.peek(it, px, embeddedAudio) ?: ArtworkCache.load(context, it, px, embeddedAudio) }
    }.value
    Box(
        modifier.then(if (size != null) Modifier.size(size) else Modifier).clip(shape).background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        if (art != null) {
            Image(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Icon(painterResource(fallbackIcon), null, Modifier.size(if (size != null) size * 0.45f else 96.dp), MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}
