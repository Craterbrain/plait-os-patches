package app.plait.listen

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.plait.design.*

@Composable
internal fun PlaybackFab(pausing: Boolean, tap: () -> Unit, queueOptions: () -> Unit) {
    PlaitFab(
        if (pausing) PlaitIcon.Pause else PlaitIcon.Play, if (pausing) "Pause" else "Play",
        onClick = tap, onLongClick = queueOptions, longClickLabel = "Queue options", modifier = Modifier.testTag("fab"),
    )
}

@Composable
internal fun QueueOptionsSheet(
    title: String,
    queued: Boolean,
    current: Boolean,
    dismiss: () -> Unit,
    queue: (next: Boolean, move: Boolean) -> Unit,
    addToPlaylist: () -> Unit,
    episodeActions: @Composable () -> Unit = {},
) {
    PlaitScrollSheet(dismiss, title = title) {
        SettingsGroup(sidePadding = 0.dp) {
            if (!current) row {
                SettingsRow(
                    if (queued) "Move to next" else "Play next", icon = PlaitIcon.SkipNext,
                    onClick = { queue(true, queued) }, chevron = false,
                )
            }
            if (!queued) row {
                SettingsRow("Add to queue", icon = PlaitIcon.QueueMusic, onClick = { queue(false, false) }, chevron = false)
            }
            row {
                SettingsRow("Add to playlist…", icon = PlaitIcon.AlbumAdd, onClick = addToPlaylist)
            }
        }
        episodeActions()
    }
}
