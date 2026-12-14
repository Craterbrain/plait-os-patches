package app.plait.listen

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.plait.design.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun SponsorSettingsGroup(settings: SponsorSettings, change: (SponsorSettings) -> Unit) {
    SectionLabel("Skip sponsors")
    SettingsGroup {
        row { SwitchRow("Skip marked segments", settings.offline, { change(settings.copy(offline = it)) }) }
        row { SwitchRow("Look up sponsor segments online", settings.online, { change(settings.copy(online = it)) }) }
        SponsorCategory.entries.forEach { category ->
            row { SwitchRow(category.label, category in settings.categories, { enabled ->
                val categories = if (enabled) settings.categories + category else settings.categories - category
                change(settings.copy(categories = categories))
            }) }
        }
    }
}

@Composable
internal fun YouTubeChannelSheet(initial: String, dismiss: () -> Unit, save: (String?) -> Unit) {
    var input by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    PlaitScrollSheet(dismiss, title = "YouTube channel") {
        Text("Link the show to its YouTube channel to find episodes for ytdlnis.")
        PlaitTextField(input, { input = it.take(1024); error = null }, "Channel URL, handle, or ID")
        error?.let { message -> NoticeCard(Tone.Warning) { Text(message, Modifier.padding(12.dp)) } }
        PlaitFilledButton(enabled = !loading, onClick = {
            val channel = input.trim()
            if (channel.isEmpty()) save(null)
            else scope.launch {
                loading = true
                error = null
                try {
                    save(resolveYouTubeChannel(channel))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = if (channelReference(channel) == null) "Enter a YouTube channel URL, handle, or channel ID."
                        else "Couldn’t resolve the channel. Try entering its channel ID directly."
                } finally {
                    loading = false
                }
            }
        }) { Text(if (loading) "Finding channel…" else "Save") }
    }
}

@Composable
internal fun YouTubeCandidatesSheet(videos: List<YouTubeVideo>, dismiss: () -> Unit, select: (YouTubeVideo) -> Unit) {
    PlaitScrollSheet(dismiss, title = "Choose the YouTube episode") {
        SettingsGroup(sidePadding = 0.dp) {
            videos.forEach { video ->
                row {
                    SettingsRow(video.title,
                        subtitle = java.time.Instant.ofEpochMilli(video.published).atZone(java.time.ZoneId.systemDefault()).toLocalDate().toString(),
                        icon = PlaitIcon.Play, onClick = { select(video) })
                }
            }
        }
    }
}

internal fun withSponsorChapters(chapters: List<Chapter>, skipped: List<SponsorSegment>): List<Chapter> {
    if (skipped.isEmpty()) return chapters
    return (chapters + skipped.filter { segment -> chapters.none { it.start == segment.start } }.map {
        Chapter(0, it.start, it.category.label, it.end)
    }).sortedBy(Chapter::start)
}
