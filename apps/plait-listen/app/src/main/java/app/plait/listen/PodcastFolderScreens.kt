package app.plait.listen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.plait.design.*

@Composable
internal fun PodcastFolderSettings(
    settings: PodcastFolders, add: () -> Unit, remove: (PodcastFolder) -> Unit, removeFile: (String) -> Unit,
) {
    SectionLabel("Podcast folders")
    SettingsGroup {
        row { SettingsRow("Add podcast folder", icon = PlaitIcon.Folder, onClick = add) }
        for (folder in settings.folders.sortedBy { it.label }) row {
            SettingsRow(folder.label, chevron = false, trailing = { PlaitActionChip("Remove", { remove(folder) }) })
        }
        for ((key, title) in settings.files.toList().sortedBy { it.second }) row {
            SettingsRow(title, subtitle = "Single file", chevron = false,
                trailing = { PlaitActionChip("Remove", { removeFile(key) }) })
        }
    }
}

@Composable
internal fun PodcastFolderPicker(dismiss: () -> Unit, tree: () -> Unit, path: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    val directory = relativePodcastPath(value)
    PlaitScrollSheet(dismiss, title = "Add podcast folder") {
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Choose folder", icon = PlaitIcon.Folder, onClick = tree) }
        }
        PlaitTextField(value, { value = it }, "Relative path", placeholder = "Download/ytdlns")
        PlaitFilledButton(onClick = { directory?.let(path) }, enabled = directory != null,
            modifier = Modifier.fillMaxWidth()) { Text("Add path") }
    }
}

@Composable
internal fun ClassifyPodcastSheet(track: Track, dismiss: () -> Unit, folder: (String) -> Unit, file: () -> Unit) {
    PlaitScrollSheet(dismiss, title = "This is a podcast") {
        Text(track.title, style = MaterialTheme.typography.titleMedium)
        SettingsGroup(sidePadding = 0.dp) {
            track.folder?.takeIf { it.isNotBlank() }?.let { path ->
                row { SettingsRow("Add podcast folder", subtitle = path, icon = PlaitIcon.Folder, onClick = { folder(path) }) }
            }
            row { SettingsRow("Just this file", icon = PlaitIcon.Podcasts, onClick = file) }
        }
    }
}

@Composable
internal fun PodcastSuggestionCard(suggestion: PodcastFolderSuggestion, accept: () -> Unit, dismiss: () -> Unit) {
    NoticeCard(Tone.Accent) {
        Column(Modifier.padding(12.dp)) {
            Text("Treat ${suggestion.folder} as podcasts?", style = MaterialTheme.typography.titleSmall)
            val count = if (suggestion.count == 1) "1 episode" else "${suggestion.count} episodes"
            Text("$count from ${suggestion.shows.joinToString()}", style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PlaitButton("Treat as podcasts", accept, kind = ButtonKind.Text)
                PlaitButton("Not now", dismiss, kind = ButtonKind.Text)
            }
        }
    }
}
