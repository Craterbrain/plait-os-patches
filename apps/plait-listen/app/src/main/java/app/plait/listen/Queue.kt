package app.plait.listen

import app.plait.design.PlaitReorderHandle
import app.plait.design.rememberReorderState
import app.plait.design.reorderRow
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import app.plait.design.*

private data class QueueEntry(val uid: Long, val index: Int, val item: MediaItem)

/**
 * The queue: the song playing, then what plays after it in play order. Without shuffle, rows drag to reorder; any row
 * can be removed. "Clear" keeps only the song playing; "Save as playlist" keeps the whole queue.
 */
@Composable
internal fun QueueSheet(
    player: Player,
    current: Playback?,
    podcasts: PodcastCatalog?,
    onDismiss: () -> Unit,
    saveAsPlaylist: (List<String>) -> Unit,
) {
    val shuffle = player.shuffleModeEnabled
    val currentIndex = player.currentMediaItemIndex
    val uid = remember { longArrayOf(0) } // row keys that survive moves (not state: only read while rebuilding)
    // Rebuilt when the queue changes size, the song changes or shuffle flips; a drag only moves rows here and in the player
    val upcoming = remember(current?.queueStamp, current?.id) {
        val timeline = player.currentTimeline
        val window = Timeline.Window()
        val list = mutableStateListOf<QueueEntry>()
        if (currentIndex != C.INDEX_UNSET && currentIndex < timeline.windowCount) {
            var index = timeline.getNextWindowIndex(currentIndex, Player.REPEAT_MODE_OFF, shuffle)
            while (index != C.INDEX_UNSET && list.size < 1000) {
                list += QueueEntry(uid[0]++, index, timeline.getWindow(index, window).mediaItem)
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffle)
            }
        }
        list
    }
    // Without shuffle the n-th upcoming row is the player's item currentIndex + 1 + n (after any drags too)
    fun playerIndex(position: Int) = if (shuffle) upcoming[position].index else currentIndex + 1 + position

    fun move(from: Int, to: Int) {
        if (shuffle || from == to || from !in upcoming.indices || to !in upcoming.indices) return
        player.moveMediaItem(playerIndex(from), playerIndex(to))
        upcoming.add(to, upcoming.removeAt(from))
    }

    val listState = rememberLazyListState()
    val headerRows = 1
    val reorder = rememberReorderState(listState, movable = { it is Long }) { from, to -> move(from - headerRows, to - headerRows) }
    val colors = MaterialTheme.colorScheme

    PlaitSheet(onDismiss, title = "Queue") {
        val songs = List(player.mediaItemCount) { player.getMediaItemAt(it) }.filterNot { it.isSpoken }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (shuffle) "Shuffled · ${itemCount(upcoming.size)} up next" else "${itemCount(upcoming.size)} up next",
                Modifier.weight(1f).padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            )
            if (songs.isNotEmpty()) PlaitActionChip("Save as playlist", {
                saveAsPlaylist(songs.map { it.mediaId })
            })
            if (upcoming.isNotEmpty()) PlaitActionChip("Clear", {
                val keep = player.currentMediaItemIndex
                if (keep + 1 < player.mediaItemCount) player.removeMediaItems(keep + 1, player.mediaItemCount)
                if (keep > 0) player.removeMediaItems(0, keep)
            })
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp), state = listState) {
            item(key = "playing") {
                val item = player.currentMediaItem
                if (item != null) {
                    ListRow(
                        title = item.mediaMetadata.title?.toString() ?: "Untitled track",
                        subtitle = queueByline(item),
                        lead = { QueueCover(item, podcasts) },
                        meta = if (current?.playRequested == true) "Playing" else "Paused",
                        emphasized = true,
                        modifier = Modifier.clip(MaterialTheme.shapes.medium).background(colors.primary.copy(alpha = 0.12f)),
                    )
                }
                if (shuffle && upcoming.size > 1) Text(
                    "Turn off shuffle to reorder the queue.",
                    Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                )
            }
            itemsIndexed(upcoming, key = { _, e -> e.uid }) { position, entry ->
                ListRow(
                    title = entry.item.mediaMetadata.title?.toString() ?: "Untitled track",
                    subtitle = queueByline(entry.item),
                    lead = { QueueCover(entry.item, podcasts) },
                    modifier = Modifier.reorderRow(reorder, entry.uid).clip(MaterialTheme.shapes.medium)
                        .background(if (reorder.dragging == entry.uid) colors.surfaceContainerHighest else colors.surfaceContainerHigh)
                        .then(if (reorder.dragging == null) Modifier.animateItem() else Modifier),
                    onClick = {
                        player.seekTo(playerIndex(position), entry.item.queuedStart)
                        player.play()
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PlaitIconButton(PlaitIcon.Close, "Remove from queue", { player.removeMediaItem(playerIndex(position)) })
                            if (!shuffle) PlaitReorderHandle(
                                reorder, entry.uid,
                                moveUp = if (position > 0) ({ move(position, position - 1) }) else null,
                                moveDown = if (position < upcoming.lastIndex) ({ move(position, position + 1) }) else null,
                            )
                        }
                    },
                )
            }
        }
    }
}


internal fun queueByline(item: MediaItem): String? {
    val artist = item.mediaMetadata.artist?.toString()
    val part = item.bookPartIndex?.takeIf { item.bookPartCount > 1 }
    return if (part == null) artist else listOfNotNull(artist, "Part ${part + 1}").joinToString(" · ")
}

@Composable
internal fun QueueCover(item: MediaItem, podcasts: PodcastCatalog?) {
    val episode = item.episodeId?.let { podcasts?.episode(it) }
    val uri = item.mediaMetadata.artworkUri
    when {
        episode != null && uri == null -> PodcastCover(episode.image, podcasts?.show(episode.showId)?.image)
        item.episodeId != null -> CoverArt(uri, fallbackIcon = PlaitIcon.Podcasts)
        item.bookId != null -> CoverArt(uri, fallbackIcon = PlaitIcon.Book, embeddedAudio = true)
        else -> CoverArt(uri ?: Uri.parse(item.mediaId), fallbackIcon = PlaitIcon.Music)
    }
}
