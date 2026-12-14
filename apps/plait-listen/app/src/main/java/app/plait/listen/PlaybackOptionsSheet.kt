package app.plait.listen

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import app.plait.design.PlaitIcon
import app.plait.design.PlaitScrollSheet
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow

@Composable
internal fun PlaybackOptionsSheet(
    current: Playback,
    player: Player?,
    currentTrack: Track?,
    currentBook: Audiobook?,
    currentEpisode: PodcastEpisode?,
    savingFiles: Boolean,
    dismiss: () -> Unit,
    showTrack: (Track) -> Unit,
    findDetails: (Track) -> Unit,
    requestFileSave: (AudioSaveRequest) -> Unit,
    showBook: (Audiobook) -> Unit,
    showEpisode: (PodcastEpisode) -> Unit,
) {
    PlaitScrollSheet(dismiss, title = "Playback options") {
        SettingsGroup(sidePadding = 0.dp) {
            if (!current.isSpoken && !current.smartQueue && player != null) {
                row {
                    SettingsRow("Shuffle", icon = PlaitIcon.Shuffle, value = if (current.shuffle) "On" else "Off",
                        onClick = { player.shuffleModeEnabled = !current.shuffle; dismiss() })
                }
                row {
                    val repeat = when (current.repeat) {
                        Player.REPEAT_MODE_ONE -> "One"
                        Player.REPEAT_MODE_ALL -> "All"
                        else -> "Off"
                    }
                    SettingsRow("Repeat", icon = PlaitIcon.Repeat, value = repeat, onClick = {
                        player.repeatMode = when (current.repeat) {
                            Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                            Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                            else -> Player.REPEAT_MODE_OFF
                        }
                        dismiss()
                    })
                }
            }
            currentTrack?.let { song ->
                val file = AudioSaveTarget(song.fingerprint, song.metadata.copy(title = song.title))
                row { SettingsRow("Track info", icon = PlaitIcon.Info, onClick = { dismiss(); showTrack(song) }) }
                if (song.remoteMusic == null) row {
                    SettingsRow("Find details", icon = PlaitIcon.Search, onClick = { dismiss(); findDetails(song) })
                }
                if (file.canSave && !savingFiles) row {
                    SettingsRow("Save to file", icon = PlaitIcon.Edit, onClick = {
                        dismiss()
                        requestFileSave(AudioSaveRequest(AudioSaveAction.Save, listOf(file)))
                    })
                }
            }
            currentBook?.let { book -> row {
                SettingsRow("Book options", icon = PlaitIcon.Book, onClick = { dismiss(); showBook(book) })
            } }
            currentEpisode?.let { episode -> row {
                SettingsRow("Episode options", icon = PlaitIcon.Podcasts, onClick = { dismiss(); showEpisode(episode) })
            } }
        }
    }
}

@Composable
internal fun SourcePickerSheet(
    selected: String?,
    servers: List<Pair<String, String>>,
    dismiss: () -> Unit,
    select: (String?) -> Unit,
) {
    PlaitScrollSheet(dismiss, title = "Source") {
        val sources = listOf(null to "All", "device" to "This device") + servers
        SettingsGroup(sidePadding = 0.dp) {
            sources.forEach { (id, name) -> row {
                SettingsRow(name, icon = if (id == selected) PlaitIcon.Check else null, onClick = { select(id) })
            } }
        }
    }
}
