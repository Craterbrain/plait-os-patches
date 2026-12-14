package app.plait.music

import app.plait.design.PlaitReorderHandle
import app.plait.design.rememberReorderState
import app.plait.design.reorderRow
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import app.plait.design.*

private data class QueueEntry(val uid: Long, val index: Int, val item: MediaItem)

private data class QueueSnapshot(
    val shuffle: Boolean,
    val currentIndex: Int,
    val count: Int,
    val playing: MediaItem?,
    val upcoming: List<QueueEntry>,
)

private fun Player.queueSnapshot(previous: QueueSnapshot?, nextUid: () -> Long): QueueSnapshot {
    val shuffle = shuffleModeEnabled
    val currentIndex = currentMediaItemIndex
    val timeline = currentTimeline
    val window = Timeline.Window()
    val entries = buildList {
        if (currentIndex in 0 until timeline.windowCount) {
            var index = timeline.getNextWindowIndex(currentIndex, Player.REPEAT_MODE_OFF, shuffle)
            while (index != C.INDEX_UNSET) {
                val item = timeline.getWindow(index, window).mediaItem
                val existing = previous?.upcoming?.getOrNull(size)
                add(QueueEntry(existing?.uid?.takeIf { existing.item == item } ?: nextUid(), index, item))
                index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, shuffle)
            }
        }
    }
    return QueueSnapshot(shuffle, currentIndex, timeline.windowCount, currentMediaItem, entries)
}

/**
 * The queue: the song playing, then what plays after it in play order. Without shuffle, rows drag to reorder; any row
 * can be removed. "Clear" keeps only the song playing; "Save as playlist" keeps the whole queue.
 */
@Composable
internal fun QueueSheet(
    player: Player,
    onDismiss: () -> Unit,
    saveAsPlaylist: (List<String>) -> Unit,
) {
    val uid = remember(player) { longArrayOf(0) }
    var queue by remember(player) { mutableStateOf(player.queueSnapshot(null) { uid[0]++ }) }
    DisposableEffect(player) {
        val listener = object : Player.Listener {
            override fun onEvents(player: Player, events: Player.Events) {
                if (events.containsAny(
                        Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION,
                        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_SHUFFLE_MODE_ENABLED_CHANGED,
                    )
                ) queue = player.queueSnapshot(queue) { uid[0]++ }
            }
        }
        player.addListener(listener)
        queue = player.queueSnapshot(queue) { uid[0]++ }
        onDispose { player.removeListener(listener) }
    }
    val shuffle = queue.shuffle
    val upcoming = queue.upcoming

    fun move(fromPosition: Int, toPosition: Int) {
        val snapshot = queue
        if (snapshot.shuffle) return
        val fromUid = upcoming.getOrNull(fromPosition)?.uid ?: return
        val toUid = upcoming.getOrNull(toPosition)?.uid ?: return
        val from = snapshot.upcoming.indexOfFirst { it.uid == fromUid }
        val to = snapshot.upcoming.indexOfFirst { it.uid == toUid }
        if (from == to || from < 0 || to < 0) return
        val fromIndex = snapshot.upcoming[from].index
        val toIndex = snapshot.upcoming[to].index
        val moved = snapshot.upcoming.toMutableList().apply { add(to, removeAt(from)) }
        queue = snapshot.copy(upcoming = moved.mapIndexed { i, entry -> entry.copy(index = snapshot.currentIndex + 1 + i) })
        player.moveMediaItem(fromIndex, toIndex)
    }

    val listState = rememberLazyListState()
    val headerRows = 1
    val reorder = rememberReorderState(listState, movable = { it is Long }) { from, to -> move(from - headerRows, to - headerRows) }
    val colors = MaterialTheme.colorScheme

    PlaitSheet(onDismiss, title = "Queue") {
        val count = queue.count
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (shuffle) "Shuffled · ${songCount(upcoming.size)} up next" else "${songCount(upcoming.size)} up next",
                Modifier.weight(1f).padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            )
            if (count > 0) PlaitActionChip("Save as playlist", {
                saveAsPlaylist(List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId })
            })
            if (queue.playing != null && count > 1) PlaitActionChip("Clear", {
                val keep = player.currentMediaItemIndex
                if (keep + 1 < player.mediaItemCount) player.removeMediaItems(keep + 1, player.mediaItemCount)
                if (keep > 0) player.removeMediaItems(0, keep)
            })
        }
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 560.dp), state = listState) {
            item(key = "playing") {
                val item = queue.playing
                if (item != null) {
                    ListRow(
                        title = item.mediaMetadata.title?.toString() ?: "Untitled track",
                        subtitle = item.mediaMetadata.artist?.toString(),
                        lead = { CoverArt(item.mediaId.toUri()) },
                        meta = "Playing",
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
                    subtitle = entry.item.mediaMetadata.artist?.toString(),
                    lead = { CoverArt(entry.item.mediaId.toUri()) },
                    modifier = Modifier.reorderRow(reorder, entry.uid).clip(MaterialTheme.shapes.medium)
                        .background(if (reorder.dragging == entry.uid) colors.surfaceContainerHighest else colors.surfaceContainerHigh)
                        .then(if (reorder.dragging == null) Modifier.animateItem() else Modifier),
                    onClick = {
                        queue.upcoming.firstOrNull { it.uid == entry.uid }?.let {
                            player.seekTo(it.index, 0)
                            player.play()
                        }
                    },
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton({ queue.upcoming.firstOrNull { it.uid == entry.uid }?.let { player.removeMediaItem(it.index) } }) {
                                PlaitIcon(PlaitIcon.Close, "Remove from queue", tint = colors.onSurfaceVariant)
                            }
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
