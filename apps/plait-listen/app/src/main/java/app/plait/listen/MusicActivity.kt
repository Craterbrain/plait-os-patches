package app.plait.listen

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.view.HapticFeedbackConstants
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.BundleListRetriever
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.plait.design.*
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MusicActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) takeImport(intent)
        setContent { PlaitTheme { MusicScreen() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeImport(intent)
    }

    /** A playlist file opened from Files (or shared) is offered for import. */
    private fun takeImport(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW && AbsOAuthCallback.accept(intent.data)) return
        val uri = when (intent?.action) {
            Intent.ACTION_VIEW -> intent.data
            Intent.ACTION_SEND -> runCatching {
                androidx.core.content.IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
            }.getOrNull()
            else -> null
        }
        if (uri?.scheme != "content" || uri.authority.isNullOrBlank() || uri.toString().length > 8192) return
        if (checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                Intent.FLAG_GRANT_READ_URI_PERMISSION) != PackageManager.PERMISSION_GRANTED) return
        pendingImport.value = uri
    }

    companion object {
        internal val pendingImport = kotlinx.coroutines.flow.MutableStateFlow<Uri?>(null)
    }
}

private val playlistTypes = arrayOf(
    "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl",
    "audio/x-scpls", "application/pls+xml", "text/plain", "application/octet-stream",
)

/** A playlist name dialog's purpose. */
private sealed interface NameRequest {
    data class New(val tracks: List<String>, val server: String? = null) : NameRequest
    data class Rename(val playlist: Playlist) : NameRequest
}

/** A long-pressed song, and its place when it was pressed on a playlist's page. */
private data class TrackTarget(val track: Track, val playlistPosition: Int? = null)

private val audioPermission: String
    get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

internal fun Context.hasAudioAccess() =
    checkSelfPermission(audioPermission) == PackageManager.PERMISSION_GRANTED

internal data class Playback(
    val id: String?,
    val title: String,
    val artist: String?,
    val album: String?,
    val playRequested: Boolean,
    val moving: Boolean,
    val duration: Long,
    val position: Long,
    val seekable: Boolean,
    val next: Boolean,
    val previous: Boolean,
    val failed: Boolean,
    val shuffle: Boolean = false,
    val repeat: Int = Player.REPEAT_MODE_OFF,
    /** Changes whenever the queue does, so the queue sheet reads it again. */
    val queueStamp: Int = 0,
    val bookId: String? = null,
    val episodeId: Long? = null,
    val showId: Long? = null,
    val cover: Uri? = null,
    val partIndex: Int = 0,
    val speed: Float = 1f,
    val smartQueue: Boolean = false,
    val mixedQueue: Boolean = false,
    val audioFormat: Format? = null,
) {
    val isSpoken get() = bookId != null || episodeId != null
    val artUri: Uri? get() = cover ?: if (episodeId == null && bookId == null) id?.let(Uri::parse) else null
}

private fun Player.snapshot() = Playback(
    currentMediaItem?.mediaId,
    mediaMetadata.title?.toString().orEmpty(),
    mediaMetadata.artist?.toString(),
    mediaMetadata.albumTitle?.toString(),
    playWhenReady && playbackState != Player.STATE_ENDED && playerError == null,
    isPlaying,
    duration.takeUnless { it == C.TIME_UNSET } ?: 0,
    currentPosition,
    isCurrentMediaItemSeekable,
    hasNextMediaItem(),
    currentMediaItem != null && (isCurrentMediaItemSeekable || hasPreviousMediaItem()),
    playerError != null,
    shuffleModeEnabled,
    repeatMode,
    31 * (31 * mediaItemCount + currentMediaItemIndex) + shuffleModeEnabled.hashCode(),
    bookId = currentMediaItem?.bookId,
    episodeId = currentMediaItem?.episodeId,
    showId = currentMediaItem?.showId,
    cover = mediaMetadata.artworkUri,
    partIndex = currentMediaItem?.bookPartIndex ?: currentMediaItemIndex,
    speed = playbackParameters.speed,
    smartQueue = currentMediaItem?.smartQueue == true,
    mixedQueue = isMixedQueue(),
    audioFormat = if (isCommandAvailable(Player.COMMAND_GET_TRACKS)) {
        currentTracks.groups.firstNotNullOfOrNull { group ->
            if (group.type != C.TRACK_TYPE_AUDIO) null
            else (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat)
        }
    } else null,
)

private enum class Screen { Library, Search, Collection, Book, Series, PodcastShow, PodcastEpisode, NowPlaying, Settings, Servers, SmartEditor }
private enum class MusicView { Songs, Albums, Artists, Genres }

/** The current position, read again every half second while it moves and the screen is up. */
@Composable
private fun livePosition(playback: Playback, player: Player?, interactive: Boolean): MutableLongState {
    val position = remember(playback.id, playback.position) { mutableLongStateOf(playback.position) }
    LaunchedEffect(player, interactive, playback.moving, playback.id, playback.position) {
        if (interactive && playback.moving && player != null) {
            while (true) {
                position.longValue = player.currentPosition
                delay(500)
            }
        }
    }
    return position
}

@androidx.annotation.OptIn(UnstableApi::class)
@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun MusicScreen() {
    val context = LocalContext.current
    val offloadActive by PlaybackService.offloadActive.collectAsStateWithLifecycle(
        minActiveState = Lifecycle.State.RESUMED,
    )
    val sleepTimer by PlaybackService.sleepTimer.collectAsStateWithLifecycle()
    val sponsorDisplay by PlaybackService.sponsorDisplay.collectAsStateWithLifecycle()
    var sponsorSettings by remember(context) { mutableStateOf(SponsorSettings.read(context)) }
    val focusManager = LocalFocusManager.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    // Re-read on every return to the app, since the grant is changed on a system screen
    val allFiles = remember(foreground) { android.os.Environment.isExternalStorageManager() }
    val interactive = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    var screen by rememberSaveable { mutableStateOf(Screen.Library) }
    // Where Now playing and Settings go back to (the library or an album/artist page)
    var under by rememberSaveable { mutableStateOf(Screen.Library) }
    var collectionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var podcastShowId by rememberSaveable { mutableStateOf<Long?>(null) }
    var podcastShowName by rememberSaveable { mutableStateOf<String?>(null) }
    var pageEpisodeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var episodeReturn by rememberSaveable { mutableStateOf(Screen.Library) }
    var queueBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var rareEpisodeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var nowOptions by rememberSaveable { mutableStateOf(false) }
    var musicSpeed by rememberSaveable { mutableStateOf(false) }
    var menuEpisodeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var notesEpisodeId by rememberSaveable { mutableStateOf<Long?>(null) }
    var optionsShowId by rememberSaveable { mutableStateOf<Long?>(null) }
    var removeShowId by rememberSaveable { mutableStateOf<Long?>(null) }
    var showSubscribe by rememberSaveable { mutableStateOf(false) }
    var subscribeQuery by rememberSaveable { mutableStateOf("") }
    var showPodcastInterval by rememberSaveable { mutableStateOf(false) }
    var podcastHours by remember { mutableIntStateOf(PodcastSchedule.hours(context)) }
    val podcasts = remember(context) { PodcastRepository.get(context) }
    val localPodcastsView by podcasts.catalog.collectAsStateWithLifecycle()
    val abs = remember(context) { ServerRepository.get(context) }
    val serverView by abs.view.collectAsStateWithLifecycle()
    val podcastCatalog = remember(serverView, localPodcastsView) { serverView.podcastCatalog(localPodcastsView, abs::showOptions) }
    var showAddServer by rememberSaveable { mutableStateOf(false) }
    var activeServerId by rememberSaveable { mutableStateOf<String?>(null) }
    var serverSignInId by rememberSaveable { mutableStateOf<String?>(null) }
    var sourcePicker by rememberSaveable { mutableStateOf(false) }
    var bookSource by rememberSaveable { mutableStateOf<String?>(null) }
    var musicSource by rememberSaveable { mutableStateOf<String?>(null) }
    var playlistDestination by remember { mutableStateOf<List<String>?>(null) }
    var lyricsTrack by remember { mutableStateOf<Track?>(null) }
    var serversChanged by remember { mutableIntStateOf(0) }
    val podcastRefreshing by podcasts.refreshing.collectAsStateWithLifecycle()
    val podcastShow = podcastShowId?.let { podcastCatalog?.show(it) }
    val pageEpisode = pageEpisodeId?.let { podcastCatalog?.episode(it) }
    val ytdlnisPrefs = remember(context) { YtdlnisSettings.prefs(context) }
    var channelRevision by remember { mutableIntStateOf(0) }
    var editYoutubeShow by rememberSaveable { mutableStateOf<Long?>(null) }
    var videoChoices by remember { mutableStateOf<Pair<Long, List<YouTubeVideo>>?>(null) }
    var showYtdlnisNotice by rememberSaveable { mutableStateOf(false) }
    var waitingVideos by remember { mutableStateOf(YtdlnisSettings.waiting(context)) }
    var waitingScan by remember { mutableIntStateOf(0) }
    val ytdlnisInstalled = remember(context, interactive) {
        try {
            context.packageManager.getPackageInfo(YTDLNIS_PACKAGE, 0)
            true
        } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
            false
        }
    }
    val lookupEpisode = (menuEpisodeId ?: rareEpisodeId)?.let { podcastCatalog?.episode(it) }
        ?: pageEpisode.takeIf { screen == Screen.PodcastEpisode }
    val lookupShow = lookupEpisode?.let { podcastCatalog?.show(it.showId) }
    val youtubeChannel = remember(lookupShow?.id, channelRevision) {
        lookupShow?.takeUnless { it.localOnly || it.serverName != null }?.let { ytdlnisPrefs.getString("channel:${it.id}", null) }
    }
    val channelVideos = remember { mutableMapOf<String, Pair<Long, List<YouTubeVideo>>>() }
    val matchKey = youtubeChannel to lookupEpisode?.id
    val matchedVideos by produceState<Pair<Pair<String?, Long?>, List<YouTubeVideo>>?>(null, matchKey, ytdlnisInstalled) {
        value = null
        val channel = youtubeChannel ?: return@produceState
        val episode = lookupEpisode ?: return@produceState
        if (!ytdlnisInstalled || episode.published == null) return@produceState
        try {
            val now = SystemClock.elapsedRealtime()
            val videos = channelVideos[channel]?.takeIf { now - it.first < 15 * 60_000 }?.second
                ?: youtubeVideos(channel).also { channelVideos[channel] = now to it }
            value = matchKey to matchYouTubeVideos(episode.title, lookupShow?.title.orEmpty(), episode.number, episode.published, videos)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed channel feed never interrupts listening or downloads from the podcast feed.
        }
    }
    val youtubeMatches = matchedVideos?.takeIf { it.first == matchKey && ytdlnisInstalled }?.second.orEmpty()
    LaunchedEffect(foreground, waitingVideos) {
        if (!foreground || waitingVideos.isEmpty()) return@LaunchedEffect
        while (true) {
            if (waitingVideos.any { wait -> System.currentTimeMillis() - wait.sent >= YTDLNIS_HOUR }) {
                waitingVideos = YtdlnisSettings.waiting(context)
                break
            }
            waitingScan++
            delay(20_000)
            val remaining = YtdlnisSettings.waiting(context)
            if (remaining != waitingVideos) {
                waitingVideos = remaining
                break
            }
        }
    }
    val chaptersToLoad = if (screen == Screen.PodcastEpisode) pageEpisode else null
    val notesToLoad = notesEpisodeId?.let { podcastCatalog?.episode(it) }
    for (episode in listOfNotNull(chaptersToLoad, notesToLoad).distinctBy { it.id }) {
        key(episode.id) {
            LaunchedEffect(episode.chapterKey) {
                try {
                    podcasts.loadChapters(episode.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.w("PodcastChapters", "Could not load episode chapters")
                }
            }
        }
    }
    var importOpmlRunning by remember { mutableStateOf(false) }
    var section by rememberSaveable { mutableStateOf(LibrarySection.Music) }
    var musicView by rememberSaveable { mutableStateOf(MusicView.Songs) }
    val musicSearch = rememberLibrarySearch()
    val bookSearch = rememberLibrarySearch()
    val podcastSearch = rememberLibrarySearch()
    val playlistSearch = rememberLibrarySearch()
    val globalSearch = rememberLibrarySearch()
    var searchOnly by rememberSaveable { mutableStateOf<LibrarySection?>(null) }
    var podcastNew by rememberSaveable { mutableStateOf(false) }
    var searchSourceMusic by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var showFilterOptions by rememberSaveable { mutableStateOf(false) }
    var showMusicSort by rememberSaveable { mutableStateOf(false) }
    var showSmartTemplates by rememberSaveable { mutableStateOf(false) }
    val sortPreferences = remember(context) { context.getSharedPreferences("librarySort", Context.MODE_PRIVATE) }
    var savedSorts by remember {
        mutableStateOf((MusicView.entries.map { it.name } + "Genre songs").associateWith { view ->
            val field = SmartField.entries.firstOrNull { it.name == sortPreferences.getString("$view.field", null) }
            SmartSort(field ?: SmartField.Title, if (sortPreferences.getBoolean("$view.desc", false))
                SmartDirection.Descending else SmartDirection.Ascending, seed = 0)
        })
    }
    fun saveMusicSort(view: String, sort: SmartSort) {
        savedSorts = savedSorts + (view to sort)
        sortPreferences.edit().putString("$view.field", sort.field.name)
            .putBoolean("$view.desc", sort.direction == SmartDirection.Descending).apply()
    }
    val filterDb = remember(context) { ListenDatabase.get(context) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var granted by remember { mutableStateOf(context.hasAudioAccess()) }
    var scannedMusic by remember { mutableStateOf<Library?>(null) }
    var folders by remember { mutableStateOf(BookFolders.read(context)) }
    var podcastFolders by remember { mutableStateOf(PodcastFolderStore.read(context)) }
    val podcastTrees = remember(podcastFolders.folders, folders) {
        podcastTreePaths(context, podcastFolders.folders.filter { it.tree }.map { it.value } + folders)
    }
    var podcastAudio by remember { mutableStateOf<List<LocalAudio>?>(null) }
    var scannedBooks by remember { mutableStateOf<BookCatalog?>(null) }
    var bookScanError by remember { mutableStateOf(false) }
    val bookStore = remember(context) { BookStore.get(context) }
    val localBookStates by bookStore.states.collectAsStateWithLifecycle()
    val rawBookStates = remember(serverView, localBookStates) { serverView.bookProgress(localBookStates) }
    val detailRevision by filterDb.detailsChanges.collectAsStateWithLifecycle()
    val overrides by produceState<List<StoredDetails>?>(null, filterDb, detailRevision) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                DetailsStore(filterDb).rows()
            } catch (_: android.database.sqlite.SQLiteException) {
                emptyList()
            }
        }
    }
    val classified = searchResult(podcastAudio, podcastFolders, podcastTrees, scannedBooks, folders) {
        val audio = podcastAudio ?: return@searchResult null
        classifyLocalPodcasts(audio, podcastFolders, book = { file ->
            scannedBooks?.contains(file.uri, file.path) == true || folders.any { it == file.tree || podcastTrees.covers(it, file.path) }
        }, treeMatch = { folder, file -> folder.value == file.tree || podcastTrees.covers(folder.value, file.path) })
    }
    val localPodcasts = classified.orEmpty()
    val externalKeys = remember(localPodcasts) { localPodcasts.flatMap { listOfNotNull(it.uri, it.path) }.toSet() }
    var readyLocalPodcasts by remember { mutableStateOf<List<LocalAudio>?>(null) }
    LaunchedEffect(classified, podcastAudio, waitingScan) {
        if (classified == null) return@LaunchedEffect
        try {
            podcasts.replaceExternal(kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                classified.map { it.episode }
            })
            readyLocalPodcasts = classified
            waitingVideos = YtdlnisSettings.waiting(context)
        } catch (e: android.database.sqlite.SQLiteException) {
            android.util.Log.w("PodcastFolders", "Could not load local episode progress", e)
        }
    }
    val subscriptions = podcastCatalog?.shows.orEmpty().filterNot { it.localOnly || it.serverName != null }
    val suggestions = searchResult(podcastAudio, localPodcasts, podcastFolders, subscriptions, scannedBooks, folders, podcastTrees) {
        podcastFolderSuggestions(podcastAudio.orEmpty(), localPodcasts, podcastFolders, subscriptions) { file ->
            scannedBooks?.contains(file.uri, file.path) == true || folders.any { it == file.tree || podcastTrees.covers(it, file.path) }
        }
    }.orEmpty()
    val merged = rememberMergedCatalog(scannedMusic, scannedBooks, folders, overrides, podcastFolders, podcastTrees, externalKeys, detailRevision)
    // Keyed on which books have progress (a stable set), not on every progress save while a book plays
    val startedBooks = remember(rawBookStates) { rawBookStates?.filterValues { it.partId != null || it.finished }?.keys.orEmpty() }
    val catalog = remember(serverView.rows, serverView.servers, serverView.downloaded, merged?.books, startedBooks) {
        serverView.bookCatalog(merged?.books)?.mergeDuplicates(startedBooks)
    }
    val bookStates = remember(catalog, rawBookStates) { catalog?.carryProgress(rawBookStates) ?: rawBookStates }
    val fullLibrary = if (granted) merged?.music else null
    val detailsFiles = merged?.files.orEmpty()
    SideEffect { DetailsFiles.current = detailsFiles }
    var detailsTarget by remember { mutableStateOf<DetailsTarget?>(null) }
    var showAppleCountry by rememberSaveable { mutableStateOf(false) }
    var appleCountry by remember { mutableStateOf(AppleSettings.country(context)) }
    var appleAuto by remember { mutableStateOf(AppleSettings.automatic(context)) }
    val appleProgress by AppleFill.progress.collectAsStateWithLifecycle()
    LaunchedEffect(context, granted, appleAuto) {
        AppleFill.read(context)
        if (granted && appleAuto) AppleFill.schedule(context, immediate = !AppleFill.progress.value.complete)
    }
    var hidden by remember { mutableStateOf(HiddenTracks.read(context)) }
    val localMusic = remember(fullLibrary, hidden) {
        fullLibrary?.let { all -> if (hidden.isEmpty()) all else Library(all.tracks.filter { it.id !in hidden }) }
    }
    var libraryError by remember { mutableStateOf(false) }
    val localMusicReady = localMusicReady(granted, fullLibrary != null, libraryError)
    val musicProjection = searchResult(serverView.music, serverView.servers, serverView.downloaded, serverView.initialized,
        localMusic, hidden, localMusicReady) {
        if (!serverView.initialized || !localMusicReady) null else {
            val remote = serverTracks(serverView).filter { it.id !in hidden }
            combineMusic(localMusic, remote) to remote
        }
    }
    val library = musicProjection?.first
    val remoteTracks = musicProjection?.second.orEmpty()
    val sourceLibrary = searchResult(musicSource, library, localMusic, remoteTracks) {
        when (val source = musicSource) {
            null -> library
            "device" -> localMusic ?: Library(emptyList())
            else -> Library(remoteTracks.filter { it.remoteMusic?.key?.server == source })
        }
    }
    var refresh by remember { mutableIntStateOf(0) }
    LaunchedEffect(granted, refresh, podcastFolders.folders, waitingScan) {
        try {
            podcastAudio = readPodcastAudio(context, granted, podcastFolders)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            android.util.Log.w("PodcastFolders", "Could not scan podcast folders", e)
        }
    }
    var reconnect by remember { mutableIntStateOf(0) }
    var controller by remember { mutableStateOf<MediaController?>(null) }
    var connectionError by remember { mutableStateOf(false) }
    var playback by remember { mutableStateOf<Playback?>(null) }
    var resumePoint by remember { mutableStateOf<ResumePoint?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        requested = true
        granted = it
    }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var bookPageId by rememberSaveable { mutableStateOf<String?>(null) }
    var coverBookId by rememberSaveable { mutableStateOf<String?>(null) }
    val pageBook = catalog?.book(bookPageId)
    // Series: seriesKey null is the list of every series; a book opened from a series returns to it
    var seriesKey by rememberSaveable { mutableStateOf<String?>(null) }
    var bookReturn by rememberSaveable { mutableStateOf(Screen.Library) }
    var seriesFromList by rememberSaveable { mutableStateOf(false) }
    val allSeries = remember(catalog, bookStates) { bookStates?.let { bookSeries(catalog?.books.orEmpty(), it) }.orEmpty() }
    val pageSeries = seriesKey?.let { key -> allSeries.firstOrNull { it.key == key } }
    var menuBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var optionsBookId by rememberSaveable { mutableStateOf<String?>(null) }
    var showChapters by rememberSaveable { mutableStateOf(false) }
    val chooseFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            try {
                folders = BookFolders.add(context, tree)
                refresh++
            } catch (_: SecurityException) {
                scope.launch { snackbar.showSnackbar("Couldn’t access that folder") }
            }
        }
    }
    var choosePodcastFolder by rememberSaveable { mutableStateOf(false) }
    var podcastTrack by remember { mutableStateOf<Track?>(null) }
    val podcastTreePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree ->
        if (tree != null) {
            try {
                podcastFolders = PodcastFolderStore.addTree(context, podcastFolders, tree)
            } catch (_: SecurityException) {
                scope.launch { snackbar.showSnackbar("Couldn’t access that folder") }
            }
        }
    }
    fun setPodcastFolders(value: PodcastFolders) { podcastFolders = PodcastFolderStore.write(context, value) }
    var menuTrack by remember { mutableStateOf<TrackTarget?>(null) }
    var menuCollection by remember { mutableStateOf<String?>(null) }
    var localPlaylists by remember { mutableStateOf<List<Playlist>>(emptyList()) }
    val playlists = remember(localPlaylists, serverView.musicPlaylists, serverView.servers) { localPlaylists + serverPlaylists(serverView) }
    val writingRemote = remember { mutableStateListOf<Long>() }
    var playlistsReady by remember { mutableStateOf(false) }
    LaunchedEffect(context) {
        localPlaylists = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaylistStore.load(context) }
        playlistsReady = true
    }
    var newPlaylistSheet by rememberSaveable { mutableStateOf(false) }
    var smartEditor by rememberSaveable { mutableStateOf<SmartEditorSession?>(null) }
    var editorReturn by rememberSaveable { mutableStateOf(Screen.Library) }
    var addingToPlaylist by remember { mutableStateOf<List<String>?>(null) }
    var naming by remember { mutableStateOf<NameRequest?>(null) }
    var exporting by remember { mutableStateOf<Playlist?>(null) }
    var exportingSmart by remember { mutableStateOf<List<SmartEntry>?>(null) }
    var importing by remember { mutableStateOf(false) }
    val pendingImport by MusicActivity.pendingImport.collectAsStateWithLifecycle()
    var ratingTrack by rememberSaveable { mutableStateOf<String?>(null) }
    var infoTrack by remember { mutableStateOf<Track?>(null) }
    var deleting by remember { mutableStateOf<Track?>(null) }
    val deleteRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val gone = deleting
        deleting = null
        if (result.resultCode == android.app.Activity.RESULT_OK && gone != null) {
            controller?.let { p ->
                for (i in p.mediaItemCount - 1 downTo 0) if (p.getMediaItemAt(i).mediaId == gone.id) p.removeMediaItem(i)
            }
            if (gone.id in hidden) {
                hidden = hidden - gone.id
                HiddenTracks.write(context, hidden)
            }
            scannedMusic = scannedMusic?.let { all -> Library(all.tracks.filter { it.id != gone.id }) }
            scope.launch { snackbar.showSnackbar("Deleted “${gone.title}”") }
        }
    }

    LaunchedEffect(interactive) {
        if (interactive) granted = context.hasAudioAccess()
    }
    LaunchedEffect(foreground, granted, refresh) {
        if (!granted) scannedMusic = null
        if (foreground && granted) {
            libraryError = false
            try {
                if (refresh > 0) ArtworkCache.clear()
                scannedMusic = readMusic(context, podcastFolders = null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                granted = context.hasAudioAccess()
                libraryError = granted
            } catch (e: IllegalStateException) {
                libraryError = true
            }
        }
    }
    LaunchedEffect(foreground, granted, folders, refresh, allFiles) {
        if (foreground) {
            bookScanError = false
            try {
                scannedBooks = readBooks(context, granted, folders)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                bookScanError = true
            } catch (_: SecurityException) {
                bookScanError = true
            }
        }
    }
    DisposableEffect(context, foreground, reconnect) {
        if (!foreground) {
            onDispose { }
        } else {
            connectionError = false
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val future = MediaController.Builder(context, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(disconnected: MediaController) {
                        if (controller === disconnected) {
                            controller = null
                            connectionError = true
                        }
                    }
                })
                .buildAsync()
            val playerListener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    playback = player.snapshot()
                }
            }
            var disposed = false
            future.addListener({
                if (disposed) return@addListener
                try {
                    val connected = future.get()
                    connected.addListener(playerListener)
                    controller = connected
                    playback = connected.snapshot()
                    resumePoint = null
                    if (connected.currentMediaItem == null) scope.launch {
                        val point = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ResumePoint.read(context) }
                        if (controller === connected && connected.currentMediaItem == null) resumePoint = point
                    }
                } catch (e: java.util.concurrent.ExecutionException) {
                    connectionError = true
                } catch (_: java.util.concurrent.CancellationException) {
                    // The screen closed before the connection completed.
                }
            }, context.mainExecutor)
            onDispose {
                disposed = true
                controller?.removeListener(playerListener)
                controller = null
                MediaController.releaseFuture(future)
            }
        }
    }

    val tracks = library?.tracks.orEmpty()
    val livePlayback = playback?.takeIf { it.id != null && (granted || it.isSpoken || MusicKey.from(it.id) != null) }
    val saved = resumePoint
    val resumeTrack = remember(granted, library, saved) {
        if (saved != null && saved.mixed == null && saved.spoken == null) library?.track(saved.trackId) else null
    }
    val current = livePlayback ?: if (resumeTrack != null && saved != null) {
        Playback(
            id = resumeTrack.id, title = resumeTrack.title, artist = resumeTrack.artist, album = resumeTrack.album,
            playRequested = false, moving = false, duration = resumeTrack.duration,
            position = saved.positionFor(resumeTrack), seekable = false,
            next = false, previous = false, failed = false, cover = resumeTrack.coverUri,
        )
    } else null
    val currentBook = remember(catalog, current?.bookId) {
        catalog?.book(current?.bookId)
    }
    val currentBookId = current?.bookId
    val currentEpisode = current?.episodeId?.let { podcastCatalog?.episode(it) }
    val playbackDuration = current?.duration?.takeIf { it > 0 }
    val skippedSponsors = sponsorDisplay.skipped.takeIf { sponsorDisplay.mediaId == current?.id }.orEmpty()
    val playbackChapters = remember(currentBook, currentEpisode?.chapters, playbackDuration, sponsorDisplay.chapters, sponsorDisplay.mediaId, current?.id) {
        currentBook?.chapters ?: if (currentEpisode != null) {
            normalizeEpisodeChapters(currentEpisode.chapters, playbackDuration, ordered = true)
        } else sponsorDisplay.chapters.takeIf { sponsorDisplay.mediaId == current?.id }.orEmpty()
    }
    val currentChapters = remember(playbackChapters, skippedSponsors) { withSponsorChapters(playbackChapters, skippedSponsors) }
    val currentTrack = remember(library, fullLibrary, serverView, current?.id) {
        current?.id?.let { id -> library?.track(id) ?: fullLibrary?.track(id) ?: abs.musicTrack(id) }
    }
    val player = controller
    val view = LocalView.current
    val queueSources = remember(library, catalog, podcastCatalog, bookStates, serverView.music, serverView.servers,
        serverView.downloaded, fullLibrary) {
        QueueSources(library, catalog, podcastCatalog, bookStates) { id ->
            fullLibrary?.track(id) ?: abs.musicTrack(id)
        }
    }
    val mixed = saved?.mixed
    LaunchedEffect(player, mixed, queueSources, libraryError, bookScanError, granted, readyLocalPodcasts, classified, serverView.initialized) {
        val active = player ?: return@LaunchedEffect
        val snapshot = mixed ?: return@LaunchedEffect
        if (active.mediaItemCount != 0 || !serverView.initialized) return@LaunchedEffect
        val kinds = snapshot.items.map { it.owner.kind }.toSet()
        if (MediaKind.Music in kinds && (library == null || granted && fullLibrary == null) ||
            MediaKind.Book in kinds && !bookScanError && (catalog == null || bookStates == null) ||
            MediaKind.Podcast in kinds && (podcastCatalog == null ||
                (snapshot.items.any { it.owner.kind == MediaKind.Podcast && it.owner.id.startsWith("-") } ||
                    podcastFolders.folders.isNotEmpty()) && (classified == null || readyLocalPodcasts != classified))
        ) return@LaunchedEffect
        val restored = snapshot.items.mapIndexedNotNull { index, ref -> queueSources.resolve(ref)?.let { index to it } }
        val index = restored.indexOfFirst { it.first >= snapshot.current }.takeIf { it >= 0 } ?: restored.lastIndex
        if (index < 0) {
            resumePoint = saved.copy(mixed = null)
            return@LaunchedEffect
        }
        val original = restored[index].first
        val position = if (original == snapshot.current) snapshot.position else restored[index].second.queuedStart
        val indices = restored.mapIndexed { i, (old, _) -> old to i }.toMap()
        active.sendCustomCommand(PlaybackService.RESTORE_QUEUE, Bundle().apply {
            putBinder(PlaybackService.QUEUE_ITEMS_BINDER, BundleListRetriever(restored.map { it.second.toBundleIncludeLocalConfiguration() }))
            putInt(PlaybackService.START_INDEX, index)
            putLong(PlaybackService.START_POSITION, position)
            putInt(PlaybackService.QUEUE_REPEAT, snapshot.repeat)
            snapshot.shuffle?.let { putIntArray(PlaybackService.QUEUE_SHUFFLE, it.mapNotNull(indices::get).toIntArray()) }
        })
        resumePoint = null
    }

    // The book or episode played on its own last comes back paused where its store says it stopped,
    // whether it is a local file or an Audiobookshelf stream (ABS books and episodes join the catalogs from the cached server index).
    val spokenResume = saved?.spoken
    LaunchedEffect(player, spokenResume, catalog, bookStates, podcastCatalog, bookScanError, serverView.initialized) {
        val active = player ?: return@LaunchedEffect
        val owner = spokenResume ?: return@LaunchedEffect
        if (active.mediaItemCount != 0 || !serverView.initialized) return@LaunchedEffect
        val restore: Triple<List<MediaItem>, Int, Long>? = when (owner.kind) {
            MediaKind.Book -> {
                if (!bookScanError && (catalog == null || bookStates == null)) return@LaunchedEffect
                catalog?.book(owner.id)?.let { book ->
                    val state = bookStates?.get(book.id) ?: BookState()
                    val (index, offset) = if (state.finished) 0 to 0L else book.resume(state)
                    Triple(book.items(), index, offset)
                }
            }
            MediaKind.Podcast -> {
                val podcasts = podcastCatalog ?: return@LaunchedEffect
                val episode = owner.id.toLongOrNull()?.let { podcasts.episode(it) }
                val show = episode?.let { podcasts.show(it.showId) }
                if (episode == null || show == null) null else Triple(listOf(episode.mediaItem(show)), 0, episode.resumeOffset)
            }
            MediaKind.Music -> null
        }
        if (restore == null || restore.second !in restore.first.indices) {
            resumePoint = saved.copy(spoken = null)
            return@LaunchedEffect
        }
        active.sendCustomCommand(PlaybackService.RESTORE_QUEUE, Bundle().apply {
            putBinder(PlaybackService.QUEUE_ITEMS_BINDER, BundleListRetriever(restore.first.map { it.toBundleIncludeLocalConfiguration() }))
            putInt(PlaybackService.START_INDEX, restore.second)
            putLong(PlaybackService.START_POSITION, restore.third.coerceAtLeast(0))
        })
        resumePoint = null
    }

    fun canonicalQueueOwner(owner: QueueOwner): QueueOwner {
        if (owner.kind != MediaKind.Podcast) return owner
        val id = owner.id.toLongOrNull() ?: return owner
        return owner.copy(id = (podcastCatalog?.episode(id)?.id ?: id).toString())
    }

    val currentOwner = player?.currentMediaItem?.queueOwner?.let(::canonicalQueueOwner)

    fun playMixedPlaylist(items: List<MediaItem>, index: Int, shuffle: Boolean = false) {
        val active = controller ?: return
        val item = items.getOrNull(index) ?: return
        active.setMediaItems(items, index, item.queuedStart)
        active.shuffleModeEnabled = shuffle
        active.prepare()
        active.play()
    }

    fun playQueue(queue: List<Track>, index: Int, position: Long = 0, shuffle: Boolean? = null) {
        val activePlayer = controller ?: return
        if (queue.isEmpty()) return
        focusManager.clearFocus()
        activePlayer.setMediaItems(queue.map(Track::mediaItem), index, position)
        if (shuffle != null) activePlayer.shuffleModeEnabled = shuffle
        activePlayer.prepare()
        activePlayer.play()
    }

    fun shuffleAll(queue: List<Track>) {
        if (queue.isNotEmpty()) playQueue(queue, queue.indices.random(), shuffle = true)
    }

    fun open(target: Screen) {
        if (screen == Screen.Library || screen == Screen.Search || screen == Screen.Collection || screen == Screen.Book || screen == Screen.Series || screen == Screen.PodcastShow || screen == Screen.PodcastEpisode) under = screen
        screen = target
    }

    fun playBook(book: Audiobook, startOver: Boolean = false, chapter: Chapter? = null) {
        val activePlayer = controller ?: return
        val state = bookStates?.get(book.id) ?: BookState()
        if (startOver && book.serverKey != null) scope.launch { abs.mark(book.serverKey, false) }
        val reset = startOver || state.finished
        if (chapter != null && activePlayer.currentMediaItem?.bookId == book.id) {
            val index = activePlayer.indexOfBookPart(book, chapter.part)
            if (index != null && activePlayer.playerError == null) {
                activePlayer.seekTo(index, chapter.start)
                activePlayer.play()
                open(Screen.NowPlaying)
                return
            }
        }
        if (chapter == null && !reset && activePlayer.currentMediaItem?.bookId == book.id &&
            activePlayer.playbackState != Player.STATE_ENDED && activePlayer.playerError == null
        ) {
            activePlayer.play()
            open(Screen.NowPlaying)
            return
        }
        val (index, offset) = chapter?.let { it.part to it.start } ?: if (reset) 0 to 0L else book.resume(state)
        val result = activePlayer.sendCustomCommand(
            PlaybackService.PLAY_BOOK,
            Bundle().apply {
                putParcelableArrayList(PlaybackService.ENQUEUE_ITEMS, ArrayList(book.items().map { it.toBundleIncludeLocalConfiguration() }))
                putInt(PlaybackService.START_INDEX, index)
                putLong(PlaybackService.START_POSITION, offset)
                putInt(PlaybackService.SPEED_STEP, state.speedStep)
                putBoolean(PlaybackService.SKIP_SILENCE, state.skipSilence)
            },
        )
        result.addListener({
            if (runCatching { result.get().resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS }.getOrDefault(false)) {
                open(Screen.NowPlaying)
            } else {
                scope.launch { snackbar.showSnackbar("Couldn’t start the audiobook") }
            }
        }, context.mainExecutor)
    }

    fun playEpisode(episode: PodcastEpisode, force: Boolean = false, chapter: Chapter? = null) {
        val activePlayer = controller ?: return
        val show = podcastCatalog?.show(episode.showId) ?: return
        val playingId = activePlayer.currentMediaItem?.episodeId?.let { podcastCatalog?.episode(it)?.id ?: it }
        if (!force && playingId == episode.id &&
            activePlayer.playbackState != Player.STATE_ENDED && activePlayer.playerError == null
        ) {
            val playing = activePlayer.currentMediaItem ?: return
            if (episode.localUri != null && playing.localConfiguration?.uri?.toString() != episode.localUri) {
                val index = activePlayer.currentMediaItemIndex
                val offset = chapter?.start ?: activePlayer.currentPosition
                activePlayer.replaceMediaItem(index, playing.buildUpon().setUri(episode.localUri).build())
                activePlayer.seekTo(index, offset)
                activePlayer.prepare()
            } else if (chapter != null) activePlayer.seekTo(activePlayer.currentMediaItemIndex, chapter.start)
            activePlayer.play()
            open(Screen.NowPlaying)
            return
        }
        val item = episode.mediaItem(show)
        val position = chapter?.start ?: if (episode.state == EpisodeState.Played) 0L else episode.position
        val result = activePlayer.sendCustomCommand(PlaybackService.PLAY_EPISODE, Bundle().apply {
            putParcelableArrayList(PlaybackService.ENQUEUE_ITEMS, arrayListOf(item.toBundleIncludeLocalConfiguration()))
            putLong(PlaybackService.START_POSITION, position)
            putInt(PlaybackService.SPEED_STEP, show.settings.speedStep)
            putBoolean(PlaybackService.SKIP_SILENCE, show.settings.skipSilence)
        })
        result.addListener({
            if (runCatching { result.get().resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS }.getOrDefault(false)) {
                open(Screen.NowPlaying)
            } else {
                scope.launch { snackbar.showSnackbar("Couldn’t start the episode") }
            }
        }, context.mainExecutor)
    }

    fun playSmart(items: List<SmartEntry>, selection: Int? = null) {
        val selected = selection?.let(items::getOrNull)
        if (selected is SmartEntry.Book) {
            playBook(selected.book)
            return
        }
        val audio = items.filterNot { it is SmartEntry.Book }
        if (audio.isEmpty()) {
            (items.firstOrNull() as? SmartEntry.Book)?.let { playBook(it.book) }
            return
        }
        val active = controller ?: return
        val index = if (selected == null) 0 else audio.indexOf(selected).coerceAtLeast(0)
        val episode = audio[index] as? SmartEntry.Episode
        val position = episode?.episode?.takeUnless { it.state == EpisodeState.Played }?.position ?: 0L
        focusManager.clearFocus()
        active.setMediaItems(audio.mapNotNull(SmartEntry::queueItem), index, position)
        active.prepare()
        active.play()
    }

    fun openSmartEditor(playlist: Playlist? = null, filters: FilterRuleSet? = null, sort: SmartSort = SmartSort()) {
        if (!playlistsReady) return
        editorReturn = if (screen in setOf(Screen.Collection, Screen.Search)) screen else Screen.Library
        smartEditor = SmartEditorSession.open(playlist, filters, sort)
        screen = Screen.SmartEditor
    }

    fun togglePlayback() {
        val activePlayer = controller ?: return
        when {
            activePlayer.currentMediaItem == null -> {
                if (saved == null) return
                // The queue as it was (songs since deleted or hidden drop out), else the whole library
                val queue = saved.queue.mapNotNull { library?.track(it) }.takeIf { q -> q.any { it.id == saved.trackId } } ?: tracks
                val index = queue.indexOfFirst { it.id == saved.trackId }
                if (index >= 0) playQueue(queue, index, saved.positionFor(queue[index]))
            }
            current?.mixedQueue == true && activePlayer.playbackState == Player.STATE_ENDED -> {
                activePlayer.seekToDefaultPosition(activePlayer.currentTimeline.getFirstWindowIndex(activePlayer.shuffleModeEnabled))
                activePlayer.play()
            }
            currentBook != null && (activePlayer.playbackState == Player.STATE_ENDED ||
                (current?.mixedQueue != true && bookStates?.get(currentBook.id)?.finished == true)) -> playBook(currentBook, startOver = true)
            activePlayer.currentMediaItem?.smartQueue == true && activePlayer.playbackState == Player.STATE_ENDED -> {
                activePlayer.seekToDefaultPosition(0)
                activePlayer.play()
            }
            currentEpisode != null && activePlayer.playbackState == Player.STATE_ENDED ->
                playEpisode(currentEpisode.copy(state = EpisodeState.Played), force = true)
            currentEpisode?.localUri != null && activePlayer.playerError != null -> {
                if (current?.mixedQueue == true) {
                    val item = activePlayer.currentMediaItem ?: return
                    val index = activePlayer.currentMediaItemIndex
                    activePlayer.replaceMediaItem(index, item.buildUpon().setUri(currentEpisode.audioUrl).build())
                    activePlayer.prepare()
                    activePlayer.play()
                } else playEpisode(currentEpisode.copy(localUri = null), force = true)
            }
            activePlayer.playerError != null -> {
                activePlayer.prepare()
                activePlayer.play()
            }
            activePlayer.playbackState == Player.STATE_ENDED -> {
                activePlayer.seekToDefaultPosition()
                activePlayer.play()
            }
            activePlayer.playWhenReady -> activePlayer.pause()
            else -> activePlayer.play()
        }
    }

    fun tell(message: String, action: String? = null, undo: (() -> Unit)? = null) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(
                message, actionLabel = action, duration = if (action != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) undo?.invoke()
        }
    }

    LaunchedEffect(foreground, refresh, serversChanged) {
        if (foreground) {
            val names = abs.refresh(forceMusic = refresh > 0)
            if (names.isNotEmpty()) tell("Updated from ${names.joinToString()}")
        }
    }
    fun downloadServerItem(key: AbsKey) {
        scope.launch {
            try {
                if (key in serverView.downloaded) {
                    abs.removeDownload(key)
                    tell("Removed download")
                } else {
                    abs.download(key)
                    tell("Downloaded")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t download from Audiobookshelf")
            }
        }
    }

    var seenSponsorNotice by remember { mutableStateOf<SponsorNotice?>(null) }
    LaunchedEffect(screen, sponsorDisplay.notice) {
        val notice = sponsorDisplay.notice ?: return@LaunchedEffect
        if (screen != Screen.NowPlaying || seenSponsorNotice == notice) return@LaunchedEffect
        seenSponsorNotice = notice
        val label = notice.segment.category.label.lowercase(java.util.Locale.ROOT)
        val length = elapsedTime(notice.segment.end - notice.segment.start)
        if (snackbar.showSnackbar("Skipped $label ($length)", "Unskip", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
            PlaybackService.running?.unskipSponsor(notice.token)
        }
    }

    fun sendToYtdlnis(episode: Long, video: YouTubeVideo) {
        try {
            context.startActivity(ytdlnisRequest(video.id).intent())
            YtdlnisSettings.sent(context, episode, video)
            waitingVideos = YtdlnisSettings.waiting(context)
            if (!ytdlnisPrefs.getBoolean("noticeSeen", false)) showYtdlnisNotice = true
            tell("Sent to ytdlnis")
        } catch (_: android.content.ActivityNotFoundException) {
            tell("Couldn’t open ytdlnis")
        } catch (_: SecurityException) {
            tell("Couldn’t open ytdlnis")
        }
    }

    fun enqueueSpoken(items: List<MediaItem>, offset: Long, speed: Int, silence: Boolean, next: Boolean, move: Boolean) {
        if (player == null) {
            tell("Couldn’t connect to playback", "Reconnect") { reconnect++ }
            return
        }
        val active = player
        if (items.isEmpty()) return
        val batch = java.util.UUID.randomUUID().toString()
        val result = active.sendCustomCommand(PlaybackService.ENQUEUE, Bundle().apply {
            putBinder(PlaybackService.QUEUE_ITEMS_BINDER, BundleListRetriever(items.map { it.toBundleIncludeLocalConfiguration() }))
            putString(PlaybackService.QUEUE_BATCH, batch)
            putBoolean(PlaybackService.ENQUEUE_NEXT, next)
            putBoolean(PlaybackService.MOVE_QUEUED, move)
            putLong(PlaybackService.START_POSITION, offset)
            putInt(PlaybackService.SPEED_STEP, speed)
            putBoolean(PlaybackService.SKIP_SILENCE, silence)
        })
        result.addListener({
            val response = runCatching { result.get() }.getOrNull()
            if (response?.extras?.getBoolean(PlaybackService.ALREADY_QUEUED) == true) {
                tell("Already in the queue", "Queue options") {
                    val owner = items.first().queueOwner
                    if (owner.kind == MediaKind.Book) queueBookId = owner.id else menuEpisodeId = owner.id.toLongOrNull()
                }
                return@addListener
            }
            when (response?.resultCode) {
                androidx.media3.session.SessionResult.RESULT_SUCCESS -> {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    tell(if (next) "Playing next" else "Added to queue", "Undo") {
                        player.sendCustomCommand(PlaybackService.UNDO_ENQUEUE, Bundle().apply {
                            putString(PlaybackService.QUEUE_BATCH, batch)
                        })
                    }
                }
                else -> tell("Couldn’t update the queue")
            }
        }, context.mainExecutor)
    }



    fun revertDetails(target: DetailsTarget) {
        scope.launch {
            try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    DetailsStore(filterDb).apply(target.sources, detailsFiles, null)
                }
                tell("Restored file details")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t restore file details")
            }
        }
    }

    val audioSaves = remember(context) { AudioFileSaves.get(context) }
    val audioSaveStatus by audioSaves.status.collectAsStateWithLifecycle()
    var fileRequest by rememberSaveable { mutableStateOf<String?>(null) }
    var savingFiles by remember { mutableStateOf(false) }
    var attemptedRecovery by remember { mutableStateOf(false) }
    var bookWrites by remember { mutableStateOf(bookWritePermissions(context)) }

    suspend fun runFileSave(request: AudioSaveRequest) {
        savingFiles = true
        var stopped: Player? = null
        var stoppedId: String? = null
        try {
            val active = controller
            val currentId = active?.currentMediaItem?.mediaId
            val activePart = currentBook?.parts?.firstOrNull { it.id == currentId }
            val touchesPlayback = when (request.action) {
                AudioSaveAction.Save -> request.targets.any {
                    it.fingerprint.id == currentId || it.fingerprint.id == activePart?.mediaId ||
                        (activePart?.path != null && it.fingerprint.path == activePart.path)
                }
                AudioSaveAction.Undo -> currentId in audioSaveStatus.undoIds ||
                    activePart?.mediaId in audioSaveStatus.undoIds || activePart?.path in audioSaveStatus.undoIds
                AudioSaveAction.Recover -> currentId != null
            }
            if (touchesPlayback) {
                active?.pause()
                active?.stop()
                stopped = active
                stoppedId = currentId
                // Stop is delivered asynchronously to the service. Do not replace an open audio source.
                kotlinx.coroutines.withTimeout(3_000) {
                    while (active != null && active.playbackState != Player.STATE_IDLE) delay(20)
                }
            }
            val count = audioSaves.perform(request)
            refresh++
            when (request.action) {
                AudioSaveAction.Save -> tell(if (count == 1) "Saved details to file" else "Saved details to $count files")
                AudioSaveAction.Undo -> tell("Restored the original file copies")
                AudioSaveAction.Recover -> if (count > 0) tell("Recovered the interrupted save")
            }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            tell("Couldn’t stop playback. Try saving again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            tell(e.message ?: "Couldn’t save details to file")
        } finally {
            val player = stopped
            if (player != null && player === controller && player.currentMediaItem?.mediaId == stoppedId &&
                player.playbackState == Player.STATE_IDLE
            ) player.prepare()
            savingFiles = false
        }
    }

    val fileAccess = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pending = fileRequest
        fileRequest = null
        if (pending != null && result.resultCode == android.app.Activity.RESULT_OK) {
            scope.launch { runFileSave(AudioSaveRequest.decode(pending)) }
        } else if (pending != null) {
            tell("File access wasn’t granted")
        }
    }
    fun requestFileSave(request: AudioSaveRequest) {
        if (savingFiles || fileRequest != null) return
        savingFiles = true
        scope.launch {
            try {
                val uris = audioSaves.requestUris(request)
                require(uris.size <= 2_000) { "Save up to 2,000 files per batch." }
                if (uris.isEmpty() || (request.action == AudioSaveAction.Recover || allFiles) && audioSaves.hasWriteAccess(uris)) {
                    runFileSave(request)
                } else {
                    val permission = android.provider.MediaStore.createWriteRequest(context.contentResolver, uris)
                    fileRequest = request.encode()
                    fileAccess.launch(androidx.activity.result.IntentSenderRequest.Builder(permission.intentSender).build())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fileRequest = null
                tell(e.message ?: "Couldn’t request file access")
            } finally {
                savingFiles = false
            }
        }
    }
    LaunchedEffect(foreground, granted) {
        if (foreground) {
            try {
                audioSaves.inspect()
                if (granted && !attemptedRecovery && audioSaves.status.value.needsRecovery && fileRequest == null) {
                    attemptedRecovery = true
                    requestFileSave(AudioSaveRequest(AudioSaveAction.Recover))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t check the file recovery copies")
            }
        }
    }

    fun reportRefresh(failures: Int) {
        if (failures > 0) tell(if (failures == 1) "Couldn’t refresh one podcast" else "Couldn’t refresh $failures podcasts")
    }

    fun refreshPodcasts() {
        scope.launch {
            try {
                reportRefresh(podcasts.refresh())
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t refresh podcasts")
            }
        }
    }

    LaunchedEffect(foreground, podcasts) {
        if (foreground) {
            try {
                // Opening the app only makes requests when the saved library contains subscriptions.
                val failed = podcasts.open()
                if (section == LibrarySection.Podcasts || screen == Screen.PodcastShow) reportRefresh(failed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (section == LibrarySection.Podcasts) tell("Couldn’t load podcasts")
            }
        }
    }

    fun openPodcastEpisode(episode: PodcastEpisode) {
        episodeReturn = if (screen == Screen.PodcastShow) Screen.PodcastShow else Screen.Library
        pageEpisodeId = episode.id
        section = LibrarySection.Podcasts
        screen = Screen.PodcastEpisode
    }

    fun openPodcastShow(id: Long) {
        podcastShowName = podcastCatalog?.show(id)?.title
        podcastShowId = id
        section = LibrarySection.Podcasts
        screen = Screen.PodcastShow
    }

    suspend fun episodeCommand(command: androidx.media3.session.SessionCommand, id: Long, state: EpisodeState? = null): Boolean {
        val active = controller ?: return false
        val future = active.sendCustomCommand(command, Bundle().apply {
            putLong(PlaybackService.EPISODE_ID, id)
            state?.let { putInt(PlaybackService.STATE, it.ordinal) }
        })
        return suspendCancellableCoroutine { continuation ->
            future.addListener({
                val success = runCatching { future.get().resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS }
                    .getOrDefault(false)
                continuation.resume(success)
            }, context.mainExecutor)
        }
    }

    val importOpmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !importOpmlRunning) scope.launch {
            importOpmlRunning = true
            try {
                val imports = loadOpml(context.contentResolver, uri)
                if (imports.isEmpty()) {
                    tell("This OPML file has no podcast feeds")
                } else {
                    var added = 0
                    var failed = 0
                    for (entry in imports) {
                        try {
                            if (podcasts.subscribe(entry.url)) added++
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            failed++
                        }
                    }
                    tell(when {
                        failed > 0 -> "Subscribed to $added · $failed feeds unavailable"
                        added == 0 -> "You’re already subscribed to these feeds"
                        added == 1 -> "Subscribed to 1 show"
                        else -> "Subscribed to $added shows"
                    })
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t read the OPML file")
            } finally {
                importOpmlRunning = false
            }
        }
    }
    val exportOpmlPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/xml")) { uri ->
        if (uri != null) scope.launch {
            try {
                exportOpml(context.contentResolver, uri, subscriptions)
                tell("Exported podcast subscriptions")
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t export subscriptions")
            }
        }
    }

    /** Adds songs after the current one or at the end of the queue; [what] names them in the confirmation. */
    fun enqueue(songs: List<Track>, next: Boolean, what: String) {
        val activePlayer = controller ?: return
        if (songs.isEmpty()) return
        val playing = activePlayer.currentMediaItem != null
        // toBundle() leaves out the song's address (LocalConfiguration): the service would get items it can't play
        val result = activePlayer.sendCustomCommand(
            PlaybackService.ENQUEUE,
            Bundle().apply {
                putParcelableArrayList(
                    PlaybackService.ENQUEUE_ITEMS,
                    ArrayList(songs.map { it.mediaItem().toBundleIncludeLocalConfiguration() }),
                )
                putBoolean(PlaybackService.ENQUEUE_NEXT, next)
            },
        )
        result.addListener({
            val ok = try {
                result.get().resultCode == androidx.media3.session.SessionResult.RESULT_SUCCESS
            } catch (_: Exception) {
                false
            }
            tell(when {
                !ok -> "Couldn’t add $what to the queue"
                !playing -> "Playing $what"
                next -> "$what ${if (songs.size == 1) "plays" else "play"} next"
                else -> "Added $what to the queue"
            })
        }, context.mainExecutor)
    }

    fun setHidden(ids: Collection<String>, hide: Boolean) {
        hidden = if (hide) hidden + ids else hidden - ids.toSet()
        HiddenTracks.write(context, hidden)
    }

    fun hide(songs: List<Track>, what: String) {
        val ids = songs.map { it.id }
        setHidden(ids, true)
        tell("Hid $what", "Undo") { setHidden(ids, false) }
    }

    fun downloadMusic(keys: List<MusicKey>) {
        if (keys.isEmpty()) return
        scope.launch {
            try {
                for (key in keys.distinct()) abs.download(key.storage)
                tell(if (keys.size == 1) "Downloaded" else "Downloaded ${songCount(keys.distinct().size)}")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { tell("Couldn’t complete the download") }
        }
    }

    fun remoteId(id: String, server: String): String? = MusicKey.from(id)?.takeIf { it.server == server }?.id
        ?: library?.track(id)?.alsoOn?.firstOrNull { it.key.server == server }?.key?.id

    fun startRadio(seed: MusicKey, kind: RadioSeed = RadioSeed.Song) {
        scope.launch {
            try {
                val server = abs.server(seed.server) ?: return@launch
                val items = abs.radio(seed, kind).map { row -> row.toTrack(server, MusicKey(server.id, row.id).storage in serverView.downloaded) }
                if (items.isEmpty()) tell("No similar songs found") else playQueue(items, 0, shuffle = false)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { tell("This server couldn’t start radio") }
        }
    }

    fun setFavourite(track: Track, source: MusicSource) {
        scope.launch {
            try {
                abs.favourite(source.key, !source.row.favourite)
                tell(if (source.row.favourite) "Removed from favourites" else "Added to favourites")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { tell("Couldn’t update “${track.title}”") }
        }
    }

    fun savePlaylists(updated: List<Playlist>) {
        val local = updated.filter { it.remote == null }
        localPlaylists = local
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                PlaylistStore.save(context, local)
            } catch (_: java.io.IOException) {
                tell("Couldn’t save playlists")
            }
        }
    }

    fun updatePlaylist(id: Long, change: (Playlist) -> Playlist) {
        val previous = playlists.firstOrNull { it.id == id } ?: return
        val ref = previous.remote
        if (ref == null) {
            savePlaylists(playlists.map { if (it.id == id) change(it) else it })
            return
        }
        if (id in writingRemote) {
            tell("Wait for the current playlist change to finish, then try again")
            return
        }
        val next = change(previous)
        val from = previous.trackIds.mapNotNull { remoteId(it, ref.server) }
        val to = next.trackIds.mapNotNull { remoteId(it, ref.server) }
        if (from.size != previous.trackIds.size || to.size != next.trackIds.size) {
            tell("Choose songs available on ${previous.sourceName}")
            return
        }
        writingRemote.add(id)
        scope.launch {
            try {
                abs.saveMusicPlaylist(ref, from, to, next.name, previous.name != next.name)
                tell("Updated “${next.name}”")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { tell("Couldn’t update the server playlist") }
            finally { writingRemote.remove(id) }
        }
    }

    fun addToPlaylist(playlist: Playlist, ids: List<String>) {
        if (playlist.smart != null) return
        updatePlaylist(playlist.id) { it.copy(trackIds = it.trackIds + ids) }
        if (playlist.remote == null) {
            val count = if (ids.any(::isSpokenPlaylistId)) itemCount(ids.size) else songCount(ids.size)
            tell("Added $count to “${playlist.name}”")
        }
    }

    fun createPlaylist(name: String, ids: List<String>): Playlist {
        val created = Playlist(PlaylistStore.newId(playlists), name, ids)
        savePlaylists(playlists + created)
        return created
    }

    var deletingRemote by remember { mutableStateOf<Playlist?>(null) }

    fun deletePlaylist(playlist: Playlist, confirmed: Boolean = false) {
        val remote = playlist.remote
        if (remote != null) {
            if (!confirmed) {
                deletingRemote = playlist
                return
            }
            scope.launch {
                try {
                    abs.deleteMusicPlaylist(remote)
                    if (collectionKey == playlist.key) screen = Screen.Library
                    tell("Deleted “${playlist.name}”")
                } catch (e: CancellationException) { throw e }
                catch (_: Exception) { tell("Couldn’t delete the server playlist") }
            }
            return
        }
        val before = playlists
        savePlaylists(playlists.filter { it.id != playlist.id })
        if (collectionKey == playlist.key && screen == Screen.Collection) screen = Screen.Library
        tell("Deleted playlist “${playlist.name}”", "Undo") {
            if (playlists.none { it.id == playlist.id || (playlist.builtin != null && it.builtin == playlist.builtin) }) {
                val index = before.indexOf(playlist).coerceIn(0, playlists.size)
                savePlaylists(playlists.toMutableList().apply { add(index, playlist) })
            }
        }
    }

    fun removeFromPlaylist(playlist: Playlist, position: Int) {
        val ids = playlist.trackIds
        if (position !in ids.indices) return
        val removed = ids[position]
        updatePlaylist(playlist.id) { it.copy(trackIds = ids.toMutableList().apply { removeAt(position) }) }
        if (playlist.remote != null) return
        tell("Removed from “${playlist.name}”", "Undo") {
            updatePlaylist(playlist.id) { p -> p.copy(trackIds = p.trackIds.toMutableList().apply { add(position.coerceAtMost(size), removed) }) }
        }
    }

    fun delete(track: Track) {
        deleting = track
        val request = android.provider.MediaStore.createDeleteRequest(context.contentResolver, listOf(track.uri))
        deleteRequest.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
    }

    fun setSleep(minutes: Int) {
        controller?.sendCustomCommand(
            PlaybackService.SLEEP, Bundle().apply { putInt(PlaybackService.SLEEP_MINUTES, minutes) }
        )
    }

    fun openAllFilesAccess() {
        val app = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:${context.packageName}"))
        runCatching { context.startActivity(app) }.onFailure { context.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
    }

    fun openAppSettings() {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }

    fun openCollection(key: String) {
        collectionKey = key
        screen = Screen.Collection
    }

    val genres = searchResult(sourceLibrary) { musicGenres(sourceLibrary?.tracks.orEmpty()) }
    val collectionGenre = genres?.firstOrNull { it.key == collectionKey }
    val collectionAlbum = collectionKey?.let { sourceLibrary?.album(it) ?: library?.album(it) }
    val collectionArtist = collectionKey?.let { sourceLibrary?.artist(it) ?: library?.artist(it) }
    val collectionPlaylist = collectionKey?.let { k -> playlists.firstOrNull { it.key == k } }
    val visibleSmart = screen == Screen.Search || screen == Screen.Library && section == LibrarySection.Playlists ||
        screen == Screen.Collection && collectionPlaylist?.smart != null
    val smartDefinitions = remember(playlists) { playlists.filter { it.smart != null } }
    val needsSmart = visibleSmart && smartDefinitions.isNotEmpty()
    val textNeedsHistory = screen == Screen.Library && when (section) {
        LibrarySection.Music -> musicSearch.criteria.usesHistory
        LibrarySection.Playlists -> playlistSearch.criteria.usesHistory
        else -> false
    }
    val filterStats = if (screen == Screen.Search || needsSmart || textNeedsHistory || screen == Screen.SmartEditor || showSmartTemplates ||
        (screen == Screen.Library && section == LibrarySection.Music) || collectionGenre != null) {
        val revision by filterDb.filterChanges.collectAsStateWithLifecycle()
        rememberFilterStats(filterDb, revision, library)
    } else emptyMap()
    val editorBooks = catalog?.books.orEmpty()
    val editorStates = bookStates.orEmpty()
    val editorValues = if (screen == Screen.SmartEditor) {
        searchResult(library, editorBooks, editorStates, podcastCatalog) {
            ruleLibraryValues(smartEntries(library, emptyMap(), editorBooks, editorStates, podcastCatalog).map { it.item })
        }.orEmpty()
    } else emptyMap()
    val editorSuggestions = if (showSmartTemplates && filterStats != null) {
        searchResult(library, filterStats, editorBooks, editorStates, podcastCatalog) {
            val candidates = smartEntries(library, filterStats, editorBooks, editorStates, podcastCatalog)
            smartSuggestions(candidates.map { SuggestionItem(it.item, it.stats) }, System.currentTimeMillis())
        }.orEmpty()
    } else emptyList()
    val smartResults = if (needsSmart && filterStats != null) {
        val allBooks = catalog?.books.orEmpty()
        val states = bookStates.orEmpty()
        val feeds = podcastCatalog
        searchResult(playlists, library, filterStats, allBooks, states, feeds) {
            evaluatePlaylists(playlists, library, filterStats, allBooks, states, feeds)
        }
    } else null

    // An album or artist that left the library (files deleted), or a deleted playlist, goes back to the library
    LaunchedEffect(screen, library, collectionAlbum, collectionArtist, collectionPlaylist, collectionGenre, genres, playlistsReady) {
        if (screen == Screen.Collection && playlistsReady && library != null &&
            collectionAlbum == null && collectionArtist == null && collectionPlaylist == null && collectionGenre == null &&
            (collectionKey?.startsWith("genre:") != true || genres != null)
        ) {
            screen = Screen.Library
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) MusicActivity.pendingImport.value = uri
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        val playlist = exporting
        exporting = null
        val snapshot = exportingSmart
        exportingSmart = null
        if (uri != null && playlist != null) scope.launch {
            try {
                if (snapshot == null && !playlist.hasSpokenItems) {
                    exportPlaylist(context.contentResolver, uri, playlist, playlist.tracks(fullLibrary))
                    tell("Exported “${playlist.name}”")
                } else {
                    val result = if (snapshot != null) exportSmartPlaylist(context, uri, playlist, snapshot)
                        else exportMixedPlaylist(context, uri, playlist, fullLibrary, catalog, podcastCatalog)
                    val count = if (result.files == 1) "1 file" else "${result.files} files"
                    val skipped = result.skippedItems
                    val detail = if (skipped > 0) {
                        val streaming = if (result.streamingEpisodes > 0) " (${result.streamingEpisodes} streaming)" else ""
                        " · Skipped ${itemCount(skipped)}$streaming"
                    } else ""
                    tell("Exported $count$detail")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t export the playlist")
            }
        }
    }
    // Import once the library is loaded (its songs are what the playlist is matched against)
    LaunchedEffect(pendingImport, fullLibrary, playlistsReady) {
        if (!playlistsReady) return@LaunchedEffect
        val uri = pendingImport ?: return@LaunchedEffect
        val all = fullLibrary ?: return@LaunchedEffect
        // Clearing the address restarts this effect, so the reading runs in the screen's scope, not here
        MusicActivity.pendingImport.value = null
        importing = true
        scope.launch { try {
            val result = importPlaylist(context.contentResolver, uri, all)
            if (result.tracks.isEmpty()) {
                tell(if (result.total == 0) "That file has no songs in it" else "None of its ${songCount(result.total)} are on this device")
            } else {
                val created = createPlaylist(result.name, result.tracks.map { it.id })
                section = LibrarySection.Playlists
                openCollection(created.key)
                tell(
                    if (result.tracks.size == result.total) "Imported “${created.name}”"
                    else "Imported ${result.tracks.size} of ${songCount(result.total)}; the rest aren’t on this device"
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            tell("Couldn’t read that playlist")
        } finally {
            importing = false
        } }
    }

    fun changeEpisodeDownload(episode: PodcastEpisode, remove: Boolean) {
        scope.launch {
            try {
                if (!remove) podcasts.download(episode.id)
                else if (current?.episodeId == episode.id && episode.localUri != null &&
                    !episodeCommand(PlaybackService.RELEASE_EPISODE_DOWNLOAD, episode.id)) {
                    tell("Couldn’t release the download")
                } else podcasts.removeDownload(episode.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell(if (remove) "Couldn’t remove the download" else "Couldn’t start the download")
            }
        }
    }

    fun markEpisode(episode: PodcastEpisode, state: EpisodeState) {
        scope.launch {
            try {
                if (episode.serverKey != null) {
                    if (current?.episodeId == episode.id) player?.pause()
                    abs.mark(episode.serverKey, state == EpisodeState.Played)
                } else if (current?.episodeId == episode.id) {
                    if (!episodeCommand(PlaybackService.EPISODE_STATE, episode.id, state)) tell("Couldn’t update the episode")
                } else podcasts.setProgress(episode.id, 0, state)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                tell("Couldn’t update the episode")
            }
        }
    }

    fun finishBook(book: Audiobook) {
        player?.sendCustomCommand(PlaybackService.BOOK_FINISHED, Bundle().apply { putString(PlaybackService.BOOK_ID, book.id) })
        book.serverKey?.let { key -> scope.launch { abs.mark(key, true) } }
    }

    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showSleep by rememberSaveable { mutableStateOf(false) }

    BackHandler(screen != Screen.Library) {
        if (screen == Screen.Search && searchOnly != null) {
            searchOnly = null
            return@BackHandler
        }
        screen = when (screen) {
            Screen.NowPlaying, Screen.Settings -> under
            Screen.Servers -> Screen.Settings
            Screen.SmartEditor -> editorReturn.also { smartEditor = null }
            Screen.PodcastEpisode -> episodeReturn
            Screen.Book -> bookReturn.also { bookReturn = Screen.Library }
            Screen.Series -> if (seriesKey != null && seriesFromList) Screen.Series.also { seriesKey = null } else Screen.Library
            else -> Screen.Library
        }
        if (screen == Screen.Library) under = Screen.Library
    }
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val density = LocalDensity.current
    val landscapeSearchIme = landscape && screen == Screen.Search && WindowInsets.ime.getBottom(density) > 0
    val hasMini = current != null
    val topList = key(section, musicView, savedSorts, musicSearch.criteria.mostPlayedFirst) { rememberLazyListState() }
    val topGrid = key(savedSorts, musicSearch.criteria.mostPlayedFirst) { rememberLazyGridState() }
    val checkTop by rememberUpdatedState<() -> Boolean> {
        if (section == LibrarySection.Music && musicView == MusicView.Albums) !topGrid.canScrollBackward
        else !topList.canScrollBackward
    }
    val collapse = remember(density, scope) { PlaitCollapse(with(density) { 40.dp.roundToPx() }, scope) { checkTop() } }
    LaunchedEffect(section, musicView, screen, savedSorts, hasMini) { collapse.reset() }
    val heights = with(density) {
        val amount = if (screen == Screen.Library) collapse.amount else 0f
        collapseHeights(amount, 40.dp.roundToPx(), 64.dp.roundToPx(), 80.dp.roundToPx(),
            80.dp.roundToPx() - 56.dp.roundToPx()).map { it.toDp() }
    }
    val chipHeight = heights[0]
    val miniHeight = heights[1]
    val barHeight = heights[2]
    val collapseFraction = if (collapse.max == 0) 0f else collapse.amount / collapse.max
    val screenSearch = when (section) {
        LibrarySection.Music -> musicSearch
        LibrarySection.Books -> bookSearch
        LibrarySection.Podcasts -> podcastSearch
        LibrarySection.Playlists -> playlistSearch
    }
    fun sourceLabel(source: String?) = source?.let { id -> serverView.servers.firstOrNull { it.id == id }?.name ?: "This device" }
    val visibleMusic = if (screen == Screen.Library && section == LibrarySection.Music && filterStats != null) {
        val criteria = musicSearch.criteria
        val chosen = savedSorts.getValue(musicView.name)
        val sort = if (criteria.mostPlayedFirst) chosen.copy(field = SmartField.Played, direction = SmartDirection.Descending) else chosen
        key(musicView) {
            searchResult(sourceLibrary, criteria, filterStats, sort) {
                val groups = musicView == MusicView.Albums || musicView == MusicView.Artists
                val matched = searchMusic(sourceLibrary ?: Library(emptyList()), criteria, filterStats, groups)
                val order = MusicOrder(sort, filterStats)
                when (musicView) {
                    MusicView.Songs -> SortedMusic(sort, songs = order.songGroups(matched.tracks))
                    MusicView.Albums -> SortedMusic(sort, albums = order.albumGroups(matched.albums))
                    MusicView.Artists -> SortedMusic(sort, artists = order.artistGroups(matched.artists))
                    MusicView.Genres -> SortedMusic(sort, genres = musicGenres(matched.tracks))
                }
            }
        }
    } else null
    val visibleSongs = remember(visibleMusic?.songs) { visibleMusic?.songs.orEmpty().flatMap { it.entries } }
    val libraryChips: @Composable () -> Unit = {
        PlaitChipStrip(chipHeight, Modifier.testTag("top_chips"), trailing = { PlaitStripIcon(PlaitIcon.Sort, "Filter options") { showFilterOptions = true } }) {
            if (section == LibrarySection.Music) {
                MusicView.entries.forEach { view -> PlaitStripChip(view.name, musicView == view) { musicView = view } }
            }
            val source = when (section) {
                LibrarySection.Music -> musicSource
                LibrarySection.Books -> bookSource
                else -> null
            }
            if (section == LibrarySection.Music && serverView.servers.any { it.type.music } ||
                section == LibrarySection.Books && serverView.servers.any { !it.type.music }) {
                PlaitStripChip(sourceLabel(source) ?: "Source", source != null) {
                    searchSourceMusic = null
                    sourcePicker = true
                }
            }
            val quick = when (section) {
                LibrarySection.Music -> musicQuickFilters
                LibrarySection.Books -> bookQuickFilters
                LibrarySection.Podcasts -> podcastQuickFilters
                LibrarySection.Playlists -> emptyList()
            }
            if (section == LibrarySection.Podcasts || section == LibrarySection.Playlists) {
                PlaitStripNewChip { if (section == LibrarySection.Podcasts) podcastNew = true else newPlaylistSheet = true }
            }
            quick.forEach { filter ->
                PlaitStripChip(if (filter == QuickFilter.New) "New episodes" else filter.label,
                    filter in screenSearch.selected) { screenSearch.toggle(filter) }
            }
            if (section == LibrarySection.Music && musicView == MusicView.Songs && visibleSongs.size > 1) {
                PlaitStripIcon(PlaitIcon.Shuffle, "Shuffle") { shuffleAll(visibleSongs) }
            }
        }
    }
    Scaffold(
        modifier = Modifier.semantics { testTagsAsResourceId = true }.windowInsetsPadding(
            WindowInsets.navigationBars.union(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
        ).then(if (screen == Screen.Library && hasMini) Modifier.nestedScroll(collapse.connection) else Modifier),
        snackbarHost = { SnackbarHost(snackbar) { PlaitSnackbar(it) } },

        topBar = {
            when (screen) {
                Screen.Library -> Column(Modifier.fillMaxWidth().statusBarsPadding().background(MaterialTheme.colorScheme.surface)) {
                    ThumbLibraryTitle(section) { open(Screen.Settings) }
                    libraryChips()
                }
                Screen.Search -> if (landscapeSearchIme && searchOnly == null) {
                    Spacer(Modifier.statusBarsPadding())
                } else Row(Modifier.fillMaxWidth().statusBarsPadding().height(56.dp).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (searchOnly != null) ActionTile(PlaitIcon.Back, "Back to all search results") { searchOnly = null }
                    Text(searchOnly?.let { "${it.label} · “${globalSearch.query}”" } ?: "Search",
                        Modifier.weight(1f).padding(start = 8.dp), style = MaterialTheme.typography.headlineSmall,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                else -> Row(
                    Modifier.fillMaxWidth().statusBarsPadding()
                        .then(if (screen in setOf(Screen.NowPlaying, Screen.Book, Screen.PodcastEpisode)) Modifier.height(56.dp)
                            else Modifier.padding(vertical = 8.dp)).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionTile(PlaitIcon.Back, "Back") {
                        screen = when (screen) {
                            Screen.Collection, Screen.PodcastShow -> Screen.Library
                            Screen.Book -> bookReturn.also { bookReturn = Screen.Library }
                            Screen.Series -> if (seriesKey != null && seriesFromList) Screen.Series.also { seriesKey = null } else Screen.Library
                            Screen.PodcastEpisode -> episodeReturn
                            Screen.SmartEditor -> editorReturn.also { smartEditor = null }
                            Screen.Servers -> Screen.Settings
                            else -> under
                        }
                        if (screen == Screen.Library) under = Screen.Library
                    }
                    Text(
                        when (screen) {
                            Screen.Settings -> "Settings"
                            Screen.Servers -> "Servers"
                            Screen.NowPlaying -> "Now playing"
                            Screen.PodcastShow -> podcastShow?.title ?: "Podcast"
                            Screen.PodcastEpisode -> "Episode"
                            Screen.Book -> "Audiobook"
                            Screen.Series -> pageSeries?.name ?: "Series"
                            Screen.SmartEditor -> if (smartEditor?.id != null) "Edit smart playlist" else "New smart playlist"
                            else -> when {
                                collectionGenre != null -> collectionGenre.name
                                collectionAlbum != null -> "Album"
                                collectionPlaylist?.smart != null -> collectionPlaylist.name
                                collectionPlaylist != null -> "Playlist"
                                else -> "Artist"
                            }
                        },
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.headlineSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (offloadActive && screen !in setOf(Screen.NowPlaying, Screen.Book, Screen.PodcastEpisode)) OffloadBadge()
                    if (screen == Screen.PodcastEpisode && pageEpisode != null) {
                        ActionTile(PlaitIcon.MoreVert, "Episode options") { rareEpisodeId = pageEpisode.id }
                    }
                    if (screen == Screen.NowPlaying && current != null) {
                        ActionTile(PlaitIcon.MoreVert, "Playback options") { nowOptions = true }
                    }
                    if (screen == Screen.Collection) {
                        if (collectionGenre != null) ActionTile(PlaitIcon.MoreVert, "Filter options") { showFilterOptions = true }
                        else ActionTile(PlaitIcon.MoreVert, "More options") { menuCollection = collectionKey }
                    }
                    if (screen == Screen.Book && pageBook != null) {
                        ActionTile(PlaitIcon.MoreVert, "Book options") { menuBookId = pageBook.id }
                    }
                    if (screen == Screen.PodcastShow && podcastShow != null) {
                        ActionTile(PlaitIcon.MoreVert, "Show settings") { optionsShowId = podcastShow.id }
                    }
                }
            }
        },
        bottomBar = {
            // The library's sections are the bottom bar (like the other Plait apps); the mini player sits on top of it
            val sections = screen == Screen.Library
            Column {
                val owner = when (screen) {
                    Screen.Book -> pageBook?.id?.let { QueueOwner(MediaKind.Book, it) }
                    Screen.PodcastEpisode -> pageEpisode?.id?.let { QueueOwner(MediaKind.Podcast, it.toString()) }
                    else -> null
                }
                if (owner != null) {
                    val pause = showsPlaybackPause(owner, currentOwner, current?.playRequested == true)
                    PlaitPageBar(modifier = Modifier.testTag("fab_row"), insetBottom = current == null, actions = {
                        if (pageEpisode != null && owner.kind == MediaKind.Podcast) {
                            val episode = pageEpisode
                            if (episode.notes.isNotBlank()) {
                                PlaitLabelTile("Notes", PlaitIcon.Info, { notesEpisodeId = episode.id }, width = 40.dp, height = 40.dp)
                            }
                            val server = episode.serverKey
                            if (server != null && server !in serverView.downloads || server == null && !episode.external) {
                                val remove = server?.let { it in serverView.downloaded } ?: (episode.downloadId != null || episode.localUri != null)
                                val label = when {
                                    !remove -> "Download"
                                    server == null && episode.localUri == null -> "Cancel download"
                                    else -> "Remove download"
                                }
                                PlaitLabelTile(label, if (remove) PlaitIcon.Remove else PlaitIcon.Download, {
                                        if (server != null) downloadServerItem(server) else changeEpisodeDownload(episode, remove)
                                    }, width = 40.dp, height = 40.dp)
                            }
                            val played = episode.state == EpisodeState.Played
                            PlaitLabelTile(if (played) "Mark as new" else "Mark as played", if (played) PlaitIcon.Restart else PlaitIcon.Check,
                                { markEpisode(episode, if (played) EpisodeState.New else EpisodeState.Played) },
                                width = 40.dp, height = 40.dp)
                        }
                        if (pageBook != null && owner.kind == MediaKind.Book) {
                            val book = pageBook
                            book.serverKey?.takeIf { it !in serverView.downloads }?.let { key ->
                                val remove = key in serverView.downloaded
                                PlaitLabelTile(if (remove) "Remove download" else "Download", if (remove) PlaitIcon.Remove else PlaitIcon.Download,
                                    { downloadServerItem(key) }, width = 40.dp, height = 40.dp)
                            }
                            if (bookStates?.get(book.id)?.finished != true) {
                                PlaitLabelTile("Mark as finished", PlaitIcon.Check, { finishBook(book) }, width = 40.dp, height = 40.dp)
                            }
                        }
                    }, fab = {
                        PlaybackFab(pause, tap = {
                            when {
                                player == null -> tell("Couldn’t connect to playback", "Reconnect") { reconnect++ }
                                pause -> player.pause()
                                owner.kind == MediaKind.Book && currentOwner == owner && player.playbackState != Player.STATE_ENDED && player.playerError == null -> {
                                    player.play()
                                    open(Screen.NowPlaying)
                                }
                                owner.kind == MediaKind.Book && pageBook != null -> playBook(pageBook)
                                pageEpisode != null -> playEpisode(pageEpisode)
                            }
                        }, queueOptions = {
                            if (owner.kind == MediaKind.Book) queueBookId = owner.id else menuEpisodeId = owner.id.toLongOrNull()
                        })
                    })
                }
                if (current != null && (screen == Screen.Library || screen == Screen.Collection || screen == Screen.Book || screen == Screen.PodcastShow || screen == Screen.PodcastEpisode)) {
                    val canResume = !current.playRequested && !current.failed &&
                        player?.playbackState != Player.STATE_ENDED &&
                        (current.bookId == null || bookStates?.get(current.bookId)?.finished != true)
                    MiniPlayer(
                        current, player, interactive, canResume,
                        openPlayer = { open(Screen.NowPlaying) },
                        togglePlayback = ::togglePlayback,
                        insetBottom = !sections,
                        height = miniHeight,
                        fraction = if (sections) collapseFraction else 0f,
                    )
                }
                if (sections) ThumbLibraryNav(section, barHeight, collapseFraction, select = {
                    focusManager.clearFocus()
                    section = it
                }, search = {
                    searchOnly = null
                    open(Screen.Search)
                })
            }
        },
    ) { padding ->
        when (screen) {
            Screen.Search -> {
                val words = globalSearch.parsed.words
                val criteria = globalSearch.criteria
                val availableServers = remember(serverView.servers, musicSource) {
                    serverView.servers.filter { it.type.music && !it.signInAgain &&
                        (musicSource == null || musicSource == it.id) }
                }
                val ranked = if (!criteria.active) emptyList() else key(searchOnly) { searchResult(
                    globalSearch.query, criteria, searchOnly, section, sourceLibrary, editorBooks, editorStates,
                    podcastCatalog, playlists, smartResults, filterStats, availableServers, bookSource,
                ) {
                    val stats = filterStats.orEmpty()
                    val music = searchMusic(sourceLibrary ?: Library(emptyList()), criteria, stats, false).tracks
                    val remote = if (music.isEmpty() && words.isNotEmpty() && globalSearch.parsed.tokens.isEmpty() &&
                        availableServers.isNotEmpty() && searchOnly in listOf(null, LibrarySection.Music)) {
                        delay(300)
                        availableServers.flatMap { server ->
                            try {
                                abs.searchMusic(server, words.joinToString(" ")).map { track ->
                                    track.toTrack(server, MusicKey(server.id, track.id).storage in serverView.downloaded)
                                }
                            } catch (e: CancellationException) { throw e }
                            catch (_: Exception) { emptyList() }
                        }
                    } else emptyList()
                    val songs = if (remote.isEmpty()) music else searchMusic(Library(remote), criteria, stats, false).tracks
                    val books = editorBooks.filter { book -> when (bookSource) {
                        null -> true
                        "device" -> book.serverKey == null
                        else -> book.serverKey?.server == bookSource
                    } }
                    val shows = podcastCatalog?.let { searchPodcasts(it, criteria) }
                    rankSearchSections(mapOf(
                        LibrarySection.Music to songs.map { SearchHit.Song(it) },
                        LibrarySection.Books to searchBooks(books, editorStates, criteria).map { SearchHit.Book(it) },
                        LibrarySection.Podcasts to (shows?.shows.orEmpty().map { SearchHit.Show(it) } +
                            shows?.episodes.orEmpty().map { SearchHit.Episode(it, shows?.show(it.showId)) }),
                        LibrarySection.Playlists to searchPlaylists(playlists, library, criteria, stats,
                            smartResults.orEmpty()).map { SearchHit.PlaylistHit(it) },
                    ), section, searchOnly) { searchMatchScore(it.title, it.text, words) }
                } }
                ThumbSearchScreen(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding), globalSearch,
                    section, searchOnly, ranked, select = { hit ->
                        when (hit) {
                            is SearchHit.Song -> playQueue(listOf(hit.song), 0)
                            is SearchHit.Book -> { bookPageId = hit.book.id; screen = Screen.Book }
                            is SearchHit.Show -> openPodcastShow(hit.show.id)
                            is SearchHit.Episode -> openPodcastEpisode(hit.episode)
                            is SearchHit.PlaylistHit -> openCollection(hit.playlist.key)
                        }
                    }, seeMore = { searchOnly = it }, close = { screen = Screen.Library; searchOnly = null },
                    filterOptions = { showFilterOptions = true }, compactIme = landscapeSearchIme,
                    hasChips = serverView.servers.isNotEmpty() || globalSearch.parsed.tokens.isNotEmpty()) {
                    listOf(true, false).forEach { music ->
                        if (serverView.servers.any { it.type.music == music }) {
                            val value = if (music) musicSource else bookSource
                            PlaitStripChip((if (music) "Music" else "Books") + ": " + (sourceLabel(value) ?: "All sources"),
                                value != null) {
                                searchSourceMusic = music
                                sourcePicker = true
                            }
                        }
                    }
                    globalSearch.parsed.tokens.forEach { token ->
                        PlaitStripChip(token.label + " ×", true) { globalSearch.query = token.removeFrom(globalSearch.query) }
                    }
                }
            }
            Screen.Library -> Column(Modifier.fillMaxSize().padding(padding)) {
                val criteria = screenSearch.criteria
                val stats = filterStats
                when {
                    section == LibrarySection.Books -> {
                        val books = catalog?.books.orEmpty()
                        val sourced = remember(books, bookSource) {
                            when (val source = bookSource) {
                                null -> books
                                "device" -> books.filter { it.serverKey == null }
                                else -> books.filter { it.serverKey?.server == source }
                            }
                        }
                        val states = bookStates
                        when {
                            connectionError -> LibraryMessage(
                                "Couldn’t connect to playback", "Reconnect to play your audiobooks.", "Reconnect", { reconnect++ }, icon = PlaitIcon.Book,
                            )
                            bookScanError && books.isEmpty() -> LibraryMessage(
                                "Couldn’t load audiobooks", "Try loading the library again.", "Retry", { refresh++ }, icon = PlaitIcon.Book,
                            )
                            catalog == null || states == null || player == null -> Box(
                                Modifier.fillMaxSize(), contentAlignment = Alignment.Center,
                            ) {
                                PlaitSpinner(Modifier.semantics { contentDescription = "Loading audiobooks" })
                            }
                            books.isEmpty() && !granted -> LibraryMessage(
                                "No audiobooks yet", "Allow access to find audiobooks on this device, or add a book folder in Settings.",
                                "Allow access", { permission.launch(audioPermission) },
                                if (requested) ::openAppSettings else null, icon = PlaitIcon.Book,
                            )
                            books.isEmpty() -> LibraryMessage(
                                "No audiobooks yet", "Choose a folder containing audiobooks.",
                                "Add book folder", { chooseFolder.launch(null) }, icon = PlaitIcon.Book,
                            )
                            else -> {
                                val visible = if (criteria.active) searchResult(sourced, states, criteria) {
                                    searchBooks(sourced, states, criteria)
                                } else sourced
                                when {
                                    visible == null -> FilteringLibrary()
                                    visible.isEmpty() -> SectionLabel("No matching audiobooks")
                                    else -> {
                                        // Series along the top while the whole list shows (not while filtering)
                                        val strip = if (criteria.active) emptyList() else remember(sourced, states) { bookSeries(sourced, states) }
                                        BookList(visible, states, topList, { bookPageId = it.id; bookReturn = Screen.Library; screen = Screen.Book },
                                            { menuBookId = it.id },
                                            header = if (strip.isEmpty()) null else ({
                                                SeriesStrip(strip, states,
                                                    open = { seriesKey = it.key; seriesFromList = false; screen = Screen.Series },
                                                    more = { seriesKey = null; seriesFromList = true; screen = Screen.Series })
                                            }))
                                    }
                                }
                            }
                        }
                    }
                    section == LibrarySection.Podcasts -> {
                        val all = podcastCatalog
                        val visible = if (all != null && criteria.active) searchResult(all, criteria) {
                            searchPodcasts(all, criteria)
                        } else all
                        PodcastLibrary(
                            visible, podcastRefreshing, { refresh++; refreshPodcasts() }, state = topList,
                            show = { openPodcastShow(it.id) },
                            play = ::openPodcastEpisode,
                            episodeMenu = { menuEpisodeId = it.id },
                            filtering = criteria.active && all?.shows?.isNotEmpty() == true,
                            suggestion = suggestions.firstOrNull(),
                            acceptSuggestion = { folder ->
                                setPodcastFolders(podcastFolders.copy(folders = podcastFolders.folders + PodcastFolder(folder)))
                            },
                            dismissSuggestion = { folder ->
                                setPodcastFolders(podcastFolders.copy(dismissed = podcastFolders.dismissed + folder))
                            },
                        )
                    }
                    section == LibrarySection.Playlists -> {
                        val results = smartResults
                        val visible = when {
                            !playlistsReady -> null
                            !criteria.active -> playlists
                            stats == null -> null
                            else -> searchResult(playlists, library, criteria, stats, results) {
                                searchPlaylists(playlists, library, criteria, stats, results.orEmpty())
                            }
                        }
                        if (!playlistsReady) {
                            FilteringLibrary()
                        } else if (playlists.isEmpty()) {
                            LibraryMessage(
                                "No playlists yet",
                                "Make one here or from a song’s menu (long-press it), save the queue, or import an M3U or PLS file.",
                            )
                        } else if (visible == null) {
                            FilteringLibrary()
                        } else {
                            PlaylistList(visible, library, results, Modifier.weight(1f), topList, longPress = { menuCollection = it.key }) {
                                openCollection(it.key)
                            }
                        }
                    }
                    !granted && serverView.servers.none { it.type.music } -> LibraryMessage(
                        "Allow music access",
                        "Give Listen access to audio files on this device to load your library.",
                        "Allow access", { permission.launch(audioPermission) },
                        if (requested) ::openAppSettings else null,
                    )
                    libraryError && remoteTracks.isEmpty() -> LibraryMessage(
                        "Couldn’t load music", "Try loading the library again.", "Retry", { refresh++ }
                    )
                    connectionError -> LibraryMessage(
                        "Couldn’t connect to playback", "Reconnect to play your music.", "Reconnect", { reconnect++ }
                    )
                    bookScanError && folders.isNotEmpty() && remoteTracks.isEmpty() -> LibraryMessage(
                        "Couldn’t check book folders", "Try loading the library again.", "Retry", { refresh++ },
                    )
                    library == null || (granted && fullLibrary == null && remoteTracks.isEmpty()) -> Box(
                        Modifier.fillMaxSize(), contentAlignment = Alignment.Center,
                    ) {
                        PlaitSpinner(Modifier.semantics { contentDescription = "Loading music" })
                    }
                    else -> {
                        val visible = visibleMusic
                        if (tracks.isEmpty()) {
                            LibraryMessage(
                                "No music yet",
                                "Copy music to this device’s Music folder, then refresh the library.",
                                "Refresh library", { refresh++ },
                            )
                        } else if (visible == null) {
                            FilteringLibrary()
                        } else key(visible.sort) {
                            when (musicView) {
                                MusicView.Songs -> {
                                    LazyColumn(
                                        Modifier.fillMaxWidth().weight(1f),
                                        state = topList, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                    ) {
                                        item("count") {
                                            SectionLabel(if (visibleSongs.isEmpty()) "No matching songs" else songCount(visibleSongs.size))
                                        }
                                        groupedTracks(visible.songs, current?.id, { menuTrack = TrackTarget(visibleSongs[it]) }) {
                                            playQueue(visibleSongs, it)
                                        }
                                    }
                                }
                                MusicView.Albums -> {
                                    AlbumGrid(visible.albums, Modifier.weight(1f), topGrid, longPress = { menuCollection = it.key }) { openCollection(it.key) }
                                }
                                MusicView.Artists -> {
                                    ArtistList(visible.artists, Modifier.weight(1f), topList, longPress = { menuCollection = it.key }) { openCollection(it.key) }
                                }
                                MusicView.Genres -> {
                                    LazyColumn(Modifier.fillMaxWidth().weight(1f), state = topList, contentPadding = PaddingValues(12.dp)) {
                                        item("count") {
                                        SectionLabel(when {
                                            visible.genres.isEmpty() -> "No matching genres"
                                            criteria.active -> "Genres in this filter"
                                            else -> "Genres"
                                        })
                                        }
                                        itemsIndexed(visible.genres, key = { _, genre -> genre.key }) { index, genre ->
                                            PlaitGroupedRow(index, visible.genres.lastIndex) {
                                                ListRow(genre.name, subtitle = songCount(genre.tracks.size),
                                                    lead = { TonalTile(PlaitIcon.Music) },
                                                    onClick = { openCollection(genre.key) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Screen.Collection -> {
                val playlist = collectionPlaylist
                val genre = collectionGenre
                if (collectionKey?.startsWith("genre:") == true && genre == null) {
                    Box(Modifier.fillMaxSize().padding(padding)) { FilteringLibrary() }
                } else if (genre != null) {
                    val sort = savedSorts.getValue("Genre songs")
                    val sorted = searchResult(genre, sort, filterStats) {
                        SortedMusic(sort, songs = MusicOrder(sort, filterStats.orEmpty()).songGroups(genre.tracks))
                    }
                    if (sorted == null) Box(Modifier.fillMaxSize().padding(padding)) { FilteringLibrary() }
                    else key(sorted.sort) {
                        val groups = sorted.songs
                        val songs = remember(groups) { groups.flatMap { it.entries } }
                        LazyColumn(Modifier.fillMaxSize().padding(padding), contentPadding = PaddingValues(12.dp)) {
                            item {
                                CollectionHeader(genre.name, songCount(songs.size), songs.firstOrNull()?.coverUri,
                                    round = false, fallbackIcon = PlaitIcon.Music, play = { playQueue(songs, 0, shuffle = false) },
                                    shuffle = { shuffleAll(songs) })
                            }
                            groupedTracks(groups, current?.id, { menuTrack = TrackTarget(songs[it]) }) { playQueue(songs, it) }
                        }
                    }
                } else if (playlist?.smart != null) {
                    val items = smartResults?.get(playlist.id)
                    SmartPlaylistPage(items, playlist.smart.hasUnknownRules, Modifier.fillMaxSize().padding(padding),
                        play = { if (items != null) playSmart(items) },
                        open = { index -> if (items != null) playSmart(items, index) })
                } else if (playlist?.hasSpokenItems == true) {
                    val entries = remember(playlist, queueSources) {
                        playlist.trackIds.mapIndexedNotNull { index, id -> queueSources.playlistItem(id)?.let { index to it } }
                    }
                    val items = remember(entries) { entries.map { it.second } }
                    MixedPlaylistPage(entries, playlist.trackIds.size - entries.size, podcastCatalog,
                        Modifier.fillMaxSize().padding(padding),
                        play = { playMixedPlaylist(items, it) },
                        shuffle = { if (items.isNotEmpty()) playMixedPlaylist(items, items.indices.random(), shuffle = true) },
                        episodeOptions = { menuEpisodeId = it },
                        remove = { removeFromPlaylist(playlist, it) },
                        move = { from, to ->
                            val a = entries.getOrNull(from)?.first
                            val b = entries.getOrNull(to)?.first
                            if (a != null && b != null) {
                                updatePlaylist(playlist.id) { it.copy(trackIds = it.trackIds.toMutableList().apply { add(b, removeAt(a)) }) }
                            }
                        })
                } else {
                    // A playlist's rows are its entries that are in the library; positions map back to the full list
                    val entries = remember(playlist, library) {
                        playlist?.trackIds.orEmpty().withIndex().mapNotNull { (i, id) -> library?.track(id)?.let { i to it } }
                    }
                    val songs = when {
                        collectionAlbum != null -> collectionAlbum.tracks
                        playlist != null -> entries.map { it.second }
                        else -> collectionArtist?.tracks.orEmpty()
                    }
                    val listState = rememberLazyListState()
                    val reorder = rememberReorderState(listState, movable = { it is String && it.startsWith("row:") }, positionalKeys = true) { from, to ->
                        val p = playlist ?: return@rememberReorderState
                        val a = entries.getOrNull(from - 1)?.first ?: return@rememberReorderState
                        val b = entries.getOrNull(to - 1)?.first ?: return@rememberReorderState
                        updatePlaylist(p.id) { it.copy(trackIds = it.trackIds.toMutableList().apply { add(b, removeAt(a)) }) }
                    }
                    LazyColumn(
                        Modifier.fillMaxSize().padding(padding),
                        state = listState,
                        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                    ) {
                        item(key = "header") {
                            val missing = (playlist?.trackIds?.size ?: 0) - entries.size
                            CollectionHeader(
                                title = collectionAlbum?.title ?: playlist?.name ?: collectionArtist?.name.orEmpty(),
                                subtitle = when {
                                    collectionAlbum != null -> listOfNotNull(collectionAlbum.artist, songCount(songs.size),
                                        elapsedTime(songs.sumOf { it.duration })).joinToString(" · ")
                                    playlist != null -> listOfNotNull(
                                        songCount(songs.size), elapsedTime(songs.sumOf { it.duration }),
                                        if (missing > 0) "$missing not on this device" else null,
                                    ).joinToString(" · ")
                                    else -> {
                                        val albums = collectionArtist?.albums ?: 0
                                        "${if (albums == 1) "1 album" else "$albums albums"} · ${songCount(songs.size)}"
                                    }
                                },
                                art = collectionAlbum?.artUri ?: if (playlist != null) songs.firstOrNull()?.coverUri else songs.firstOrNull()?.let { s ->
                                    s.albumKey?.let { library?.album(it)?.artUri }
                                },
                                round = collectionArtist != null,
                                fallbackIcon = when {
                                    playlist != null -> PlaitIcon.QueueMusic
                                    collectionArtist != null -> PlaitIcon.Artist
                                    else -> PlaitIcon.Album
                                },
                                play = { playQueue(songs, 0, shuffle = false) },
                                shuffle = { shuffleAll(songs) },
                            )
                            if (playlist != null && songs.isEmpty()) Text(
                                "Add songs from a song’s menu: long-press it in your library.",
                                Modifier.fillMaxWidth().padding(16.dp), textAlign = TextAlign.Center,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        trackItems(
                            songs, current?.id, numbered = collectionAlbum != null,
                            longPress = { menuTrack = TrackTarget(songs[it], entries.getOrNull(it)?.first?.takeIf { playlist != null }) },
                            reorder = if (playlist != null) reorder else null,
                            move = { from, to ->
                                val p = playlist
                                val a = entries.getOrNull(from)?.first
                                val b = entries.getOrNull(to)?.first
                                if (p != null && a != null && b != null) {
                                    updatePlaylist(p.id) { it.copy(trackIds = it.trackIds.toMutableList().apply { add(b, removeAt(a)) }) }
                                }
                            },
                        ) { playQueue(songs, it) }
                    }
                }
            }
            Screen.SmartEditor -> smartEditor?.let { session ->
                if (!playlistsReady) {
                    Box(Modifier.fillMaxSize().padding(padding)) { FilteringLibrary() }
                } else {
                    val previewId = session.id ?: Long.MIN_VALUE
                    val allBooks = catalog?.books.orEmpty()
                    val states = bookStates.orEmpty()
                    SmartEditor(session, Modifier.fillMaxSize().padding(padding), playlists,
                        listOf(playlists, library, filterStats, allBooks, states, podcastCatalog),
                        libraryValues = editorValues,
                        evaluate = { smart ->
                            val draft = Playlist(previewId, "", emptyList(), smart)
                            evaluatePlaylists(playlists.filterNot { it.id == previewId } + draft, library,
                                filterStats.orEmpty(), allBooks, states, podcastCatalog, requested = previewId)[previewId].orEmpty()
                        },
                    ) { name, smart ->
                        val existing = playlists.firstOrNull { it.id == session.id }
                        val savedPlaylist = existing?.copy(
                            name = name, smart = smart.copy(hasUnknownRules = existing.smart?.hasUnknownRules == true),
                        )
                            ?: Playlist(PlaylistStore.newId(playlists), name, emptyList(), smart)
                        if (existing == null) savePlaylists(playlists + savedPlaylist)
                        else updatePlaylist(existing.id) { savedPlaylist }
                        smartEditor = null
                        section = LibrarySection.Playlists
                        openCollection(savedPlaylist.key)
                    }
                }
            }
            Screen.Series -> {
                val states = bookStates
                when {
                    states == null -> Unit
                    pageSeries != null -> BookList(pageSeries.books, states, rememberLazyListState(),
                        { bookPageId = it.id; bookReturn = Screen.Series; screen = Screen.Book }, { menuBookId = it.id },
                        Modifier.padding(padding))
                    seriesKey != null -> if (catalog != null) LaunchedEffect(Unit) { seriesKey = null }
                    else -> SeriesListScreen(allSeries, states, Modifier.fillMaxSize().padding(padding)) {
                        seriesKey = it.key; seriesFromList = true
                    }
                }
            }
            Screen.Book -> {
                if (pageBook == null) {
                    if (catalog != null) LaunchedEffect(Unit) { screen = Screen.Library }
                } else BookPage(pageBook,
                    Modifier.fillMaxSize().padding(padding),
                    chapter = { playBook(pageBook, chapter = it) },
                    download = pageBook.serverKey?.let { serverView.downloads[it] },
                    bookmarks = pageBook.serverKey?.let { serverView.bookmarks[it] }.orEmpty().mapNotNull { bookmark ->
                        val item = pageBook.serverKey?.let(abs::item) ?: return@mapNotNull null
                        val (part, position) = item.part(absMillis(bookmark.optDouble("time")))
                        Chapter(part, position, bookmark.optString("title", "Bookmark"))
                    })
            }
            Screen.PodcastShow -> {
                if (podcastShow != null) {
                    Box(Modifier.fillMaxSize().padding(padding)) {
                        PodcastShowScreen(
                            podcastShow, podcastCatalog?.episodes.orEmpty().filter { it.showId == podcastShow.id },
                            podcastRefreshing, { refresh++; refreshPodcasts() },
                            find = if (podcastShow.localOnly) ({
                                subscribeQuery = podcastShow.title
                                showSubscribe = true
                            }) else null,
                            play = ::openPodcastEpisode,
                            episodeMenu = { menuEpisodeId = it.id },
                        )
                    }
                } else if (podcastCatalog != null) {
                    LaunchedEffect(podcastCatalog, podcastShowId) {
                        val knownId = (podcastShowId?.let { podcastCatalog?.localShowLinks?.get(it) })
                        val linked = knownId?.let { id -> subscriptions.firstOrNull { it.id == id } }
                            ?: podcastShowName?.let(::podcastName)?.let { name ->
                                subscriptions.singleOrNull { podcastName(it.title) == name }
                            }
                        if (linked != null) openPodcastShow(linked.id) else if (podcastShowId?.let { it > 0 } == true || classified != null) {
                            screen = Screen.Library
                        }
                    }
                }
            }
            Screen.PodcastEpisode -> {
                if (pageEpisode != null) {
                    PodcastEpisodePage(pageEpisode, podcastCatalog?.show(pageEpisode.showId),
                        Modifier.fillMaxSize().padding(padding),
                        seek = { playEpisode(pageEpisode, chapter = it) },
                        skipped = skippedSponsors.takeIf { currentEpisode?.id == pageEpisode.id }.orEmpty(),
                        durationMismatch = sponsorSettings.online && pageEpisode.localUri != null &&
                            (sponsorDisplay.durationMismatch == (pageEpisode.id to pageEpisode.localUri) ||
                                SponsorSettings.preferences(context).getString("mismatch:${pageEpisode.id}", null) == pageEpisode.localUri),
                        waiting = waitingVideos.any { it.episode == pageEpisode.id },
                        serverDownload = pageEpisode.serverKey?.let { serverView.downloads[it] },
                    )
                } else if (podcastCatalog != null) {
                    LaunchedEffect(Unit) { screen = episodeReturn }
                }
            }
            Screen.NowPlaying -> if (current != null) {
                NowPlaying(
                    current, player, interactive, sleepTimer,
                    Modifier.fillMaxSize().padding(padding),
                    togglePlayback = ::togglePlayback,
                    openSleep = { showSleep = true },
                    openQueue = { showQueue = true },
                    openChapters = { showChapters = true }.takeIf { currentChapters.isNotEmpty() },
                    openRate = currentTrack?.let { song -> { ratingTrack = song.id } },
                    book = currentBook,
                    chapters = playbackChapters,
                    offloadActive = offloadActive,
                    skipSilence = currentBookId?.let { bookStates?.get(it)?.skipSilence }
                        ?: current.showId?.let { podcastCatalog?.show(it)?.settings?.skipSilence } ?: false,
                    landscape = landscape,
                    openBookOptions = {
                        when {
                            current.showId != null -> optionsShowId = current.showId
                            currentBookId != null -> optionsBookId = currentBookId
                            else -> musicSpeed = true
                        }
                    },
                    openAlbum = current.showId?.let { id -> { openPodcastShow(id) } }
                        ?: currentTrack?.albumKey?.takeIf { library?.album(it) != null }
                            ?.let { key -> { openCollection(key) } },
                )
            } else {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text("Choose something to play from your library.")
                }
            }
            Screen.Servers -> AbsServersScreen(serverView, Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
                add = { serverSignInId = null; showAddServer = true },
                select = { activeServerId = it.id })
            Screen.Settings -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            ) {
                SectionLabel("Servers")
                SettingsGroup {
                    row { SettingsRow("Servers", icon = PlaitIcon.Server, onClick = { screen = Screen.Servers }) }
                }
                SponsorSettingsGroup(sponsorSettings) { settings ->
                    sponsorSettings = settings
                    SponsorSettings.write(context, settings)
                }
                SectionLabel("Library")
                SettingsGroup {
                    row {
                        SettingsRow("Refresh library", icon = PlaitIcon.Refresh, onClick = {
                            refresh++
                            screen = Screen.Library
                        })
                    }
                    row {
                        SettingsRow(
                            "Music access",
                            subtitle = if (granted) "Allowed" else "Permission needed",
                            icon = PlaitIcon.Folder,
                            onClick = ::openAppSettings,
                        )
                    }
                    row {
                        SettingsRow(
                            "All files access",
                            subtitle = if (allFiles) "Allowed · tag saves don’t ask, folder covers are read"
                                else "Optional · save tags without asking each time and read folder covers",
                            icon = PlaitIcon.Folder,
                            onClick = ::openAllFilesAccess,
                        )
                    }
                }
                val hiddenTracks = fullLibrary?.tracks.orEmpty().filter { it.id in hidden }
                if (hiddenTracks.isNotEmpty()) {
                    SectionLabel("Hidden songs")
                    SettingsGroup {
                        hiddenTracks.forEach { track ->
                            row {
                                SettingsRow(
                                    track.title, subtitle = track.artist, icon = PlaitIcon.VisibilityOff, chevron = false,
                                    trailing = { PlaitActionChip("Unhide", { setHidden(listOf(track.id), false) }) },
                                )
                            }
                        }
                    }
                }
                BookFolderSettings(
                    folders, catalog?.folderNames.orEmpty(), { chooseFolder.launch(null) }, bookWrites,
                    allowWrite = { folder, allowed -> bookWrites = setBookWritePermission(context, folder, allowed) },
                ) { folder ->
                    folders = BookFolders.remove(context, folder)
                    bookWrites = bookWritePermissions(context)
                }
                if (audioSaveStatus.needsRecovery) SettingsGroup {
                    row { SettingsRow("Recover interrupted save", icon = PlaitIcon.Restart,
                        onClick = { requestFileSave(AudioSaveRequest(AudioSaveAction.Recover)) }) }
                }
                PodcastFolderSettings(podcastFolders, { choosePodcastFolder = true },
                    remove = { folder -> podcastFolders = PodcastFolderStore.remove(context, podcastFolders, folder) },
                    removeFile = { path -> setPodcastFolders(podcastFolders.copy(files = podcastFolders.files - path)) })
                SectionLabel("Podcasts")
                SettingsGroup {
                    row {
                        SettingsRow(
                            "Background refresh", subtitle = if (podcastHours == 1) "Every hour on unmetered networks"
                            else "Every $podcastHours hours on unmetered networks",
                            icon = PlaitIcon.Podcasts, onClick = { showPodcastInterval = true },
                        )
                    }
                    if (subscriptions.isNotEmpty()) row {
                        SettingsRow("Export OPML", icon = PlaitIcon.Download, onClick = { exportOpmlPicker.launch("Plait Listen.opml") })
                    }
                }
                SectionLabel("Apple details")
                SettingsGroup {
                    row { SettingsRow("Apple storefront", value = appleCountry, onClick = { showAppleCountry = true }) }
                    row {
                        val status = when {
                            !appleAuto -> "Off"
                            !granted -> "Music access needed"
                            appleProgress.running -> "Checked ${appleProgress.checked} of ${appleProgress.total} · Filled ${appleProgress.filled}"
                            appleProgress.complete -> "Filled ${appleProgress.filled} of ${appleProgress.total}"
                            appleProgress.total > 0 -> "Paused · Checked ${appleProgress.checked} of ${appleProgress.total} · Filled ${appleProgress.filled}"
                            else -> "Waiting for an unmetered network"
                        }
                        SwitchRow("Fill in missing details", appleAuto, {
                            appleAuto = it
                            AppleFill.setEnabled(context, it)
                        }, subtitle = status, icon = PlaitIcon.Search)
                    }
                }
                OffloadSettings()
            }
        }
    }

    if (musicSpeed && current != null && !current.isSpoken) SpeedSheet(current.speed, { musicSpeed = false }) { speed ->
        player?.setPlaybackSpeed(speed)
    }
    if (nowOptions && current != null) {
        PlaitScrollSheet({ nowOptions = false }, title = "Playback options") {
            SettingsGroup(sidePadding = 0.dp) {
                if (!current.isSpoken && !current.smartQueue && player != null) {
                    row {
                        SettingsRow("Shuffle", icon = PlaitIcon.Shuffle, value = if (current.shuffle) "On" else "Off",
                            onClick = { player.shuffleModeEnabled = !current.shuffle; nowOptions = false })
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
                            nowOptions = false
                        })
                    }
                }
                currentTrack?.let { song ->
                    val file = AudioSaveTarget(song.fingerprint, song.metadata.copy(title = song.title))
                    row { SettingsRow("Track info", icon = PlaitIcon.Info, onClick = { nowOptions = false; infoTrack = song }) }
                    if (song.remoteMusic == null) row {
                        SettingsRow("Find details", icon = PlaitIcon.Search, onClick = { nowOptions = false; detailsTarget = DetailsTarget.song(song) })
                    }
                    if (file.canSave && !savingFiles) row {
                        SettingsRow("Save to file", icon = PlaitIcon.Edit, onClick = {
                            nowOptions = false
                            requestFileSave(AudioSaveRequest(AudioSaveAction.Save, listOf(file)))
                        })
                    }
                }
                currentBook?.let { book -> row {
                    SettingsRow("Book options", icon = PlaitIcon.Book, onClick = { nowOptions = false; menuBookId = book.id })
                } }
                currentEpisode?.let { episode -> row {
                    SettingsRow("Episode options", icon = PlaitIcon.Podcasts, onClick = { nowOptions = false; rareEpisodeId = episode.id })
                } }
            }
        }
    }
    if (showQueue && player != null) {
        QueueSheet(player, current, podcastCatalog, onDismiss = { showQueue = false }) { ids ->
            showQueue = false
            naming = NameRequest.New(ids)
        }
    }
    menuTrack?.let { target ->
        val track = library?.track(target.track.id) ?: target.track
        val source = track.remoteMusic ?: track.alsoOn.firstOrNull()
        val quoted = "“${track.title}”"
        val inPlaylist = collectionPlaylist.takeIf { screen == Screen.Collection && target.playlistPosition != null }
        val albumKey = track.albumKey?.takeIf { library?.album(it) != null && collectionKey != it }
        val artistKey = track.artist?.let { "artist:$it" }?.takeIf { library?.artist(it) != null && collectionKey != it }
        val fileTarget = AudioSaveTarget(track.fingerprint, track.metadata.copy(title = track.title))
        TrackActionsSheet(
            track,
            onDismiss = { menuTrack = null },
            playNext = { menuTrack = null; enqueue(listOf(track), next = true, quoted) },
            addToQueue = { menuTrack = null; enqueue(listOf(track), next = false, quoted) },
            addToPlaylist = { menuTrack = null; addingToPlaylist = listOf(track.id) },
            goToAlbum = albumKey?.let { k -> { menuTrack = null; openCollection(k) } },
            goToArtist = artistKey?.let { k -> { menuTrack = null; openCollection(k) } },
            removeFromPlaylist = inPlaylist?.let { p -> { menuTrack = null; removeFromPlaylist(p, target.playlistPosition!!) } },
            showInfo = { menuTrack = null; infoTrack = track },
            classifyPodcast = if (track.remoteMusic == null) ({ menuTrack = null; podcastTrack = track }) else null,
            rate = { menuTrack = null; ratingTrack = track.id },
            findDetails = if (track.remoteMusic == null) ({ menuTrack = null; detailsTarget = DetailsTarget.song(track) }) else null,
            downloadMusic = source?.let { remote ->
                if (remote.key.storage in serverView.downloads) null else
                    (if (remote.downloaded) "Remove download" else "Download") to {
                        menuTrack = null
                        if (remote.downloaded) scope.launch { abs.removeDownload(remote.key.storage); tell("Removed download") }
                        else downloadMusic(listOf(remote.key))
                    }
            },
            favourite = source?.let { remote ->
                (if (remote.row.favourite) "Remove from favourites" else "Add to favourites") to {
                    menuTrack = null
                    setFavourite(track, remote)
                }
            },
            radio = source?.let { remote -> { menuTrack = null; startRadio(remote.key) } },
            lyrics = source?.let { { menuTrack = null; lyricsTrack = track } },
            revertDetails = if (track.overrideId != null) ({
                menuTrack = null
                revertDetails(DetailsTarget.song(track))
            }) else null,
            saveToFile = if (fileTarget.canSave && !savingFiles) ({
                menuTrack = null
                requestFileSave(AudioSaveRequest(AudioSaveAction.Save, listOf(fileTarget)))
            }) else null,
            undoSave = if (fileTarget.canSave && !savingFiles &&
                (track.id in audioSaveStatus.undoIds || track.path in audioSaveStatus.undoIds)
            ) ({
                menuTrack = null
                requestFileSave(AudioSaveRequest(AudioSaveAction.Undo))
            }) else null,
            hide = { menuTrack = null; hide(listOf(track), quoted) },
            delete = if (track.remoteMusic == null) ({ menuTrack = null; delete(track) }) else null,
        )
    }
    menuCollection?.let { key ->
        val album = sourceLibrary?.album(key) ?: library?.album(key)
        val artist = sourceLibrary?.artist(key) ?: library?.artist(key)
        val playlist = playlists.firstOrNull { it.key == key }
        val songs = album?.tracks ?: artist?.tracks ?: playlist?.tracks(library).orEmpty()
        val name = album?.title ?: artist?.name ?: playlist?.name ?: ""
        val quoted = "“$name”"
        val dismiss = { menuCollection = null }
        val sources = songs.mapNotNull { it.remoteMusic ?: it.alsoOn.firstOrNull() }
        val albumRadio = sources.firstNotNullOfOrNull { source -> source.row.albumId?.let { MusicKey(source.key.server, it) } }
        val artistRadio = sources.firstNotNullOfOrNull { source -> source.row.artistId?.let { MusicKey(source.key.server, it) } }
        val downloadKeys = sources.map(MusicSource::key)
        val play = listOf(
            MenuAction("Play", PlaitIcon.Play) { playQueue(songs, 0, shuffle = false) },
            MenuAction("Shuffle", PlaitIcon.Shuffle) { shuffleAll(songs) },
            MenuAction("Play next", PlaitIcon.SkipNext) { enqueue(songs, next = true, quoted) },
            MenuAction("Add to queue", PlaitIcon.QueueMusic) { enqueue(songs, next = false, quoted) },
        ).takeIf { songs.isNotEmpty() }.orEmpty()
        when {
            album != null -> CollectionActionsSheet(
                album.title, listOfNotNull(album.artist, songCount(songs.size)).joinToString(" · "), album.artUri,
                round = false, fallbackIcon = PlaitIcon.Album, onDismiss = dismiss,
                groups = listOf(
                    play,
                    listOfNotNull(
                        MenuAction("Add to playlist", PlaitIcon.AlbumAdd) { addingToPlaylist = songs.map(Track::id) },
                        albumRadio?.let { MenuAction("Start radio", PlaitIcon.Shuffle) { startRadio(it, RadioSeed.Album) } },
                        MenuAction("Download", PlaitIcon.Download) { downloadMusic(downloadKeys) }.takeIf { downloadKeys.isNotEmpty() },
                        album.artist?.let { "artist:$it" }?.takeIf { library?.artist(it) != null && collectionKey != it }?.let { k ->
                            MenuAction("Go to artist", PlaitIcon.Artist, chevron = true) { openCollection(k) }
                        },
                        MenuAction("Open album", PlaitIcon.Album, chevron = true) { openCollection(key) }.takeIf { collectionKey != key },
                        MenuAction("Find details", PlaitIcon.Search) { detailsTarget = DetailsTarget.album(album) }
                            .takeIf { songs.any { it.remoteMusic == null } },
                        MenuAction("Revert to file details", PlaitIcon.Restart) { revertDetails(DetailsTarget.album(album)) }
                            .takeIf { songs.any { it.overrideId != null } },
                    ),
                    // No delete for an album: songs are deleted one at a time from their own menu
                    listOf(MenuAction("Hide album from library", PlaitIcon.VisibilityOff) { hide(songs, quoted) }),
                ),
            )
            artist != null -> CollectionActionsSheet(
                artist.name, "${if (artist.albums == 1) "1 album" else "${artist.albums} albums"} · ${songCount(songs.size)}",
                songs.firstOrNull()?.uri, round = true, fallbackIcon = PlaitIcon.Artist, onDismiss = dismiss,
                groups = listOf(
                    play,
                    listOfNotNull(
                        MenuAction("Add to playlist", PlaitIcon.AlbumAdd) { addingToPlaylist = songs.map(Track::id) },
                        artistRadio?.let { MenuAction("Start radio", PlaitIcon.Shuffle) { startRadio(it, RadioSeed.Artist) } },
                        MenuAction("Open artist", PlaitIcon.Artist, chevron = true) { openCollection(key) }.takeIf { collectionKey != key },
                    ),
                    listOf(MenuAction("Hide artist from library", PlaitIcon.VisibilityOff) { hide(songs, quoted) }),
                ),
            )
            playlist?.smart != null -> {
                val entries = smartResults?.get(playlist.id)
                CollectionActionsSheet(
                    playlist.name, entries?.let { itemCount(it.size) } ?: "Updating…", null,
                    round = false, fallbackIcon = PlaitIcon.QueueMusic, onDismiss = dismiss,
                    groups = listOf(listOfNotNull(
                        MenuAction("Play", PlaitIcon.Play) { if (entries != null) playSmart(entries) }
                            .takeIf { !entries.isNullOrEmpty() && (screen != Screen.Collection || collectionKey != key) },
                        MenuAction("Edit rules", PlaitIcon.Edit) { openSmartEditor(playlist) },
                        MenuAction("Duplicate", PlaitIcon.Add) {
                            val duplicate = playlist.copy(id = PlaylistStore.newId(playlists), name = "${playlist.name} copy", builtin = null)
                            savePlaylists(playlists + duplicate)
                        },
                        MenuAction("Export as M3U8", PlaitIcon.Export) {
                            exporting = playlist
                            exportingSmart = entries
                            exportLauncher.launch(safePlaylistName(playlist.name) + ".m3u8")
                        }.takeIf { entries != null },
                        MenuAction("Delete playlist", PlaitIcon.Delete) { deletePlaylist(playlist) },
                    )),
                )
            }
            playlist != null -> CollectionActionsSheet(
                playlist.name, if (playlist.hasSpokenItems) itemCount(playlist.trackIds.size) else songCount(songs.size), songs.firstOrNull()?.uri,
                round = false, fallbackIcon = PlaitIcon.QueueMusic, onDismiss = dismiss,
                groups = listOf(
                    if (playlist.hasSpokenItems) emptyList() else play,
                    listOfNotNull(
                        MenuAction("Rename", PlaitIcon.Rename) { naming = NameRequest.Rename(playlist) },
                        MenuAction("Download", PlaitIcon.Download) { downloadMusic(downloadKeys) }.takeIf { downloadKeys.isNotEmpty() },
                        playlist.remote?.let { remote ->
                            val keep = remote.id in abs.server(remote.server)?.keepDownloaded.orEmpty()
                            MenuAction(if (keep) "Stop keeping downloaded" else "Keep this playlist downloaded", PlaitIcon.Download) {
                                scope.launch { abs.keepMusic(remote, !keep) }
                            }
                        },
                        MenuAction("Export as M3U", PlaitIcon.Export) {
                            exporting = playlist
                            exportLauncher.launch(safePlaylistName(playlist.name) + ".m3u8")
                        }.takeIf { songs.isNotEmpty() || playlist.hasSpokenItems },
                    ),
                    listOf(MenuAction("Delete playlist", PlaitIcon.Delete) { deletePlaylist(playlist) }),
                ),
            )
            else -> LaunchedEffect(key) { menuCollection = null }
        }
    }
    addingToPlaylist?.let { ids ->
        AddToPlaylistSheet(
            ids.size, playlists.filter { p -> p.smart == null && (p.remote == null || ids.all { remoteId(it, p.remote.server) != null }) }, onDismiss = { addingToPlaylist = null },
            includesSpoken = ids.any(::isSpokenPlaylistId),
            newPlaylist = {
                addingToPlaylist = null
                if (serverView.servers.any { it.type.music && ids.all { id -> remoteId(id, it.id) != null } }) playlistDestination = ids
                else naming = NameRequest.New(ids)
            },
        ) { p ->
            addingToPlaylist = null
            addToPlaylist(p, ids)
        }
    }
    naming?.let { request ->
        when (request) {
            is NameRequest.New -> PlaylistNameDialog(
                "New playlist", "", "Create", onDismiss = { naming = null },
            ) { name ->
                naming = null
                val destination = request.server
                if (destination != null) {
                    scope.launch {
                        try {
                            val remote = abs.createMusicPlaylist(destination, name, request.tracks.mapNotNull { remoteId(it, destination) })
                            openCollection("playlist:${podcastId("music-playlist", "${remote.server}:${remote.id}")}")
                            tell("Created “$name”")
                        } catch (e: CancellationException) { throw e }
                        catch (_: Exception) { tell("Couldn’t create the server playlist") }
                    }
                    return@PlaylistNameDialog
                }
                val created = createPlaylist(name, request.tracks)
                if (request.tracks.isEmpty()) {
                    openCollection(created.key)
                } else {
                    val count = if (created.hasSpokenItems) itemCount(request.tracks.size) else songCount(request.tracks.size)
                    tell("Saved $count to “$name”", "Open") { openCollection(created.key) }
                }
            }
            is NameRequest.Rename -> PlaylistNameDialog(
                "Rename playlist", request.playlist.name, "Rename", onDismiss = { naming = null },
            ) { name ->
                naming = null
                updatePlaylist(request.playlist.id) { it.copy(name = name) }
            }
        }
    }
    ratingTrack?.let { id ->
        key(id) {
            val source = library?.track(id)?.remoteMusic
            RatingSheet(id, onDismiss = { ratingTrack = null },
                initial = source?.row?.let { it.rating ?: if (it.favourite) 5 else null },
                saveRemote = if (source != null && abs.server(source.key.server)?.type == ServerType.Subsonic) ({
                    abs.rating(source.key, it)
                }) else null,
            ) {
                tell("Couldn’t save the rating")
            }
        }
    }
    infoTrack?.let { TrackInfoSheet(library?.track(it.id) ?: it, onDismiss = { infoTrack = null }) }
    lyricsTrack?.let { track ->
        val source = track.remoteMusic ?: track.alsoOn.firstOrNull()
        if (source != null) MusicLyricsSheet(abs, source.key, dismiss = { lyricsTrack = null })
    }
    playlistDestination?.let { ids ->
        PlaitScrollSheet({ playlistDestination = null }, title = "Save playlist to") {
            SettingsGroup(sidePadding = 0.dp) {
                row { SettingsRow("This device", onClick = { playlistDestination = null; naming = NameRequest.New(ids) }) }
                serverView.servers.filter { server -> server.type.music && ids.all { remoteId(it, server.id) != null } }.forEach { server ->
                    row { SettingsRow(server.name, icon = PlaitIcon.Server, onClick = {
                        playlistDestination = null
                        naming = NameRequest.New(ids, server.id)
                    }) }
                }
            }
        }
    }
    menuBookId?.let { id ->
        catalog?.book(id)?.let { book ->
            val details = book.detailsSource
            val fileTarget = AudioSaveTarget(details.file, book.metadata.copy(title = book.title, art = book.selectedCoverPath))
            BookMenu(
                book, bookStates?.get(id) ?: BookState(), dismiss = { menuBookId = null },
                options = if (screen == Screen.NowPlaying) null else ({
                    menuBookId = null
                    optionsBookId = id
                }),
                startOver = { menuBookId = null; playBook(book, startOver = true) },
                finish = if (screen != Screen.Book) ({ menuBookId = null; finishBook(book) }) else null,
                findDetails = if (book.serverKey == null) ({ menuBookId = null; detailsTarget = DetailsTarget.book(book) }) else null,
                findCover = if (book.serverKey == null) ({ menuBookId = null; coverBookId = book.id }) else null,
                bookmark = if (book.serverKey != null && player?.currentMediaItem?.bookId == id) ({
                    val item = abs.item(book.serverKey)
                    val track = player?.currentMediaItem?.bookPartIndex ?: 0
                    val position = (item?.tracks?.getOrNull(track)?.offset ?: 0) + (player?.currentPosition ?: 0)
                    menuBookId = null
                    scope.launch {
                        try {
                            abs.addBookmark(book.serverKey, "Bookmark at ${elapsedTime(position)}", position)
                            tell("Bookmark added")
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            tell("Couldn’t add the bookmark")
                        }
                    }
                }) else null,
                download = book.serverKey?.takeIf { screen != Screen.Book }?.let { key ->
                    if (key in serverView.downloads) null else
                        (if (key in serverView.downloaded) "Remove download" else "Download") to {
                            menuBookId = null
                            downloadServerItem(key)
                        }
                },
                saveToFile = if (book.parts.size == 1 && fileTarget.canSave && !savingFiles &&
                    runCatching { requireBookConsent(context, requireNotNull(fileTarget.fingerprint.path)) }.isSuccess) ({
                    menuBookId = null
                    requestFileSave(AudioSaveRequest(AudioSaveAction.Save, listOf(fileTarget)))
                }) else null,
                undoSave = if (!savingFiles && (details.file.id in audioSaveStatus.undoIds ||
                    details.file.path in audioSaveStatus.undoIds)) ({
                    menuBookId = null
                    requestFileSave(AudioSaveRequest(AudioSaveAction.Undo))
                }) else null,
                revertDetails = if (book.overrideId != null) ({
                    menuBookId = null
                    revertDetails(DetailsTarget.book(book))
                }) else null,
            )
        }
    }
    coverBookId?.let { id ->
        catalog?.book(id)?.let { book ->
            val fingerprint = book.detailsSource.file
            val writable = book.parts.size == 1 && AudioSaveTarget(fingerprint, TrackMetadata()).canSave && !savingFiles &&
                runCatching { requireBookConsent(context, requireNotNull(fingerprint.path)) }.isSuccess
            BookCoverSheet(book, { coverBookId = null }, saveToFile = if (writable) ({ path ->
                coverBookId = null
                requestFileSave(AudioSaveRequest(AudioSaveAction.Save, listOf(AudioSaveTarget(fingerprint, TrackMetadata(art = path)))))
            }) else null)
        }
    }
    optionsBookId?.let { id ->
        key(id) {
            val savedState = bookStates?.get(id) ?: BookState()
            val state = if (current?.bookId == id) savedState.copy(speedStep = kotlin.math.round(current.speed * 10).toInt()) else savedState
            BookOptionsSheet(state, dismiss = { optionsBookId = null }) { speed, silence ->
                optionsBookId = null
                player?.sendCustomCommand(PlaybackService.BOOK_OPTIONS, Bundle().apply {
                    putString(PlaybackService.BOOK_ID, id)
                    putInt(PlaybackService.SPEED_STEP, speed)
                    putBoolean(PlaybackService.SKIP_SILENCE, silence)
                })
            }
        }
    }
    if (showChapters && current != null && player != null && currentChapters.isNotEmpty()) {
        val position by livePosition(current, player, interactive)
        ChapterSheet(currentChapters, if (currentBook != null) current.partIndex else 0, position,
            dismiss = { showChapters = false }, partDurations = currentBook?.parts.orEmpty().map { it.duration },
            skipped = skippedSponsors,
        ) { chapter ->
            val index = if (currentBook == null) player.currentMediaItemIndex else currentBook?.let { player.indexOfBookPart(it, chapter.part) }
            if (index != null) player.seekTo(index, chapter.start)
            else currentBook?.let { playBook(it, chapter = chapter) }
            showChapters = false
        }
    }
    LaunchedEffect(current?.id, currentChapters.isEmpty()) {
        if (currentChapters.isEmpty()) showChapters = false
    }
    detailsTarget?.let { target ->
        key(target) {
            FindDetailsSheets(target, detailsFiles, dismiss = { detailsTarget = null }) { count, files ->
                detailsTarget = null
                tell(if (count == 1) "Updated details" else "Updated details for $count songs")
                if (files.isNotEmpty()) requestFileSave(AudioSaveRequest(AudioSaveAction.Save, files))
            }
        }
    }
    if (showAppleCountry) {
        AppleCountrySheet(appleCountry, close = { showAppleCountry = false }) { code ->
            AppleSettings.setCountry(context, code)
            appleCountry = code
            showAppleCountry = false
        }
    }
    if (podcastNew) PlaitScrollSheet({ podcastNew = false }, title = "New") {
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Subscribe", icon = PlaitIcon.Add, onClick = {
                podcastNew = false
                subscribeQuery = ""
                showSubscribe = true
            }) }
            row { SettingsRow("Import OPML", icon = PlaitIcon.Download, onClick = {
                podcastNew = false
                if (importOpmlRunning) tell("Importing subscriptions…")
                else importOpmlPicker.launch(arrayOf("text/x-opml", "application/x-opml+xml", "text/xml",
                    "application/xml", "text/plain", "application/octet-stream"))
            }) }
        }
    }
    if (newPlaylistSheet) {
        val missing = BuiltInPlaylist.entries.filter { builtin -> playlists.none { it.builtin == builtin.name } }
        NewPlaylistSheet(
            canRestore = missing.isNotEmpty(), dismiss = { newPlaylistSheet = false },
            newPlaylist = {
                newPlaylistSheet = false
                if (serverView.servers.any { it.type.music }) playlistDestination = emptyList()
                else naming = NameRequest.New(emptyList())
            },
            newSmart = { newPlaylistSheet = false; showSmartTemplates = true },
            importPlaylist = {
                newPlaylistSheet = false
                if (!granted) permission.launch(audioPermission)
                else if (!importing) importLauncher.launch(playlistTypes)
            },
            restore = {
                newPlaylistSheet = false
                var updated = playlists
                missing.forEach { preset -> updated += preset.create(PlaylistStore.newId(updated)) }
                savePlaylists(updated)
            },
        )
    }
    if (showSmartTemplates) SmartTemplateSheet({ showSmartTemplates = false }, editorSuggestions) {
        showSmartTemplates = false
        editorReturn = Screen.Library
        smartEditor = it
        screen = Screen.SmartEditor
    }
    val sortView = if (screen == Screen.Collection && collectionGenre != null) "Genre songs" else musicView.name
    if (showMusicSort) MusicSortSheet(savedSorts.getValue(sortView), { showMusicSort = false }) {
        if (sortView != "Genre songs" && QuickFilter.MostPlayed in musicSearch.selected) musicSearch.toggle(QuickFilter.MostPlayed)
        saveMusicSort(sortView, it)
    }
    if (showFilterOptions) {
        val canSort = screen != Screen.Search && (sortView == "Genre songs" || section == LibrarySection.Music && musicView != MusicView.Genres)
        FilterOptionsSheet(dismiss = { showFilterOptions = false }, sort = if (canSort) ({
            showFilterOptions = false
            showMusicSort = true
        }) else null) {
            showFilterOptions = false
            val search = if (screen == Screen.Search) globalSearch else when (section) {
                LibrarySection.Music -> musicSearch
                LibrarySection.Books -> bookSearch
                LibrarySection.Podcasts -> podcastSearch
                LibrarySection.Playlists -> playlistSearch
            }
            val criteria = search.criteria
            val media = when (if (screen == Screen.Search) searchOnly else section) {
                LibrarySection.Music -> MediaKind.Music
                LibrarySection.Books -> MediaKind.Book
                LibrarySection.Podcasts -> MediaKind.Podcast
                LibrarySection.Playlists, null -> null
            }
            val rules = if (collectionGenre != null && screen == Screen.Collection) listOf(
                FilterRule.Type(setOf(MediaKind.Music)), FilterRule.Text(TextField.Genre, TextOperator.Is, collectionGenre.name),
            ) else criteria.ruleSet.rules + listOfNotNull(media?.let { FilterRule.Type(setOf(it)) })
            val sort = if (criteria.mostPlayedFirst) SmartSort(SmartField.Played, SmartDirection.Descending) else SmartSort()
            openSmartEditor(filters = FilterRuleSet(rules), sort = sort)
        }
    }
    if (choosePodcastFolder) PodcastFolderPicker(
        { choosePodcastFolder = false }, tree = { choosePodcastFolder = false; podcastTreePicker.launch(null) },
        path = { path -> choosePodcastFolder = false; setPodcastFolders(podcastFolders.copy(folders = podcastFolders.folders + PodcastFolder(path))) },
    )
    podcastTrack?.let { track ->
        ClassifyPodcastSheet(track, { podcastTrack = null },
            folder = { path -> setPodcastFolders(podcastFolders.copy(folders = podcastFolders.folders + PodcastFolder(path))); podcastTrack = null },
            file = {
                setPodcastFolders(podcastFolders.copy(files = podcastFolders.files + ((track.path ?: track.id) to track.title)))
                podcastTrack = null
            })
    }
    if (showSubscribe) {
        PodcastSubscribeSheet(podcasts, initialQuery = subscribeQuery, dismiss = { showSubscribe = false }) { added ->
            showSubscribe = false
            tell(if (added) "Subscribed" else "You’re already subscribed to this show")
        }
    }
    if (showPodcastInterval) {
        PodcastIntervalSheet(podcastHours, { showPodcastInterval = false }) { hours ->
            showPodcastInterval = false
            scope.launch {
                try {
                    podcasts.refreshInterval(hours)
                    podcastHours = hours
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    tell("Couldn’t update the refresh interval")
                }
            }
        }
    }
    queueBookId?.let { id ->
        catalog?.book(id)?.let { book ->
            val owner = QueueOwner(MediaKind.Book, id)
            val queued = alreadyQueued(player?.queueItems().orEmpty().map(MediaItem::queueOwner), owner)
            QueueOptionsSheet(book.title, queued, currentOwner == owner, dismiss = { queueBookId = null },
                queue = { next, move ->
                    queueBookId = null
                    val state = bookStates?.get(id) ?: BookState()
                    val (part, offset) = book.resume(state)
                    enqueueSpoken(book.items().drop(part), offset, state.speedStep, state.skipSilence, next, move)
                },
                addToPlaylist = {
                    queueBookId = null
                    addingToPlaylist = book.parts.map { part -> QueueItemRef(owner, part.id).playlistId() }
                },
            )
        }
    }
    rareEpisodeId?.let { id ->
        podcastCatalog?.episode(id)?.let { episode ->
            PlaitScrollSheet({ rareEpisodeId = null }, title = episode.title) {
                SettingsGroup(sidePadding = 0.dp) {
                    row { SettingsRow("Go to show", icon = PlaitIcon.Podcasts, onClick = {
                        rareEpisodeId = null
                        openPodcastShow(episode.showId)
                    }) }
                    if (episode.id == lookupEpisode?.id && youtubeMatches.isNotEmpty()) row {
                        SettingsRow("Download ad-free (ytdlnis)", icon = PlaitIcon.Download, onClick = {
                            rareEpisodeId = null
                            val single = youtubeMatches.singleOrNull()
                            if (single == null) videoChoices = episode.id to youtubeMatches else sendToYtdlnis(episode.id, single)
                        })
                    }
                }
            }
        }
    }
    menuEpisodeId?.let { id ->
        podcastCatalog?.episode(id)?.let { episode ->
            val show = podcastCatalog?.show(episode.showId)
            val owner = QueueOwner(MediaKind.Podcast, episode.id.toString())
            val queued = alreadyQueued(player?.queueItems().orEmpty().map { canonicalQueueOwner(it.queueOwner) }, owner)
            QueueOptionsSheet(episode.title, queued, currentOwner == owner, dismiss = { menuEpisodeId = null },
                queue = { next, move ->
                    menuEpisodeId = null
                    if (show != null) enqueueSpoken(listOf(episode.mediaItem(show)), episode.resumeOffset,
                        show.settings.speedStep, show.settings.skipSilence, next, move)
                },
                addToPlaylist = {
                    menuEpisodeId = null
                    addingToPlaylist = listOf("podcast:${episode.id}")
                },
            ) {
                PodcastEpisodeMenuRows(
                    episode,
                    notes = if (screen != Screen.PodcastEpisode && (episode.notes.isNotBlank() || episode.mayHaveChapters)) ({
                        menuEpisodeId = null
                        notesEpisodeId = id
                    }) else null,
                    serverDownload = episode.serverKey?.takeIf { screen != Screen.PodcastEpisode }?.let { key ->
                        if (key in serverView.downloads) null else
                            (if (key in serverView.downloaded) "Remove download" else "Download") to {
                                menuEpisodeId = null
                                downloadServerItem(key)
                            }
                    },
                    adFree = if (screen != Screen.PodcastEpisode && episode.id == lookupEpisode?.id && youtubeMatches.isNotEmpty()) ({
                        menuEpisodeId = null
                        val single = youtubeMatches.singleOrNull()
                        if (single == null) videoChoices = episode.id to youtubeMatches
                        else sendToYtdlnis(episode.id, single)
                    }) else null,
                    download = { menuEpisodeId = null; changeEpisodeDownload(episode, remove = false) },
                    remove = { menuEpisodeId = null; changeEpisodeDownload(episode, remove = true) },
                    mark = { state -> menuEpisodeId = null; markEpisode(episode, state) },
                    daily = screen != Screen.PodcastEpisode,
                )
            }
        }
    }
    notesEpisodeId?.let { id ->
        podcastCatalog?.episode(id)?.let { episode ->
            val show = podcastCatalog?.show(episode.showId)
            PodcastNotes(episode, show?.validators?.url ?: show?.feedUrl, dismiss = { notesEpisodeId = null }) {
                notesEpisodeId = null
                playEpisode(episode, chapter = it)
            }
        }
    }
    if (sourcePicker) PlaitScrollSheet({ sourcePicker = false }, title = "Source") {
        val choosingMusic = searchSourceMusic ?: (section == LibrarySection.Music)
        val selected = if (choosingMusic) musicSource else bookSource
        val sources = listOf(null to "All", "device" to "This device") +
            serverView.servers.filter { it.type.music == choosingMusic }.map { it.id to it.name }
        SettingsGroup(sidePadding = 0.dp) {
            sources.forEach { (id, name) -> row {
                SettingsRow(name, icon = if (id == selected) PlaitIcon.Check else null, onClick = {
                    if (choosingMusic) musicSource = id else bookSource = id
                    sourcePicker = false
                })
            } }
        }
    }
    if (showAddServer) AbsSignInSheet(abs, serverView.servers.firstOrNull { it.id == serverSignInId },
        dismiss = { showAddServer = false }) {
        showAddServer = false
        serversChanged++
    }
    serverView.servers.firstOrNull { it.id == activeServerId }?.let { server ->
        var remembered by remember(server.id) { mutableStateOf(false) }
        LaunchedEffect(server.id) {
            remembered = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { abs.remembers(server) }
        }
        AbsServerSheet(server, remembered, dismiss = { activeServerId = null },
            toggle = { library, enabled -> scope.launch { abs.enabled(server.id, library, enabled); if (enabled) serversChanged++ } },
            signin = {
                activeServerId = null
                serverSignInId = server.id
                showAddServer = true
            },
            forget = { scope.launch { abs.forget(server); remembered = false } },
            certificate = serverView.certificates[server.id],
            trust = { scope.launch { abs.trust(server.id, it); serversChanged++ } },
            quality = { wifi, setting -> scope.launch { abs.quality(server.id, wifi, setting) } },
            signout = {
                activeServerId = null
                if (bookSource == server.id) bookSource = null
                if (musicSource == server.id) musicSource = null
                scope.launch { abs.signOut(server); ArtworkCache.clear() }
            })
    }
    videoChoices?.let { (episode, videos) ->
        YouTubeCandidatesSheet(videos, dismiss = { videoChoices = null }) {
            videoChoices = null
            sendToYtdlnis(episode, it)
        }
    }
    editYoutubeShow?.let { show ->
        YouTubeChannelSheet(ytdlnisPrefs.getString("channel:$show", "").orEmpty(), dismiss = { editYoutubeShow = null }) { channel ->
            ytdlnisPrefs.edit().putString("channel:$show", channel).apply()
            channelRevision++
            editYoutubeShow = null
        }
    }
    if (showYtdlnisNotice && interactive) {
        val dismiss = {
            ytdlnisPrefs.edit().putBoolean("noticeSeen", true).apply()
            showYtdlnisNotice = false
        }
        PlaitScrollSheet(dismiss, title = "SponsorBlock in ytdlnis") {
            NoticeCard(Tone.Neutral) {
                Text("ytdlnis decides whether to remove sponsors or mark them as chapters. If you mark them, turn on Skip marked segments in Listen to skip them during playback.",
                    Modifier.padding(12.dp))
            }
            PlaitFilledButton(onClick = dismiss) { Text("Done") }
        }
    }
    optionsShowId?.let { id ->
        podcastCatalog?.show(id)?.let { show ->
            key(id) {
                PodcastShowOptions(
                    show, dismiss = { optionsShowId = null },
                    save = { settings ->
                        optionsShowId = null
                        scope.launch {
                            try {
                                if (show.serverName == null) podcasts.settings(id, settings)
                                else abs.options(id, settings)
                                player?.sendCustomCommand(PlaybackService.PODCAST_OPTIONS, Bundle().apply {
                                    putLong(PlaybackService.SHOW_ID, id)
                                    putInt(PlaybackService.SPEED_STEP, settings.speedStep)
                                    putBoolean(PlaybackService.SKIP_SILENCE, settings.skipSilence)
                                })
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                tell("Couldn’t save show settings")
                            }
                        }
                    },
                    channel = ytdlnisPrefs.getString("channel:$id", null),
                    editChannel = if (show.serverName == null) ({
                        optionsShowId = null
                        editYoutubeShow = id
                    }) else null,
                    unsubscribe = if (screen == Screen.PodcastShow && !show.localOnly && show.serverName == null) ({ optionsShowId = null; removeShowId = id }) else null,
                )
            }
        }
    }
    deletingRemote?.let { playlist ->
        val server = playlist.sourceName.orEmpty()
        PlaitDialog("Delete from $server?", "Delete", { deletingRemote = null; deletePlaylist(playlist, confirmed = true) },
            { deletingRemote = null }, destructive = true) {
            Text("“${playlist.name}” will be deleted from $server.")
        }
    }
    removeShowId?.let { id ->
        PlaitDialog("Unsubscribe?", "Unsubscribe", {
            removeShowId = null
            scope.launch {
                try {
                    val playing = currentEpisode?.takeIf { it.showId == id }
                    if (playing != null && playing.localUri != null &&
                        !episodeCommand(PlaybackService.RELEASE_EPISODE_DOWNLOAD, playing.id)
                    ) {
                        tell("Couldn’t release the download")
                        return@launch
                    } else if (playing != null) {
                        player?.stop()
                        player?.clearMediaItems()
                    }
                    podcasts.removeShow(id)
                    screen = Screen.Library
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    tell("Couldn’t unsubscribe")
                }
            }
        }, { removeShowId = null }, destructive = true) {
            Text("This removes the show, its saved progress, and its downloads.")
        }
    }
    if (showSleep) {
        SleepSheet(sleepTimer, current?.isSpoken == true, currentChapters.isNotEmpty(), onDismiss = { showSleep = false }) {
            setSleep(it)
            showSleep = false
        }
    }
}

@Composable
private fun OffloadBadge() {
    StateChip(
        "HDC", Tone.Accent,
        Modifier.padding(end = 4.dp).semantics { contentDescription = "Hardware audio offload active" },
    )
}

@Composable
private fun OffloadSettings() {
    val scope = rememberCoroutineScope()
    var results by remember { mutableStateOf<List<OffloadResult>?>(null) }
    var checking by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    SectionLabel("Hardware audio offload")
    PlaitCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "Check stereo support at 44.1 and 48 kHz for the current media output. Recheck after switching audio outputs.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            PlaitFilledButton(enabled = !checking, onClick = {
                checking = true
                failed = false
                results = null
                scope.launch {
                    try {
                        results = checkAudioOffload()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: RuntimeException) {
                        failed = true
                    } finally {
                        checking = false
                    }
                }
            }) { Text(if (checking) "Checking…" else if (results == null) "Check support" else "Check again") }
            if (failed) Text("Couldn’t check offload support.", color = MaterialTheme.colorScheme.error)
        }
    }
    results?.let { checked ->
        SectionLabel(if (checked.any { it.supportedRates.isNotEmpty() }) "Offload support by format"
            else "No offload support reported for these formats")
        SettingsGroup(inset = 14.dp) {
            checked.forEach { result ->
                row {
                    SettingsRow(
                        result.codec,
                        subtitle = if (result.supportedRates.isEmpty()) "Unavailable at the tested rates"
                        else result.supportedRates.joinToString(" / ", postfix = " kHz"),
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
internal fun LibraryMessage(
    title: String,
    explanation: String,
    action: String? = null,
    onAction: () -> Unit = {},
    openSettings: (() -> Unit)? = null,
    icon: Int = PlaitIcon.Music,
) {
    PlaitCard(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TonalTile(icon, size = 48.dp)
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(explanation, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (action != null) PlaitFilledButton(onClick = onAction) { Text(action) }
            if (openSettings != null) PlaitTonalButton(onClick = openSettings) { Text("Open app settings") }
        }
    }
}

// Use the applied sort as the list identity so its position resets when the reordered rows arrive.
private data class SortedMusic(
    val sort: SmartSort,
    val songs: List<MusicGroup<Track>> = emptyList(),
    val albums: List<MusicGroup<Album>> = emptyList(),
    val artists: List<MusicGroup<Artist>> = emptyList(),
    val genres: List<MusicGenre> = emptyList(),
)

private fun LazyListScope.groupedTracks(
    groups: List<MusicGroup<Track>>, currentId: String?, longPress: (Int) -> Unit, play: (Int) -> Unit,
) {
    for (group in groups) {
        group.label?.let { label -> stickyHeader(key = "group:${group.start}") { MusicGroupHeader(label) } }
        trackItems(group.entries, currentId, numbered = false,
            longPress = { longPress(it + group.start) }, play = { play(it + group.start) })
    }
}

/** Rows of songs as one continuous card; album pages show track numbers instead of art. */
private fun LazyListScope.trackItems(
    tracks: List<Track>,
    currentId: String?,
    numbered: Boolean,
    longPress: (Int) -> Unit,
    reorder: ReorderState? = null,
    move: (from: Int, to: Int) -> Unit = { _, _ -> },
    play: (Int) -> Unit,
) {
    // With [reorder] (a playlist, where a song may appear twice) rows are keyed by position
    itemsIndexed(tracks, key = { index, track -> if (reorder != null) "row:$index" else track.id }) { index, track ->
        val colors = MaterialTheme.colorScheme
        val selected = track.id == currentId
        val rowKey: Any = if (reorder != null) "row:$index" else track.id
        PlaitGroupedRow(index, tracks.lastIndex, if (reorder != null) Modifier.reorderRow(reorder, rowKey) else Modifier, selected = selected) {
            ListRow(
                title = track.title,
                subtitle = if (numbered) track.artist else listOfNotNull(track.artist, track.album).joinToString(" · ").ifEmpty { null },
                lead = {
                    when {
                        selected -> TonalTile(PlaitIcon.Play)
                        numbered -> Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                            Text(
                                if (track.trackNumber > 0) "${track.trackNumber % 1000}" else "–",
                                style = MaterialTheme.typography.titleMedium, color = colors.onSurfaceVariant,
                            )
                        }
                        else -> CoverArt(track.coverUri)
                    }
                },
                meta = if (track.duration > 0) elapsedTime(track.duration) else null,
                emphasized = selected,
                modifier = Modifier.combinedClickable(
                    onClickLabel = "Play", onLongClickLabel = "Song options",
                    onLongClick = { longPress(index) }, onClick = { play(index) },
                ),
                trailing = if (reorder != null) {
                    {
                        DragHandle(
                            reorder, rowKey,
                            moveUp = if (index > 0) ({ move(index, index - 1) }) else null,
                            moveDown = if (index < tracks.lastIndex) ({ move(index, index + 1) }) else null,
                        )
                    }
                } else null,
            )
        }
    }
}

@Composable
private fun AlbumGrid(groups: List<MusicGroup<Album>>, modifier: Modifier, state: LazyGridState, longPress: (Album) -> Unit, open: (Album) -> Unit) {
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), modifier.fillMaxWidth(), state = state,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            val count = groups.sumOf { it.entries.size }
            SectionLabel(when (count) { 0 -> "No matching albums"; 1 -> "1 album"; else -> "$count albums" })
        }
        for (group in groups) {
            group.label?.let { label -> stickyHeader(key = "group:${group.start}") { MusicGroupHeader(label) } }
            items(group.entries, key = { it.key }) { album ->
                Column(
                    Modifier.clip(MaterialTheme.shapes.large)
                        .combinedClickable(onLongClickLabel = "Album options", onLongClick = { longPress(album) }) { open(album) }
                        .padding(bottom = 4.dp),
                ) {
                    CoverArt(
                        album.artUri, Modifier.fillMaxWidth().aspectRatio(1f), size = null,
                        shape = MaterialTheme.shapes.large, px = 400, fallbackIcon = PlaitIcon.Album,
                    )
                    Text(album.title, Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp),
                        style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        listOfNotNull(album.artist, songCount(album.tracks.size)).joinToString(" · "),
                        Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistList(groups: List<MusicGroup<Artist>>, modifier: Modifier, state: LazyListState, longPress: (Artist) -> Unit, open: (Artist) -> Unit) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        item("count") {
            val count = groups.sumOf { it.entries.size }
            SectionLabel(when (count) { 0 -> "No matching artists"; 1 -> "1 artist"; else -> "$count artists" })
        }
        for (group in groups) {
            group.label?.let { label -> stickyHeader(key = "group:${group.start}") { MusicGroupHeader(label) } }
            itemsIndexed(group.entries, key = { _, a -> a.key }) { index, artist ->
                PlaitGroupedRow(index, group.entries.lastIndex) {
                    ListRow(
                        title = artist.name,
                        subtitle = "${if (artist.albums == 1) "1 album" else "${artist.albums} albums"} · ${songCount(artist.tracks.size)}",
                        lead = { CoverArt(artist.tracks.first().coverUri, shape = CircleShape, fallbackIcon = PlaitIcon.Artist) },
                        modifier = Modifier.combinedClickable(
                            onLongClickLabel = "Artist options", onLongClick = { longPress(artist) }, onClick = { open(artist) },
                        ),
                        trailing = { PlaitIcon(PlaitIcon.ChevronRight, null, Modifier.size(20.dp), colors.onSurfaceVariant) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PlaylistList(
    playlists: List<Playlist>, library: Library?, smartResults: Map<Long, List<SmartEntry>>?,
    modifier: Modifier, state: LazyListState, longPress: (Playlist) -> Unit, open: (Playlist) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    LazyColumn(modifier.fillMaxWidth(), state = state, contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        item("count") {
            SectionLabel(when (playlists.size) {
                0 -> "No matching playlists"
                1 -> "1 playlist"
                else -> "${playlists.size} playlists"
            })
        }
        itemsIndexed(playlists, key = { _, p -> p.key }) { index, playlist ->
            val songs = remember(playlist, library) { playlist.tracks(library) }
            PlaitGroupedRow(index, playlists.lastIndex) {
                ListRow(
                    title = playlist.name,
                    subtitle = if (playlist.sourceName != null) "${playlist.sourceName} · ${songCount(playlist.trackIds.size)}"
                    else if (playlist.smart != null) {
                        smartResults?.get(playlist.id)?.let { itemCount(it.size) } ?: "Updating…"
                    } else if (playlist.hasSpokenItems) itemCount(playlist.trackIds.size)
                    else listOf(songCount(songs.size), elapsedTime(songs.sumOf { it.duration })).joinToString(" · "),
                    lead = { CoverArt(songs.firstOrNull()?.coverUri, fallbackIcon = PlaitIcon.QueueMusic) },
                    modifier = Modifier.combinedClickable(
                        onLongClickLabel = "Playlist options", onLongClick = { longPress(playlist) }, onClick = { open(playlist) },
                    ),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (playlist.smart != null) StateChip("Smart", Tone.Accent)
                            PlaitIcon(PlaitIcon.ChevronRight, null, Modifier.size(20.dp), colors.onSurfaceVariant)
                        }
                    },
                )
            }
        }
    }
}

@Composable
private fun CollectionHeader(
    title: String,
    subtitle: String,
    art: Uri?,
    round: Boolean,
    fallbackIcon: Int,
    play: () -> Unit,
    shuffle: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CoverArt(
            art, size = 200.dp, shape = if (round) CircleShape else RoundedCornerShape(24.dp), px = 600,
            fallbackIcon = fallbackIcon,
        )
        Text(title, Modifier.padding(top = 8.dp), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center,
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center)
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            PlaitFilledButton(onClick = play, enabled = subtitle.isNotEmpty()) {
                PlaitIcon(PlaitIcon.Play, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Play")
            }
            PlaitTonalButton(onClick = shuffle) {
                PlaitIcon(PlaitIcon.Shuffle, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Shuffle")
            }
        }
    }
}

@Composable
internal fun MiniPlayer(
    playback: Playback,
    player: Player?,
    interactive: Boolean,
    canResume: Boolean,
    openPlayer: () -> Unit,
    togglePlayback: () -> Unit,
    insetBottom: Boolean,
    height: Dp,
    fraction: Float,
) {
    val colors = MaterialTheme.colorScheme
    val position by livePosition(playback, player, interactive)
    Box(Modifier.fillMaxWidth().background(colors.surfaceContainerLow)
        .then(if (insetBottom) Modifier.navigationBarsPadding() else Modifier)) {
        if (playback.duration > 0) {
            val elapsed = (position.toFloat() / playback.duration).coerceIn(0f, 1f)
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(2.dp).background(colors.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth(elapsed).fillMaxHeight().background(colors.primary))
            }
        }
        Row(
            Modifier.fillMaxWidth().height(height).testTag("mini_player").clickable(onClick = openPlayer).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(playback.artUri, size = (40f - 8f * fraction).dp,
                fallbackIcon = when {
                    playback.episodeId != null -> PlaitIcon.Podcasts
                    playback.bookId != null -> PlaitIcon.Book
                    else -> PlaitIcon.Music
                },
                embeddedAudio = playback.bookId != null)
            Column(Modifier.weight(1f)) {
                Text(playback.title.ifBlank { "Now playing" }, style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = when {
                    playback.failed -> "Can’t play this file"
                    canResume -> "Resume at ${elapsedTime(playback.position)}"
                    else -> playback.artist ?: "Now playing"
                }
                if (fraction < .75f) Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            ActionTile(
                if (playback.playRequested) PlaitIcon.Pause else PlaitIcon.Play,
                when {
                    playback.playRequested -> "Pause"
                    canResume -> "Resume playback"
                    else -> "Play"
                },
                primary = true, enabled = player != null, onClick = togglePlayback,
            )

        }
    }
}

private const val JUMP_MS = 10_000L

@Composable
internal fun NowPlaying(
    playback: Playback,
    player: Player?,
    interactive: Boolean,
    sleepTimer: SleepTimer,
    modifier: Modifier,
    togglePlayback: () -> Unit,
    openSleep: () -> Unit,
    openQueue: () -> Unit,
    openChapters: (() -> Unit)?,
    openRate: (() -> Unit)?,
    book: Audiobook?,
    chapters: List<Chapter>,
    offloadActive: Boolean,
    skipSilence: Boolean,
    landscape: Boolean,
    openBookOptions: () -> Unit,
    openAlbum: (() -> Unit)?,
) {
    val isBook = playback.bookId != null
    val isSpoken = playback.isSpoken
    val offloadReason = when {
        !isSpoken || offloadActive -> null
        playback.speed != 1f -> "HDC is off while speed isn’t 1×"
        skipSilence -> "HDC is off while skip silence is on"
        else -> null
    }
    val supportsOffload = if (offloadReason != null) {
        val format = playback.audioFormat
        val supported by produceState(false, format) {
            value = format?.let { runCatching { checkAudioOffload(it) }.getOrDefault(false) } == true
        }
        supported
    } else false
    val backMs = if (isSpoken) 15_000L else JUMP_MS
    val forwardMs = if (isSpoken) 30_000L else JUMP_MS
    val backIcon = if (isSpoken) PlaitIcon.Replay else PlaitIcon.Replay10
    val forwardIcon = if (isSpoken) PlaitIcon.Forward30 else PlaitIcon.Forward10
    val durations = remember(book) { book?.parts?.map { it.duration }.orEmpty() }
    val colors = MaterialTheme.colorScheme
    val positionState = livePosition(playback, player, interactive)
    var position by positionState
    var seekFraction by remember(playback.id) { mutableStateOf<Float?>(null) }
    val duration = playback.duration
    val canSeek = player != null && duration > 0 && playback.seekable
    val fraction = seekFraction ?: (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)

    val isEpisode = playback.episodeId != null
    val availableChapters = if (book != null && player != null) chapters.filter { player.indexOfBookPart(book, it.part) != null } else chapters
    val navigation = chapterNavigation(availableChapters, if (book == null) 0 else playback.partIndex, position)
    val chapter = navigation.current
    val chapterImage = chapter?.image?.let { address ->
        key(address) {
            val context = LocalContext.current
            val image by produceState<Uri?>(null, address) {
                value = PodcastArtwork.chapter(context, address)?.let(Uri::fromFile)
            }
            image
        }
    }
    val showNavigation = !isEpisode || playback.smartQueue || playback.mixedQueue || chapters.isNotEmpty()
    val hasPrevious = showNavigation && if (chapters.isEmpty()) playback.previous else navigation.previous != null
    val hasNext = showNavigation && if (chapters.isEmpty()) playback.next else navigation.next != null

    fun previous() {
        val previous = navigation.previous
        if (previous != null && player != null) {
            val index = if (book == null) player.currentMediaItemIndex else book.let { player.indexOfBookPart(it, previous.part) }
            if (index != null) player.seekTo(index, previous.start)
        }
        else if (chapters.isEmpty()) player?.seekToPrevious()
    }

    fun next() {
        val next = navigation.next
        if (next != null && player != null) {
            val index = if (book == null) player.currentMediaItemIndex else book.let { player.indexOfBookPart(it, next.part) }
            if (index != null) player.seekTo(index, next.start)
        }
        else if (chapters.isEmpty()) player?.seekToNextMediaItem()
    }

    // Double taps use the same jump intervals as the transport buttons.
    var jump by remember { mutableStateOf<Pair<Int, Int>?>(null) } // direction, seconds so far
    var jumpStamp by remember { mutableLongStateOf(0L) }
    LaunchedEffect(jumpStamp) {
        if (jump != null) {
            delay(800)
            jump = null
        }
    }
    fun jumpBy(direction: Int) {
        val activePlayer = player ?: return
        if (!canSeek) return
        val amount = if (direction < 0) backMs else forwardMs
        val delta = direction * amount
        val part = playback.partIndex
        val bookTarget = if (book != null && part in durations.indices) {
            val (targetPart, offset) = bookJump(durations, part, activePlayer.currentPosition, delta)
            activePlayer.indexOfBookPart(book, targetPart)?.let { it to offset }
        } else null
        val (index, target) = bookTarget ?: (activePlayer.currentMediaItemIndex to (activePlayer.currentPosition + delta).coerceIn(0, duration))
        activePlayer.seekTo(index, target)
        position = target
        val previous = jump
        jump = direction to (if (previous?.first == direction) previous.second else 0) + (amount / 1000).toInt()
        jumpStamp = SystemClock.uptimeMillis()
    }

    val artwork: @Composable (Modifier) -> Unit = { artworkModifier ->
        var dragTotal by remember { mutableFloatStateOf(0f) }
        // The gesture handlers outlive a recomposition: always call the latest actions
        val tap by rememberUpdatedState(togglePlayback)
        val doubleTap by rememberUpdatedState<(Int) -> Unit> { jumpBy(it) }
        val swipePrevious by rememberUpdatedState<() -> Unit> { previous() }
        val swipeNext by rememberUpdatedState<() -> Unit> { next() }
        Box(
            artworkModifier
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tap() },
                        onDoubleTap = { doubleTap(if (it.x < size.width / 2f) -1 else 1) },
                    )
                }
                .pointerInput(player, hasNext, hasPrevious) {
                    // Swipe the art sideways to move within the queue or chapter list.
                    detectHorizontalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onDragEnd = {
                            val threshold = size.width / 4f
                            when {
                                dragTotal < -threshold && hasNext -> swipeNext()
                                dragTotal > threshold && hasPrevious -> swipePrevious()
                            }
                            dragTotal = 0f
                        },
                        onDragCancel = { dragTotal = 0f },
                    ) { change, amount ->
                        change.consume()
                        dragTotal += amount
                    }
                }
                .semantics {
                    contentDescription = if (isSpoken) {
                        "Tap to play or pause, double tap left to go back 15 seconds or right to go forward 30 seconds"
                    } else {
                        "Album art. Tap to play or pause, double tap a side to jump 10 seconds, swipe for another song"
                    }
                },
        ) {
            CoverArt(
                chapterImage ?: playback.artUri, Modifier.fillMaxSize().graphicsOffset(dragTotal), size = null,
                shape = RoundedCornerShape(28.dp), px = 1024,
                fallbackIcon = when {
                    playback.episodeId != null -> PlaitIcon.Podcasts
                    isBook -> PlaitIcon.Book
                    else -> PlaitIcon.Music
                },
                embeddedAudio = isBook,
            )
            val hint = jump
            androidx.compose.animation.AnimatedVisibility(
                hint != null, Modifier.align(if ((hint?.first ?: 1) < 0) Alignment.CenterStart else Alignment.CenterEnd)
                    .padding(horizontal = 20.dp),
                enter = fadeIn(), exit = fadeOut(),
            ) {
                val shown = hint ?: (1 to 10)
                Row(
                    Modifier.background(Color.Black.copy(alpha = 0.55f), CircleShape).padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    PlaitIcon(if (shown.first < 0) backIcon else forwardIcon, null, tint = Color.White)
                    Text("${if (shown.first < 0) "−" else "+"}${shown.second} s", color = Color.White,
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }

    }
    val controls: @Composable ColumnScope.() -> Unit = {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(playback.title.ifBlank { "Untitled track" }, Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (offloadActive) OffloadBadge()
            }
            val byline = if (isBook) {
                listOfNotNull(playback.artist, book?.narrator?.let { "Narrated by $it" }).joinToString(" · ")
            } else listOfNotNull(playback.artist, playback.album).joinToString(" · ")
            if (byline.isNotEmpty()) Text(
                byline,
                Modifier.then(if (openAlbum != null) Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = openAlbum) else Modifier),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        Column(Modifier.fillMaxWidth()) {
            if (chapter != null) {
                Text(chapter.title, style = MaterialTheme.typography.titleSmall, color = colors.onSurfaceVariant)
            }
            PlaitSlider(
                value = fraction,
                onValueChange = { seekFraction = it },
                onValueChangeFinished = {
                    seekFraction?.let {
                        val target = (it * duration).toLong()
                        player?.seekTo(target)
                        position = target
                    }
                    seekFraction = null
                },
                enabled = canSeek,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Playback position" },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(elapsedTime((fraction * duration).toLong()), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant)
                Text("−" + elapsedTime(duration - (fraction * duration).toLong()), style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant)
            }
            if (isBook && book != null && chapters.isEmpty() && duration > 600_000L) {
                val marks = ((duration - 1) / 600_000L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                LazyRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(marks) { index ->
                        val time = (index + 1L) * 600_000L
                        PlaitActionChip(elapsedTime(time), {
                            player?.seekTo(time)
                            position = time
                        })
                    }
                }
            }
        }

        val canResume = !playback.playRequested && !playback.failed && player?.playbackState != Player.STATE_ENDED
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (showNavigation) ActionTile(
                PlaitIcon.SkipPrevious, if (isBook || chapters.isNotEmpty()) "Previous chapter" else "Previous or restart",
                enabled = player != null && hasPrevious, onClick = ::previous,
            )
            ActionTile(backIcon, "Back ${backMs / 1000} seconds", enabled = canSeek) { jumpBy(-1) }
            ActionTile(
                if (playback.playRequested) PlaitIcon.Pause else PlaitIcon.Play,
                when {
                    playback.playRequested -> "Pause"
                    canResume -> "Resume playback"
                    else -> "Play"
                },
                primary = true, enabled = player != null, size = 72, onClick = togglePlayback,
            )
            ActionTile(forwardIcon, "Forward ${forwardMs / 1000} seconds", enabled = canSeek) { jumpBy(1) }
            if (showNavigation) ActionTile(
                PlaitIcon.SkipNext, if (isBook || chapters.isNotEmpty()) "Next chapter" else if (playback.smartQueue || playback.mixedQueue) "Next item" else "Next song",
                enabled = player != null && hasNext, onClick = ::next,
            )
        }

        val live = player?.currentMediaItem != null
        Row(Modifier.fillMaxWidth().testTag("np_action_row"),
            horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
            PlaitLabelTile("Queue", PlaitIcon.QueueMusic, openQueue, Modifier.testTag("np_action_queue"), enabled = live)
            openChapters?.let { PlaitLabelTile("Chapters", PlaitIcon.List, it, Modifier.testTag("np_action_chapters")) }
            if (!isSpoken) PlaitLabelTile("Rate", PlaitIcon.Star, openRate ?: {}, Modifier.testTag("np_action_rate"), enabled = openRate != null)
            PlaitLabelTile("Sleep", PlaitIcon.Bedtime, openSleep, Modifier.testTag("np_action_sleep"),
                enabled = live, active = sleepTimer != SleepTimer.Off)
            PlaitLabelTile("Speed", PlaitIcon.Speed, openBookOptions, Modifier.testTag("np_action_speed"), enabled = live,
                active = playback.speed != 1f)
        }
        if (supportsOffload && offloadReason != null) {
            Text(offloadReason, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth())
        }

        if (playback.failed) NoticeCard(Tone.Danger, Modifier.fillMaxWidth()) {
            Text(
                when {
                    playback.episodeId != null -> "Can’t play this episode. Retry or choose another episode."
                    isBook -> "Can’t play this file. Retry or choose another audiobook."
                    else -> "Can’t play this file. Retry or choose another song."
                },
                Modifier.padding(16.dp),
            )
        }
    }

    if (landscape) {
        BoxWithConstraints(modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            val artSize = minOf(maxHeight, maxWidth * 0.36f, 380.dp)
            Row(
                Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                artwork(Modifier.size(artSize))
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = controls,
                )
            }
        }
    } else {
        BoxWithConstraints(modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            val available = maxHeight
            val artSize = minOf(maxWidth, 440.dp, (available - 285.dp).coerceAtLeast(120.dp))
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = available),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = ArtAboveControls) {
                artwork(Modifier.size(artSize))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp), content = controls)
            }
        }
    }
}

/**
 * Now Playing (portrait): the controls stay at the bottom, in thumb reach, and the art is centred in the
 * space above them, so a tall screen (the person's 997 dp) shows no dead band between the art and the title.
 */
private object ArtAboveControls : Arrangement.Vertical {
    override fun Density.arrange(totalSize: Int, sizes: IntArray, outPositions: IntArray) {
        if (sizes.isEmpty()) return
        val last = sizes.lastIndex
        outPositions[last] = totalSize - sizes[last]
        val above = outPositions[last]
        val stack = (0 until last).sumOf { sizes[it] }
        var y = ((above - stack) / 2).coerceAtLeast(0)
        for (i in 0 until last) {
            outPositions[i] = y
            y += sizes[i]
        }
    }
}

/** The art follows the finger a little while swiping, so the gesture reads. */
private fun Modifier.graphicsOffset(drag: Float) = this.then(
    Modifier.offset { androidx.compose.ui.unit.IntOffset((drag * 0.4f).toInt(), 0) }
)

/** The sleep timer's label, counting down each second while it runs. */
@Composable
private fun sleepLabel(timer: SleepTimer): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(timer) {
        while (timer is SleepTimer.At) {
            now = SystemClock.elapsedRealtime()
            delay(1000)
        }
    }
    return when (timer) {
        SleepTimer.Off -> "Sleep timer"
        SleepTimer.EndOfSong -> "End of song"
        SleepTimer.EndOfChapter -> "End of chapter"
        is SleepTimer.At -> elapsedTime((timer.endsAt - now).coerceAtLeast(0) + 999)
    }
}

@Composable
private fun SpeedSheet(current: Float, dismiss: () -> Unit, set: (Float) -> Unit) {
    PlaitScrollSheet(dismiss, title = "Playback speed") {
        SettingsGroup(sidePadding = 0.dp) {
            val format = java.text.NumberFormat.getNumberInstance().apply { maximumFractionDigits = 2 }
            (2..12).forEach { quarter -> row {
                val speed = quarter / 4f
                SettingsRow(format.format(speed) + "×", value = "Selected".takeIf { speed == current },
                    onClick = { set(speed); dismiss() }, chevron = false)
            } }
        }
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun SleepSheet(timer: SleepTimer, isSpoken: Boolean, hasChapters: Boolean, onDismiss: () -> Unit, set: (Int) -> Unit) {
    PlaitScrollSheet(onDismiss, title = "Sleep timer") {
        Text(
            if (timer == SleepTimer.Off) "Pause playback after a while. Timed stops fade out over the last few seconds."
            else "Timer active · ${sleepLabel(timer)}",
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingsGroup(inset = 14.dp, sidePadding = 0.dp) {
            listOf(15, 30, 45, 60, 90).forEach { minutes ->
                row {
                    SettingsRow(
                        if (minutes < 60) "$minutes minutes" else if (minutes == 60) "1 hour" else "1 hour 30 minutes",
                        onClick = { set(minutes) }, chevron = false,
                    )
                }
            }
            if (!isSpoken || hasChapters) row {
                val selected = if (isSpoken) timer == SleepTimer.EndOfChapter else timer == SleepTimer.EndOfSong
                SettingsRow(
                    if (isSpoken) "End of chapter" else "End of song",
                    onClick = { set(if (isSpoken) PlaybackService.SLEEP_END_OF_CHAPTER else PlaybackService.SLEEP_END_OF_SONG) },
                    chevron = false,
                    trailing = if (selected) {
                        { PlaitIcon(PlaitIcon.Check, "Selected", tint = MaterialTheme.colorScheme.primary) }
                    } else null,
                )
            }
        }
        if (timer != SleepTimer.Off) {
            PlaitTonalButton(onClick = { set(0) }, modifier = Modifier.fillMaxWidth()) { Text("Turn off timer") }
        }
    }
}

@Composable
internal fun ActionTile(
    icon: Int,
    label: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    size: Int = 48,
    onClick: () -> Unit,
) {
    PlaitActionTile(icon, label, onClick, main = primary, enabled = enabled, size = size.dp)
}
