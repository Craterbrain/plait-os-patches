package app.plait.listen

import app.plait.design.PlaitReorderHandle
import app.plait.design.rememberReorderState
import app.plait.design.reorderRow
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.media3.common.MediaItem
import app.plait.design.*

@Composable
internal fun MixedPlaylistPage(
    entries: List<Pair<Int, MediaItem>>,
    missing: Int,
    podcasts: PodcastCatalog?,
    modifier: Modifier,
    play: (Int) -> Unit,
    shuffle: () -> Unit,
    episodeOptions: (Long) -> Unit,
    remove: (Int) -> Unit,
    move: (Int, Int) -> Unit,
) {
    val list = rememberLazyListState()
    val reorder = rememberReorderState(list, movable = { it is String && it.startsWith("row:") }, positionalKeys = true) { from, to ->
        move(from - 1, to - 1)
    }
    LazyColumn(modifier, state = list, contentPadding = PaddingValues(12.dp)) {
        item("header") {
            Row(
                Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(itemCount(entries.size), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                PlaitTonalButton(onClick = shuffle, enabled = entries.isNotEmpty()) { Text("Shuffle") }
                PlaitFilledButton(onClick = { play(0) }, enabled = entries.isNotEmpty()) { Text("Play") }
            }
            if (missing > 0) Text("$missing not on this device", Modifier.padding(bottom = 8.dp))
        }
        itemsIndexed(entries, key = { _, entry -> "row:${entry.first}" }) { index, (position, item) ->
            val metadata = item.mediaMetadata
            PlaitGroupedRow(index, entries.lastIndex) {
                ListRow(
                    metadata.title?.toString().orEmpty(), subtitle = queueByline(item),
                    modifier = Modifier.reorderRow(reorder, "row:$position"),
                    lead = { QueueCover(item, podcasts) }, onClick = { play(index) },
                    trailing = {
                        Row {
                            item.episodeId?.let { id -> ActionTile(PlaitIcon.MoreVert, "Episode options") { episodeOptions(id) } }
                            ActionTile(PlaitIcon.Close, "Remove from playlist") { remove(position) }
                            PlaitReorderHandle(reorder, "row:$position",
                                moveUp = if (index > 0) ({ move(index, index - 1) }) else null,
                                moveDown = if (index < entries.lastIndex) ({ move(index, index + 1) }) else null)
                        }
                    },
                )
            }
        }
    }
}
