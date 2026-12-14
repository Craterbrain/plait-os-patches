package app.plait.design

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Displays cover art or its fallback while the caller loads it. */
@Composable
fun PlaitCoverArt(art: ImageBitmap?, modifier: Modifier, size: Dp?, shape: Shape, fallbackIcon: Int) {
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
