package app.plait.music

import android.content.ContentResolver
import android.content.Context
import android.provider.MediaStore.Audio.Media
import android.text.format.DateFormat
import android.text.format.Formatter
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import app.plait.design.*
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Songs hidden from the library (the files stay on the device); kept by content address. */
internal object HiddenTracks {
    private fun prefs(context: Context) = context.getSharedPreferences("library", Context.MODE_PRIVATE)

    fun read(context: Context): Set<String> = prefs(context).getStringSet("hidden", null).orEmpty().toSet()

    fun write(context: Context, ids: Set<String>) {
        prefs(context).edit { putStringSet("hidden", ids) }
    }
}

/** What a long press on a song offers; [removeFromPlaylist] only on a playlist's page. */
@Composable
internal fun TrackActionsSheet(
    track: Track,
    onDismiss: () -> Unit,
    playNext: () -> Unit,
    addToQueue: () -> Unit,
    addToPlaylist: () -> Unit,
    goToAlbum: (() -> Unit)?,
    goToArtist: (() -> Unit)?,
    removeFromPlaylist: (() -> Unit)?,
    showInfo: () -> Unit,
    hide: () -> Unit,
    delete: () -> Unit,
) {
    PlaitSheet(onDismiss) {
        MenuHeader(track.title, listOfNotNull(track.artist, track.album).joinToString(" · "), track.uri)
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Play next", icon = PlaitIcon.SkipNext, onClick = playNext, chevron = false) }
            row { SettingsRow("Add to queue", icon = PlaitIcon.QueueMusic, onClick = addToQueue, chevron = false) }
            row { SettingsRow("Add to playlist", icon = PlaitIcon.AlbumAdd, onClick = addToPlaylist, chevron = false) }
            if (removeFromPlaylist != null) row {
                SettingsRow("Remove from this playlist", icon = PlaitIcon.Remove, onClick = removeFromPlaylist, chevron = false)
            }
        }
        if (goToAlbum != null || goToArtist != null) SettingsGroup(sidePadding = 0.dp) {
            if (goToAlbum != null) row { SettingsRow("Go to album", icon = PlaitIcon.Album, onClick = goToAlbum) }
            if (goToArtist != null) row { SettingsRow("Go to artist", icon = PlaitIcon.Artist, onClick = goToArtist) }
        }
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Track info", icon = PlaitIcon.Info, onClick = showInfo, chevron = false) }
            row {
                SettingsRow(
                    "Hide from library", subtitle = "The file stays on this device. Unhide it in Settings.",
                    icon = PlaitIcon.VisibilityOff, onClick = hide, chevron = false,
                )
            }
            row { SettingsRow("Delete from device", icon = PlaitIcon.Delete, onClick = delete, chevron = false) }
        }
    }
}

/** The art, title and line under it at the top of a long-press menu. */
@Composable
internal fun MenuHeader(title: String, subtitle: String, art: android.net.Uri?, round: Boolean = false, fallbackIcon: Int = PlaitIcon.Music) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CoverArt(
            art, size = 56.dp, fallbackIcon = fallbackIcon,
            shape = if (round) androidx.compose.foundation.shape.CircleShape else MaterialTheme.shapes.medium,
        )
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (subtitle.isNotEmpty()) Text(
                subtitle, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** One thing a long-press menu can do. */
internal class MenuAction(val label: String, val icon: Int, val chevron: Boolean = false, val run: () -> Unit)

/**
 * The long-press menu of an album, an artist or a playlist: groups of actions under a header. Albums and artists
 * offer no delete here: their songs are deleted one at a time from the song menu.
 */
@Composable
internal fun CollectionActionsSheet(
    title: String,
    subtitle: String,
    art: android.net.Uri?,
    round: Boolean,
    fallbackIcon: Int,
    onDismiss: () -> Unit,
    groups: List<List<MenuAction>>,
) {
    PlaitSheet(onDismiss) {
        MenuHeader(title, subtitle, art, round, fallbackIcon)
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            groups.filter { it.isNotEmpty() }.forEach { group ->
                SettingsGroup(sidePadding = 0.dp) {
                    group.forEach { a ->
                        row {
                            SettingsRow(a.label, icon = a.icon, chevron = a.chevron, onClick = {
                                onDismiss()
                                a.run()
                            })
                        }
                    }
                }
            }
        }
    }
}

/** Pick a playlist for [count] songs, or start a new one. */
@Composable
internal fun AddToPlaylistSheet(
    count: Int,
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    newPlaylist: () -> Unit,
    add: (Playlist) -> Unit,
) {
    PlaitSheet(onDismiss, title = if (count == 1) "Add to playlist" else "Add ${songCount(count)} to playlist") {
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            SettingsGroup(sidePadding = 0.dp) {
                row { SettingsRow("New playlist", icon = PlaitIcon.Add, onClick = newPlaylist, chevron = false) }
                playlists.forEach { p ->
                    row {
                        SettingsRow(p.name, subtitle = songCount(p.trackIds.size), icon = PlaitIcon.QueueMusic,
                            onClick = { add(p) }, chevron = false)
                    }
                }
            }
        }
    }
}

/** Asks for a playlist's name (new, renamed or saved from the queue). */
@Composable
internal fun PlaylistNameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, done: (String) -> Unit) {
    var name by remember { mutableStateOf(androidx.compose.ui.text.input.TextFieldValue(initial, androidx.compose.ui.text.TextRange(0, initial.length))) }
    val focus = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus),
                label = { Text("Name") }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                    capitalization = androidx.compose.ui.text.input.KeyboardCapitalization.Sentences,
                    imeAction = androidx.compose.ui.text.input.ImeAction.Done,
                ),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = {
                    if (name.text.isNotBlank()) done(name.text.trim())
                }),
            )
        },
        confirmButton = {
            PlaitFilledButton(onClick = { done(name.text.trim()) }, enabled = name.text.isNotBlank()) { Text(confirm) }
        },
        dismissButton = { PlaitButton("Cancel", onClick = onDismiss, kind = ButtonKind.Text) },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )
}

private data class TrackInfo(val rows: List<Pair<String, String>>)

private suspend fun readTrackInfo(context: Context, resolver: ContentResolver, track: Track): TrackInfo =
    withContext(Dispatchers.IO) {
        val rows = mutableListOf<Pair<String, String>>()
        rows += "Title" to track.title
        track.artist?.let { rows += "Artist" to it }
        track.album?.let { rows += "Album" to it }
        if (track.trackNumber > 0) {
            val disc = track.trackNumber / 1000
            rows += "Track" to (if (disc > 0) "Disc $disc, track ${track.trackNumber % 1000}" else "${track.trackNumber % 1000}")
        }
        if (track.duration > 0) rows += "Length" to elapsedTime(track.duration)
        val columns = arrayOf(
            Media.DISPLAY_NAME, Media.RELATIVE_PATH, Media.SIZE, Media.MIME_TYPE, Media.YEAR,
            Media.DATE_ADDED, Media.BITRATE, Media.GENRE, Media.COMPOSER,
        )
        try {
            resolver.query(track.uri, columns, null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    fun text(i: Int) = if (c.isNull(i)) null else c.getString(i).knownMetadata()
                    text(7)?.let { rows += "Genre" to it }
                    text(8)?.let { rows += "Composer" to it }
                    if (!c.isNull(4) && c.getInt(4) > 0) rows += "Year" to c.getInt(4).toString()
                    text(3)?.let { rows += "Format" to formatName(it) }
                    if (!c.isNull(6) && c.getLong(6) > 0) rows += "Bitrate" to "${c.getLong(6) / 1000} kbps"
                    if (!c.isNull(2)) rows += "Size" to Formatter.formatFileSize(context, c.getLong(2))
                    text(0)?.let { rows += "File" to it }
                    text(1)?.let { rows += "Folder" to it.trimEnd('/') }
                    if (!c.isNull(5)) {
                        val added = Date(c.getLong(5) * 1000)
                        rows += "Added" to "${DateFormat.getMediumDateFormat(context).format(added)}, ${DateFormat.getTimeFormat(context).format(added)}"
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RuntimeException) {
            // Keep the metadata already available when MediaStore cannot supply the rest.
            android.util.Log.w("TrackInfo", "Couldn’t read track details", e)
        }
        TrackInfo(rows)
    }

internal fun formatName(mime: String) = when (mime.lowercase()) {
    "audio/mpeg" -> "MP3"
    "audio/mp4", "audio/mp4a-latm", "audio/aac", "audio/x-m4a" -> "AAC (M4A)"
    "audio/flac", "audio/x-flac" -> "FLAC"
    "audio/ogg", "application/ogg" -> "Ogg"
    "audio/opus" -> "Opus"
    "audio/x-wav", "audio/wav" -> "WAV"
    "audio/alac" -> "ALAC"
    else -> mime
}

@Composable
internal fun TrackInfoSheet(track: Track, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val info = key(context, track) {
        produceState<TrackInfo?>(null) { value = readTrackInfo(context, context.contentResolver, track) }.value
    }
    PlaitSheet(onDismiss, title = "Track info") {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            SettingsGroup(inset = 14.dp, sidePadding = 0.dp) {
                (info?.rows ?: listOf("Title" to track.title)).forEach { (label, value) ->
                    row { SettingsRow(label, subtitle = value) }
                }
            }
        }
    }
}
