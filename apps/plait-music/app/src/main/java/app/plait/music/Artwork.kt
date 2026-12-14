package app.plait.music

import android.content.ContentResolver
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
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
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
    var generation by mutableIntStateOf(0)
        private set
    private val cache = object : LruCache<String, Any>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Any) =
            if (value is ImageBitmap) value.width * value.height * 4 else 64
    }

    fun peek(uri: Uri, px: Int): ImageBitmap? = cache.get(key(uri, px)) as? ImageBitmap

    suspend fun load(resolver: ContentResolver, uri: Uri, px: Int): ImageBitmap? {
        val key = key(uri, px)
        when (val hit = cache.get(key)) {
            is ImageBitmap -> return hit
            None -> return null
        }
        val startedIn = generation
        val bitmap = withContext(Dispatchers.IO) {
            try {
                resolver.loadThumbnail(uri, Size(px, px), null).asImageBitmap()
            } catch (_: IOException) {
                null
            } catch (_: SecurityException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
        if (startedIn == generation) cache.put(key, bitmap ?: None)
        return bitmap
    }

    fun clear() {
        cache.evictAll()
        generation++
    }

    private fun key(uri: Uri, px: Int) = "$px|$uri"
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
) {
    val resolver = LocalContext.current.contentResolver
    val art = key(resolver, uri, px, ArtworkCache.generation) {
        produceState(uri?.let { ArtworkCache.peek(it, px) }) {
            value = uri?.let { ArtworkCache.load(resolver, it, px) }
        }.value
    }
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
