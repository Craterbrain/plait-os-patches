package app.plait.listen

import android.text.Html
import android.text.style.URLSpan
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import app.plait.design.*
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PodcastLibrary(
    catalog: PodcastCatalog?,
    refreshing: Boolean,
    refresh: () -> Unit,
    state: LazyListState,
    show: (PodcastShow) -> Unit,
    play: (PodcastEpisode) -> Unit,
    episodeMenu: (PodcastEpisode) -> Unit,
    filtering: Boolean,
    suggestion: PodcastFolderSuggestion?,
    acceptSuggestion: (String) -> Unit,
    dismissSuggestion: (String) -> Unit,
) {
    if (catalog?.shows?.isEmpty() == true && !filtering) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            if (suggestion != null) Box(Modifier.padding(horizontal = 12.dp)) {
                PodcastSuggestionCard(suggestion, { acceptSuggestion(suggestion.folder) }, { dismissSuggestion(suggestion.folder) })
            }
            LibraryMessage(
                "No subscriptions yet", "Search for a show, paste an RSS link, or import OPML.",
                icon = PlaitIcon.Podcasts,
            )
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        if (catalog == null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { PlaitSpinner() }
        } else {
            val episodes = remember(catalog, filtering) {
                if (filtering) catalog.episodes else catalog.episodes.filter { it.state == EpisodeState.New }
            }
            PullToRefreshBox(isRefreshing = refreshing, onRefresh = refresh, modifier = Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), state = state, contentPadding = PaddingValues(12.dp)) {
                    if (suggestion != null) item {
                        PodcastSuggestionCard(suggestion, { acceptSuggestion(suggestion.folder) }, { dismissSuggestion(suggestion.folder) })
                    }
                    if (catalog.shows.isEmpty()) {
                        item {
                            PlaitCard(Modifier.fillMaxWidth()) {
                                Text(
                                    if (filtering) "No matching podcasts" else "No subscriptions yet",
                                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyLarge,
                                )
                            }
                        }
                    } else {
                        for ((heading, shows) in catalog.shows.groupBy { if (it.serverName != null) "Server shows" else if (it.localOnly) "On this device" else "Subscribed shows" }) {
                            item { SectionLabel(heading) }
                            itemsIndexed(shows, key = { _, item -> "show-${item.id}" }) { index, item ->
                                PlaitGroupedRow(index, shows.lastIndex) {
                                    ListRow(item.title, subtitle = item.serverName?.let { "Managed by $it" } ?: item.author, lead = { PodcastCover(item.image) },
                                        onClick = { show(item) })
                                }
                            }
                        }
                        item { SectionLabel(if (filtering) "Matching episodes" else "New episodes", Modifier.padding(top = 8.dp)) }
                        if (episodes.isEmpty()) item {
                            Text(
                                if (filtering) "No matching episodes" else "No new episodes",
                                Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        itemsIndexed(episodes, key = { _, ep -> "episode-${ep.id}" }) { index, episode ->
                            val show = catalog.show(episode.showId)
                            EpisodeRow(episode, show?.title, show?.image, index, episodes.lastIndex, play, episodeMenu)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PodcastShowScreen(
    show: PodcastShow,
    episodes: List<PodcastEpisode>,
    refreshing: Boolean,
    refresh: () -> Unit,
    find: (() -> Unit)?,
    play: (PodcastEpisode) -> Unit,
    episodeMenu: (PodcastEpisode) -> Unit,
) {
    PullToRefreshBox(refreshing, refresh, Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            if (find != null) item {
                PlaitFilledButton(onClick = find, modifier = Modifier.fillMaxWidth()) { Text("Find this show") }
            }
            if (!show.author.isNullOrBlank()) item { SectionLabel(show.author) }
            show.serverName?.let { name -> item { SectionLabel("Managed by $name") } }
            if (episodes.isEmpty()) item {
                Text("No episodes yet", Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val feed = episodes.filter { it.id > 0 || it.serverKey != null }
            val local = episodes.filter { it.id < 0 && it.serverKey == null }
            itemsIndexed(feed, key = { _, ep -> ep.id }) { index, episode ->
                EpisodeRow(episode, null, show.image, index, feed.lastIndex, play, episodeMenu)
            }
            if (local.isNotEmpty()) item { SectionLabel("On this device") }
            itemsIndexed(local, key = { _, ep -> ep.id }) { index, episode ->
                EpisodeRow(episode, null, show.image, index, local.lastIndex, play, episodeMenu)
            }
        }
    }
}

@Composable
private fun EpisodeRow(
    episode: PodcastEpisode,
    showTitle: String?,
    showImage: String?,
    index: Int,
    lastIndex: Int,
    play: (PodcastEpisode) -> Unit,
    menu: (PodcastEpisode) -> Unit,
) {
    if (episode.localUri != null && episode.chaptersUrl == null && !episode.chaptersLoaded) {
        val context = androidx.compose.ui.platform.LocalContext.current
        LaunchedEffect(episode.id, episode.chapterKey) {
            PodcastRepository.get(context).runInBackground { loadChapters(episode.id) }
        }
    }
    val extra = when {
        episode.localUri != null -> "Downloaded"
        episode.downloadId != null -> "Downloading"
        else -> episode.duration?.let(::elapsedTime)
    }
    PlaitGroupedRow(index, lastIndex) {
        ListRow(
            episode.title,
            subtitle = listOfNotNull(showTitle, extra, episode.chapters.size.takeIf { it > 0 }?.let {
                if (it == 1) "1 chapter" else "$it chapters"
            }).joinToString(" · ").ifBlank { null },
            lead = { PodcastCover(episode.image, showImage) },
            trailing = {
                StateChip(episode.state.label, if (episode.state == EpisodeState.New) Tone.Accent else Tone.Neutral)
            },
            modifier = Modifier.combinedClickable(
                onClickLabel = "Open episode", onClick = { play(episode) },
                onLongClickLabel = "Episode options", onLongClick = { menu(episode) },
            ),
        )
    }
}

@Composable
internal fun PodcastSubscribeSheet(
    repository: PodcastRepository,
    initialQuery: String = "",
    dismiss: () -> Unit,
    subscribed: (Boolean) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var searching by remember { mutableStateOf(true) }
    var query by remember(initialQuery) { mutableStateOf(initialQuery) }
    var address by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<PodcastSearchResult>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var progress by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun subscribe(url: String, image: String? = null) {
        if (progress) return
        progress = true
        error = null
        scope.launch {
            try {
                subscribed(repository.subscribe(url, image, initialQuery.takeIf(String::isNotBlank)))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error = "Couldn’t subscribe. Check the feed URL and try again."
            } finally {
                progress = false
            }
        }
    }
    PlaitScrollSheet(dismiss, title = "Subscribe") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaitFilterChip("Search", searching, { if (!progress) { searching = true; error = null } }, Modifier.minimumInteractiveComponentSize())
            PlaitFilterChip("RSS URL", !searching, { if (!progress) { searching = false; error = null } }, Modifier.minimumInteractiveComponentSize())
        }
        if (searching) {
            PlaitSearchField(query, { query = it }, "Search shows")
            PlaitFilledButton(
                enabled = query.isNotBlank() && !progress, onClick = {
                    val term = query
                    progress = true
                    error = null
                    results = null
                    scope.launch {
                        try {
                            results = PodcastNetwork.search(context, term)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            error = "Couldn’t search for shows. Try again."
                        } finally {
                            progress = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Search") }
            val found = results
            if (found != null && found.isEmpty()) Text("No shows found", style = MaterialTheme.typography.bodyMedium)
            if (!found.isNullOrEmpty()) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    itemsIndexed(found, key = { _, result -> result.feedUrl }) { index, result ->
                        PlaitGroupedRow(index, found.lastIndex) {
                            ListRow(result.name, subtitle = result.author, lead = { PodcastCover(result.image) },
                                onClick = if (progress) null else ({ subscribe(result.feedUrl, result.image) }))
                        }
                    }
                }
            }
        } else {
            PlaitTextField(address, { address = it }, "RSS feed URL",
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Uri))
            PlaitFilledButton(
                enabled = httpUrl(address) != null && !progress, onClick = { subscribe(address) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Subscribe") }
        }
        if (progress) PlaitSpinner(Modifier.size(24.dp).align(Alignment.CenterHorizontally))
        error?.let { message -> NoticeCard(Tone.Danger) { Text(message, Modifier.padding(14.dp)) } }
    }
}


@Composable
internal fun PodcastShowOptions(
    show: PodcastShow,
    dismiss: () -> Unit,
    save: (ShowSettings) -> Unit,
    unsubscribe: (() -> Unit)?,
    channel: String? = null,
    editChannel: (() -> Unit)? = null,
) {
    var newest by remember { mutableStateOf(show.settings.newest.toString()) }
    var deletePlayed by remember { mutableStateOf(show.settings.deletePlayed) }
    var speed by remember { mutableFloatStateOf(show.settings.speedStep.toFloat()) }
    var silence by remember { mutableStateOf(show.settings.skipSilence) }
    PlaitSheet(dismiss, title = "Show settings") {
        Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SettingsGroup(sidePadding = 0.dp) {
                if (!show.localOnly && show.serverName == null) row {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text("Auto-download newest episodes", style = MaterialTheme.typography.bodyLarge)
                        Text("Use unmetered networks only. Enter 0 to turn off.", style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        PlaitTextField(newest, { value ->
                            if (value.length <= 9 && value.all { it in '0'..'9' }) newest = value
                        }, "Number of episodes", Modifier.padding(top = 8.dp),
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
                    }
                }
                if (!show.localOnly && show.serverName == null) row { SwitchRow("Delete after played", deletePlayed, { deletePlayed = it }) }
                row {
                    Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
                        Text("Speed · ${speedLabel(speed.roundToInt())}", style = MaterialTheme.typography.bodyLarge)
                        PlaitSlider(speed, { speed = it }, Modifier.fillMaxWidth(), range = 5f..30f, steps = 24)
                    }
                }
                row { SwitchRow("Skip silence", silence, { silence = it }) }
                if (editChannel != null && !show.localOnly) row {
                    SettingsRow("YouTube channel", subtitle = channel ?: "Link a channel for ytdlnis", onClick = editChannel)
                }
            }
            val count = newest.toIntOrNull()
            PlaitFilledButton(
                onClick = { if (count != null) save(ShowSettings(count, deletePlayed, speed.roundToInt(), silence)) },
                enabled = count != null, modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
            if (unsubscribe != null) PlaitTonalButton(onClick = unsubscribe, modifier = Modifier.fillMaxWidth()) { Text("Unsubscribe") }
        }
    }
}

@Composable
@Suppress("LongParameterList")
internal fun PodcastEpisodeMenuRows(
    episode: PodcastEpisode,
    notes: (() -> Unit)?,
    download: () -> Unit,
    remove: () -> Unit,
    mark: (EpisodeState) -> Unit,
    adFree: (() -> Unit)? = null,
    serverDownload: Pair<String, () -> Unit>? = null,
    daily: Boolean = true,
) {
    SettingsGroup(sidePadding = 0.dp) {
        if (serverDownload != null) row {
            SettingsRow(serverDownload.first, icon = PlaitIcon.Download, onClick = serverDownload.second)
        }
        if (adFree != null) row {
            SettingsRow("Download ad-free (ytdlnis)", icon = PlaitIcon.Download, onClick = adFree, chevron = false)
        }
        if (notes != null) row { SettingsRow("Episode notes", icon = PlaitIcon.Info, onClick = notes) }
        val label = when {
            episode.localUri != null -> "Remove download"
            episode.downloadId != null -> "Cancel download"
            else -> "Download"
        }
        if (daily && !episode.external && episode.serverKey == null) row {
            SettingsRow(label, icon = if (episode.downloadId == null) PlaitIcon.Download else PlaitIcon.Remove,
                onClick = if (episode.downloadId == null) download else remove, chevron = false)
        }
        val played = episode.state == EpisodeState.Played
        if (daily) row {
            SettingsRow(
                if (played) "Mark as new" else "Mark as played",
                icon = if (played) PlaitIcon.Restart else PlaitIcon.Check, chevron = false,
                onClick = { mark(if (played) EpisodeState.New else EpisodeState.Played) },
            )
        }
    }
}


@Composable
internal fun PodcastNotes(episode: PodcastEpisode, base: String?, dismiss: () -> Unit, seek: (Chapter) -> Unit) {
    val uriHandler = LocalUriHandler.current
    val primary = MaterialTheme.colorScheme.primary
    val notes by produceState<AnnotatedString?>(null, episode.notes, base, primary, uriHandler) {
        value = withContext(Dispatchers.Default) {
            val parsed = Html.fromHtml(podcastNotesHtml(episode.notes), Html.FROM_HTML_MODE_COMPACT, null, null)
            buildAnnotatedString {
                // Preserve span offsets while stripping the replacement character for inline media.
                append(parsed.toString().replace('\uFFFC', ' '))
                for (span in parsed.getSpans(0, parsed.length, URLSpan::class.java)) {
                    val link = httpUrl(span.url, base) ?: continue
                    val start = parsed.getSpanStart(span)
                    val end = parsed.getSpanEnd(span)
                    if (start >= 0 && end > start) addLink(
                        LinkAnnotation.Clickable(
                            link, TextLinkStyles(style = SpanStyle(color = primary, textDecoration = TextDecoration.Underline)),
                            linkInteractionListener = { runCatching { uriHandler.openUri(link) } },
                        ),
                        start, end,
                    )
                }
            }
        }
    }
    PlaitSheet(dismiss, title = "Episode notes") {
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 520.dp)) {
            item {
                val rendered = notes
                when {
                    rendered == null -> PlaitSpinner(Modifier.size(24.dp))
                    rendered.text.isBlank() -> Text("No episode notes")
                    else -> Text(rendered, style = MaterialTheme.typography.bodyMedium)
                }
            }
            episodeChapterRows(episode, seek)
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.episodeChapterRows(
    episode: PodcastEpisode, seek: (Chapter) -> Unit, skipped: List<SponsorSegment> = emptyList(),
) {
    val chapters = withSponsorChapters(episode.chapters, skipped)
    if (chapters.isNotEmpty()) {
        item { SectionLabel("Chapters") }
        chapterRows(chapters, skipped = skipped, seek = seek)
    } else if (episode.mayHaveChapters && !episode.chaptersLoaded) item {
        Text("Checking for chapters…", modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
internal fun PodcastEpisodePage(
    episode: PodcastEpisode, show: PodcastShow?, modifier: Modifier,
    seek: (Chapter) -> Unit,
    skipped: List<SponsorSegment> = emptyList(), durationMismatch: Boolean = false, waiting: Boolean = false,
    serverDownload: Int? = null,
) {
    LazyColumn(modifier, contentPadding = PaddingValues(start = 12.dp, top = 12.dp, end = 12.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                PodcastCover(episode.image, show?.image)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(episode.title, style = MaterialTheme.typography.titleLarge)
                    show?.let { Text(it.title, style = MaterialTheme.typography.bodyMedium) }
                    show?.serverName?.let { Text("Managed by $it", style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        if (serverDownload != null) item { StateChip("Downloading · $serverDownload%", Tone.Neutral) }
        if (waiting) item { StateChip("Waiting for ytdlnis", Tone.Neutral) }
        if (durationMismatch) item {
            NoticeCard(Tone.Neutral) { Text("SponsorBlock segments were ignored because the video and file durations differ.", Modifier.padding(12.dp)) }
        }
        episodeChapterRows(episode, seek, skipped)
    }
}

@Composable
internal fun PodcastIntervalSheet(hours: Int, dismiss: () -> Unit, select: (Int) -> Unit) {
    PlaitScrollSheet(dismiss, title = "Podcast refresh interval") {
        Text("Background refresh uses unmetered networks.", style = MaterialTheme.typography.bodyMedium)
        SettingsGroup(sidePadding = 0.dp) {
            PodcastSchedule.intervals.forEach { interval ->
                row {
                    SettingsRow(
                        if (interval == 1) "Every hour" else "Every $interval hours",
                        value = "Selected".takeIf { interval == hours },
                        onClick = { select(interval) }, chevron = false,
                    )
                }
            }
        }
    }
}
