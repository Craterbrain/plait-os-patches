/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import android.text.format.DateUtils
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.viewpager2.widget.ViewPager2
import app.plait.design.*
import kotlin.math.roundToInt
import org.kde.kdeconnect.helpers.DEFAULT_MAX_VOLUME
import org.kde.kdeconnect.plugins.mpris.MprisPlugin.MprisPlayer
import org.kde.kdeconnect.plugins.systemvolume.SystemVolumePlugin
import org.kde.kdeconnect_tp.R

@Composable
internal fun ColumnScope.MediaPager(pager: ViewPager2) {
    var page by remember { mutableIntStateOf(pager.currentItem) }
    DisposableEffect(pager) {
        val callback = object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) { page = position }
        }
        pager.registerOnPageChangeCallback(callback)
        onDispose { pager.unregisterOnPageChangeCallback(callback) }
    }
    AndroidView({ pager }, Modifier.weight(1f).fillMaxWidth())
    PlaitSegmented(listOf(stringResource(R.string.tool_player), stringResource(R.string.tool_outputs)),
        page, { pager.currentItem = it }, Modifier.padding(horizontal = 16.dp, vertical = 10.dp))
}

@Composable
internal fun PlayerControls(
    players: List<String>, player: MprisPlayer?, interval: Int, position: Long, remaining: Boolean,
    toggleTime: () -> Unit, select: (String) -> Unit, seek: (Int?) -> Unit, open: () -> Unit,
    @Suppress("UNUSED_PARAMETER") revision: Int // Upstream mutates MprisPlayer in place.
) {
    var picker by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (player == null) {
            PlaitEmptyState(PlaitIcon.Music, stringResource(R.string.no_players_connected))
            return@Column
        }
        val art = player.getAlbumArt()
        if (art == null) TonalTile(PlaitIcon.Album, size = 112.dp, shape = MaterialTheme.shapes.extraLarge)
        else Image(art.asImageBitmap(), null, Modifier.size(208.dp).clip(MaterialTheme.shapes.extraLarge), contentScale = ContentScale.Crop)
        Text(player.title.ifBlank { player.playerName }, style = MaterialTheme.typography.headlineSmall,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (player.artist.isNotBlank()) Text(player.artist, style = MaterialTheme.typography.bodyLarge)
        ToolRow {
            PlaitTonalButton({ picker = true }, Modifier.weight(1f)) {
                PlaitIcon(PlaitIcon.QueueMusic, null)
                Text(player.playerName, Modifier.padding(horizontal = 10.dp).weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                PlaitIcon(PlaitIcon.ExpandMore, null)
            }
            if (!player.getHttpUrl().isNullOrEmpty()) PlaitActionTile(PlaitIcon.OpenInNew, stringResource(R.string.mpris_open_url), open)
        }
        if (player.isSeekAllowed) {
            Column {
                PlaitSlider(position.toFloat(), { seek(it.roundToInt()) }, Modifier.fillMaxWidth(),
                    range = 0f..player.length.coerceAtLeast(1).toFloat(), onValueChangeFinished = { seek(null) })
                ToolRow {
                    Text(DateUtils.formatElapsedTime(position / 1000), Modifier.weight(1f))
                    val time = if (remaining) "-" + DateUtils.formatElapsedTime((player.length - position).coerceAtLeast(0) / 1000)
                        else DateUtils.formatElapsedTime(player.length / 1000)
                    PlaitTextButton(time, toggleTime)
                }
            }
        }
        ToolRow {
            val skips = player.isGoPreviousAllowed || player.isGoNextAllowed
            if (skips) PlaitActionTile(PlaitIcon.SkipPrevious, stringResource(R.string.mpris_previous),
                player::sendPrevious, enabled = player.isGoPreviousAllowed)
            if (player.isSeekAllowed) SeekStep(-interval, player)
            PlaitActionTile(if (player.isPlaying) PlaitIcon.Pause else PlaitIcon.Play,
                stringResource(if (player.isPlaying) R.string.mpris_pause else R.string.mpris_play),
                player::sendPlayPause, main = true, size = 68.dp,
                enabled = if (player.isPlaying) player.isPauseAllowed else player.isPlayAllowed)
            if (player.isSeekAllowed) SeekStep(interval, player)
            if (skips) PlaitActionTile(PlaitIcon.SkipNext, stringResource(R.string.mpris_next),
                player::sendNext, enabled = player.isGoNextAllowed)
        }
        ToolRow {
            if (player.isShuffleAllowed) PlaitActionTile(PlaitIcon.Shuffle, stringResource(R.string.mpris_shuffle),
                { player.sendSetShuffle(!player.shuffle) }, main = player.shuffle)
            if (player.isStopAllowed) PlaitActionTile(PlaitIcon.Stop, stringResource(R.string.mpris_stop), player::sendStop)
            if (player.isLoopStatusAllowed) PlaitActionTile(
                if (player.loopStatus == "Track") PlaitIcon.RepeatOne else PlaitIcon.Repeat,
                stringResource(R.string.mpris_loop), {
                    player.sendSetLoopStatus(when (player.loopStatus) {
                        "None" -> "Track"
                        "Track" -> "Playlist"
                        else -> "None"
                    })
                }, main = player.loopStatus != "None")
        }
        if (player.isSetVolumeAllowed) ToolRow {
            PlaitIcon(PlaitIcon.Volume, stringResource(R.string.mpris_volume))
            VolumeSlider(player.volume, DEFAULT_MAX_VOLUME, player::sendSetVolume)
        }
    }
    val online = player?.device?.isReachableFlow?.collectAsStateWithLifecycle()?.value == true
    LaunchedEffect(online) { if (!online) picker = false }
    if (online && picker && player != null) PlaitScrollSheet({ picker = false }, stringResource(R.string.tool_player)) {
        for (name in players) PlaitChoiceRow(name, name == player.playerName, { picker = false; select(name) }, radio = true)
    }
}

@Composable
private fun SeekStep(offset: Int, player: MprisPlayer) {
    val forward = offset > 0
    if (kotlin.math.abs(offset) == 10_000_000) {
        PlaitActionTile(if (forward) PlaitIcon.Forward10 else PlaitIcon.Replay10,
            stringResource(if (forward) R.string.mpris_ff else R.string.mpris_rew), { player.sendSeek(offset) })
    } else {
        PlaitTextButton((if (forward) "+" else "") + stringResource(R.string.tool_seek, offset / 1_000_000),
            { player.sendSeek(offset) })
    }
}

@Composable
private fun RowScope.VolumeSlider(volume: Int, max: Int, change: (Int) -> Unit, finish: ((Int) -> Unit)? = null) {
    var drag by remember { mutableStateOf<Int?>(null) }
    val value = drag ?: volume
    PlaitSlider(value.toFloat(), { drag = it.roundToInt(); change(it.roundToInt()) }, Modifier.weight(1f),
        range = 0f..max.coerceAtLeast(1).toFloat(), onValueChangeFinished = {
            drag?.let { finish?.invoke(it) }
            drag = null
        })
    Text("${(100.0 * value / max.coerceAtLeast(1)).roundToInt()}%", style = MaterialTheme.typography.labelLarge)
}

internal data class AudioOutput(val name: String, val description: String, val volume: Int, val max: Int,
                               val mute: Boolean, val selected: Boolean)

@Composable
internal fun Outputs(outputs: List<AudioOutput>, plugin: SystemVolumePlugin?) {
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.Bottom)) {
        if (outputs.isEmpty() || plugin == null) {
            item { PlaitEmptyState(PlaitIcon.Speaker, stringResource(R.string.tool_no_outputs)) }
        } else items(outputs, key = { it.name }) { sink ->
            PlaitCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(Modifier.fillMaxWidth().combinedClickable(onLongClick = { detail = sink.name },
                        onClick = { if (!sink.selected) plugin.sendEnable(sink.name) }),
                        verticalAlignment = Alignment.CenterVertically) {
                        PlaitRadioButton(sink.selected, null)
                        Text(sink.description, Modifier.padding(start = 12.dp).weight(1f), style = MaterialTheme.typography.titleMedium)
                        PlaitIconButton(PlaitIcon.Info, stringResource(R.string.tool_outputs), { detail = sink.name })
                    }
                    ToolRow {
                        PlaitActionTile(if (sink.mute) PlaitIcon.VolumeOff else PlaitIcon.Volume,
                            stringResource(if (sink.mute) R.string.tool_unmute else R.string.tool_mute),
                            { plugin.sendMute(sink.name, !sink.mute) }, main = sink.mute)
                        val send: (Int) -> Unit = { plugin.sendVolume(sink.name, it) }
                        VolumeSlider(sink.volume, sink.max, send, send)
                    }
                }
            }
        }
    }
    val online = plugin?.device?.isReachableFlow?.collectAsStateWithLifecycle()?.value == true
    LaunchedEffect(online) { if (!online) detail = null }
    if (online) detail?.let { name ->
        PlaitScrollSheet({ detail = null }, stringResource(R.string.tool_outputs)) {
            Text(name)
            PlaitTonalButton({ detail = null }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        }
    }
}
