package app.plait.music

import app.plait.design.PlaitReorderHandle
import app.plait.design.ReorderState
import app.plait.design.rememberReorderState
import app.plait.design.reorderRow
import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.content.ContentResolver
import android.os.BadParcelableException
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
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
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import androidx.core.os.BundleCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import androidx.media3.common.C
import androidx.media3.common.MediaLibraryInfo
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.plait.design.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import java.io.IOException

class MusicActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        window.isNavigationBarContrastEnforced = false
        if (savedInstanceState == null) takeImport(intent)
        else pendingImport.value = BundleCompat.getParcelable(savedInstanceState, "pendingImport", Uri::class.java)
        setContent { PlaitTheme { MusicScreen(pendingImport) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        takeImport(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable("pendingImport", pendingImport.value)
    }

    private val pendingImport = kotlinx.coroutines.flow.MutableStateFlow<Uri?>(null)

    /** A playlist file opened from Files (or shared) is offered for import. */
    private fun takeImport(intent: Intent?) {
        val uri = try {
            when (intent?.action) {
                Intent.ACTION_VIEW -> intent.data
                Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                else -> null
            }
        } catch (_: BadParcelableException) {
            null
        }
        if (uri?.scheme == ContentResolver.SCHEME_CONTENT || uri?.scheme == ContentResolver.SCHEME_FILE) {
            pendingImport.value = uri
        }
    }
}

private val playlistTypes = arrayOf(
    "audio/x-mpegurl", "audio/mpegurl", "application/x-mpegurl", "application/vnd.apple.mpegurl",
    "audio/x-scpls", "application/pls+xml", "text/plain", "application/octet-stream",
)

/** A playlist name dialog's purpose. */
private sealed interface NameRequest {
    data class New(val tracks: List<String>) : NameRequest
    data class Rename(val playlist: Playlist) : NameRequest
}

/** A long-pressed song, and its place when it was pressed on a playlist's page. */
private data class TrackTarget(val track: Track, val playlist: Playlist? = null, val playlistPosition: Int? = null)

private val audioPermission: String
    get() = if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun Context.hasAudioAccess() =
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
) {
    val artUri: Uri? get() = id?.let(Uri::parse)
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
)

private enum class Screen { Library, Collection, NowPlaying, Settings }
private enum class Tab(val label: String, val icon: Int) {
    Songs("Songs", PlaitIcon.Music), Albums("Albums", PlaitIcon.Album),
    Artists("Artists", PlaitIcon.Artist), Playlists("Playlists", PlaitIcon.QueueMusic),
}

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
@Composable
private fun MusicScreen(importRequests: kotlinx.coroutines.flow.MutableStateFlow<Uri?>) {
    val context = LocalContext.current
    val offloadActive by PlaybackService.offloadActive.collectAsStateWithLifecycle(
        minActiveState = Lifecycle.State.RESUMED,
    )
    val sleepTimer by PlaybackService.sleepTimer.collectAsStateWithLifecycle()
    val focusManager = LocalFocusManager.current
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val foreground = lifecycle.isAtLeast(Lifecycle.State.STARTED)
    val interactive = lifecycle.isAtLeast(Lifecycle.State.RESUMED)
    var screen by rememberSaveable { mutableStateOf(Screen.Library) }
    // Where Now playing and Settings go back to (the library or an album/artist page)
    var under by rememberSaveable { mutableStateOf(Screen.Library) }
    var collectionKey by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(Tab.Songs) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var requested by rememberSaveable { mutableStateOf(false) }
    var granted by remember { mutableStateOf(context.hasAudioAccess()) }
    var fullLibrary by remember { mutableStateOf<Library?>(null) }
    var hidden by remember { mutableStateOf(HiddenTracks.read(context)) }
    val library = remember(fullLibrary, hidden) {
        fullLibrary?.let { all -> if (hidden.isEmpty()) all else Library(all.tracks.filter { it.id !in hidden }) }
    }
    var libraryError by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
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
    var menuTrack by remember { mutableStateOf<TrackTarget?>(null) }
    var menuCollection by remember { mutableStateOf<String?>(null) }
    val storedPlaylists by PlaylistStore.playlists.collectAsState()
    val playlists = storedPlaylists.orEmpty()
    var playlistLoadError by remember { mutableStateOf(false) }
    LaunchedEffect(refresh) {
        playlistLoadError = false
        try {
            PlaylistStore.load(context.applicationContext)
        } catch (_: IOException) {
            playlistLoadError = true
        }
    }
    var addingToPlaylist by remember { mutableStateOf<List<Track>?>(null) }
    var naming by remember { mutableStateOf<NameRequest?>(null) }
    var exporting by rememberSaveable { mutableStateOf<Long?>(null) }
    var importing by remember { mutableStateOf(false) }
    val pendingImport by importRequests.collectAsStateWithLifecycle()
    var infoTrack by remember { mutableStateOf<Track?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var deletedQueueIds by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    val deleteRequest = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val gone = deletingId
        val title = deletingTitle
        deletingId = null
        deletingTitle = null
        if (result.resultCode == android.app.Activity.RESULT_OK && gone != null) {
            deletedQueueIds = ArrayList(deletedQueueIds + gone)
            if (gone in hidden) {
                hidden = hidden - gone
                HiddenTracks.write(context, hidden)
            }
            fullLibrary = fullLibrary?.let { all -> Library(all.tracks.filter { it.id != gone }) }
            refresh++
            scope.launch { snackbar.showSnackbar("Deleted “${title.orEmpty()}”") }
        }
    }

    LaunchedEffect(interactive) {
        if (interactive) granted = context.hasAudioAccess()
    }
    LaunchedEffect(foreground, granted, refresh) {
        if (!granted) fullLibrary = null
        if (foreground && granted) {
            libraryError = false
            try {
                if (refresh > 0) ArtworkCache.clear()
                fullLibrary = readMusic(context.contentResolver)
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
    DisposableEffect(context, foreground, granted, reconnect) {
        if (!foreground || !granted) {
            onDispose { }
        } else {
            connectionError = false
            val token = SessionToken(context, ComponentName(context, PlaybackService::class.java))
            val playerListener = object : Player.Listener {
                override fun onEvents(player: Player, events: Player.Events) {
                    playback = player.snapshot()
                }
            }
            val future = MediaController.Builder(context, token)
                .setListener(object : MediaController.Listener {
                    override fun onDisconnected(disconnected: MediaController) {
                        if (controller === disconnected) {
                            disconnected.removeListener(playerListener)
                            controller = null
                            playback = null
                            connectionError = true
                        }
                    }
                })
                .buildAsync()
            var disposed = false
            future.addListener({
                if (disposed) return@addListener
                try {
                    val connected = future.get()
                    connected.addListener(playerListener)
                    controller = connected
                    playback = connected.snapshot()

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

    LaunchedEffect(controller, playback?.id) {
        if (controller != null) {
            resumePoint = if (playback?.id == null) ResumePoint.read(context.applicationContext) else null
        }
    }

    LaunchedEffect(controller, deletedQueueIds) {
        val connected = controller ?: return@LaunchedEffect
        if (deletedQueueIds.isNotEmpty()) {
            val ids = deletedQueueIds.toSet()
            for (i in connected.mediaItemCount - 1 downTo 0) {
                if (connected.getMediaItemAt(i).mediaId in ids) connected.removeMediaItem(i)
            }
            deletedQueueIds = arrayListOf()
        }
    }

    val tracks = library?.tracks.orEmpty()
    val livePlayback = playback?.takeIf { it.id != null && granted }
    val saved = resumePoint
    val resumeTrack = remember(granted, library, saved) {
        if (granted && saved != null) tracks.firstOrNull { it.id == saved.trackId } else null
    }
    val current = livePlayback ?: if (resumeTrack != null && saved != null) {
        Playback(
            id = resumeTrack.id, title = resumeTrack.title, artist = resumeTrack.artist, album = resumeTrack.album,
            playRequested = false, moving = false, duration = resumeTrack.duration,
            position = saved.positionFor(resumeTrack), seekable = false,
            next = false, previous = false, failed = false,
        )
    } else null
    val currentTrack = remember(library, current?.id) { tracks.firstOrNull { it.id == current?.id } }
    val search = query.trim()
    val visibleTracks = remember(library, search) {
        tracks.filter { track ->
            track.title.contains(search, ignoreCase = true) ||
                track.artist?.contains(search, ignoreCase = true) == true ||
                track.album?.contains(search, ignoreCase = true) == true
        }
    }
    val visibleAlbums = remember(library, search) {
        library?.albums.orEmpty().filter {
            it.title.contains(search, ignoreCase = true) || it.artist?.contains(search, ignoreCase = true) == true
        }
    }
    val visibleArtists = remember(library, search) {
        library?.artists.orEmpty().filter { it.name.contains(search, ignoreCase = true) }
    }
    val player = controller

    fun playQueue(queue: List<Track>, index: Int, position: Long = 0, shuffle: Boolean? = null) {
        val activePlayer = controller ?: return
        if (queue.isEmpty()) return
        focusManager.clearFocus()
        if (shuffle != null) activePlayer.shuffleModeEnabled = shuffle
        activePlayer.setMediaItems(queue.map(Track::mediaItem), index, position)
        activePlayer.prepare()
        activePlayer.play()
    }

    fun shuffleAll(queue: List<Track>) {
        if (queue.isNotEmpty()) playQueue(queue, queue.indices.random(), shuffle = true)
    }

    fun togglePlayback() {
        val activePlayer = controller ?: return
        when {
            activePlayer.currentMediaItem == null -> {
                if (saved == null) return
                // The queue as it was (songs since deleted or hidden drop out), else the whole library
                val restored = saved.restoreQueue { library?.track(it) }
                val queue = restored?.first ?: tracks
                val index = restored?.second ?: queue.indexOfFirst { it.id == saved.trackId }
                if (index >= 0) playQueue(queue, index, saved.positionFor(queue[index]))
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
                    ArrayList(songs.map {
                        it.mediaItem().toBundleIncludeLocalConfiguration(MediaLibraryInfo.INTERFACE_VERSION)
                    }),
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

    fun savePlaylists(updated: List<Playlist>) {
        val write = PlaylistStore.save(context.applicationContext, updated)
        scope.launch {
            try {
                write.await()
            } catch (_: java.io.IOException) {
                tell("Couldn’t save playlists")
            }
        }
    }

    fun updatePlaylist(id: Long, change: (Playlist) -> Playlist) {
        savePlaylists(PlaylistStore.playlists.value.orEmpty().map { if (it.id == id) change(it) else it })
    }

    fun addToPlaylist(playlist: Playlist, ids: List<String>) {
        updatePlaylist(playlist.id) { it.copy(trackIds = it.trackIds + ids) }
        tell("Added ${songCount(ids.size)} to “${playlist.name}”")
    }

    fun createPlaylist(name: String, ids: List<String>): Playlist {
        val latest = PlaylistStore.playlists.value.orEmpty()
        val created = Playlist(PlaylistStore.newId(latest), name, ids)
        savePlaylists(latest + created)
        return created
    }

    fun deletePlaylist(playlist: Playlist) {
        val before = PlaylistStore.playlists.value.orEmpty()
        val index = before.indexOfFirst { it.id == playlist.id }
        if (index < 0) return
        val removed = before[index]
        savePlaylists(before.filter { it.id != playlist.id })
        if (collectionKey == playlist.key && screen == Screen.Collection) screen = Screen.Library
        tell("Deleted playlist “${playlist.name}”", "Undo") {
            val latest = PlaylistStore.playlists.value.orEmpty()
            val restored = latest.restorePlaylist(removed, index)
            if (restored !== latest) savePlaylists(restored)
        }
    }

    fun removeFromPlaylist(playlist: Playlist, position: Int, trackId: String) {
        val latest = PlaylistStore.playlists.value?.firstOrNull { it.id == playlist.id } ?: return
        val ids = latest.trackIds
        if (ids.getOrNull(position) != trackId || latest.trackIds != playlist.trackIds) return
        val removed = ids[position]
        updatePlaylist(playlist.id) { it.copy(trackIds = ids.toMutableList().apply { removeAt(position) }) }
        tell("Removed from “${playlist.name}”", "Undo") {
            updatePlaylist(playlist.id) { p -> p.copy(trackIds = p.trackIds.toMutableList().apply { add(position.coerceAtMost(size), removed) }) }
        }
    }

    fun delete(track: Track) {
        try {
            val request = android.provider.MediaStore.createDeleteRequest(context.contentResolver, listOf(track.uri))
            deletingId = track.id
            deletingTitle = track.title
            deleteRequest.launch(androidx.activity.result.IntentSenderRequest.Builder(request.intentSender).build())
        } catch (_: IllegalArgumentException) {
            deletingId = null
            deletingTitle = null
            refresh++
        } catch (_: SecurityException) {
            deletingId = null
            deletingTitle = null
            refresh++
        }
    }

    fun setSleep(minutes: Int) {
        controller?.sendCustomCommand(
            PlaybackService.SLEEP, Bundle().apply { putInt(PlaybackService.SLEEP_MINUTES, minutes) }
        )
    }

    fun openAppSettings() {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    }

    fun open(target: Screen) {
        if (screen == Screen.Library || screen == Screen.Collection) under = screen
        screen = target
    }

    fun openCollection(key: String) {
        collectionKey = key
        screen = Screen.Collection
    }

    val collectionAlbum = collectionKey?.let { library?.album(it) }
    val collectionArtist = collectionKey?.let { library?.artist(it) }
    val collectionPlaylist = collectionKey?.let { k -> playlists.firstOrNull { it.key == k } }
    // An album or artist that left the library (files deleted), or a deleted playlist, goes back to the library
    LaunchedEffect(screen, library, collectionAlbum, collectionArtist, collectionPlaylist, storedPlaylists != null) {
        if (screen == Screen.Collection && library != null && storedPlaylists != null &&
            collectionAlbum == null && collectionArtist == null && collectionPlaylist == null
        ) {
            screen = Screen.Library
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importRequests.value = uri
    }
    var exportUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { uri ->
        exportUri = uri
        if (uri == null) exporting = null
    }
    val exportLibrary = rememberUpdatedState(fullLibrary)
    val exportPlaylists = rememberUpdatedState(storedPlaylists)
    LaunchedEffect(exportUri, exporting) {
        val uri = exportUri ?: return@LaunchedEffect
        val id = exporting ?: return@LaunchedEffect
        val ready = snapshotFlow { exportLibrary.value to exportPlaylists.value }.first { (all, lists) ->
            all != null && lists != null
        }
        try {
            val playlist = ready.second?.firstOrNull { it.id == id } ?: throw IOException()
            exportPlaylist(context.contentResolver, uri, playlist, playlist.tracks(ready.first))
            tell("Exported “${playlist.name}”")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            tell("Couldn’t export the playlist")
        }
        exportUri = null
        exporting = null
    }
    // Keep an in-flight address until the import finishes, including across recreation.
    LaunchedEffect(pendingImport, fullLibrary, storedPlaylists != null, importing) {
        val uri = pendingImport ?: return@LaunchedEffect
        val all = fullLibrary ?: return@LaunchedEffect
        if (storedPlaylists == null || importing) return@LaunchedEffect
        importing = true
        scope.launch {
            try {
                val result = importPlaylist(context, uri, all)
                if (result.tracks.isEmpty()) {
                    tell(if (result.total == 0) "That file has no songs in it" else "None of its ${songCount(result.total)} are on this device")
                } else {
                    val created = createPlaylist(result.name, result.tracks.map { it.id })
                    tab = Tab.Playlists
                    openCollection(created.key)
                    tell(
                        if (result.tracks.size == result.total) "Imported “${created.name}”"
                        else "Imported ${result.tracks.size} of ${songCount(result.total)}; the rest aren’t on this device"
                    )
                }
                importRequests.compareAndSet(uri, null)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                importRequests.compareAndSet(uri, null)
                tell("Couldn’t read that playlist")
            } finally {
                importing = false
            }
        }
    }
    val visiblePlaylists = remember(playlists, search) { playlists.filter { it.name.contains(search, ignoreCase = true) } }

    var showQueue by rememberSaveable { mutableStateOf(false) }
    var showSleep by rememberSaveable { mutableStateOf(false) }

    BackHandler(screen != Screen.Library) {
        screen = when (screen) {
            Screen.NowPlaying, Screen.Settings -> under
            else -> Screen.Library
        }
        if (screen == Screen.Library) under = Screen.Library
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            when (screen) {
                Screen.Library -> PlaitTopBar("Music", Modifier.statusBarsPadding(), showAppVersion = true) {
                    if (offloadActive) OffloadBadge()
                    if (granted && tracks.isNotEmpty()) {
                        ActionTile(if (searching) PlaitIcon.Close else PlaitIcon.Search, if (searching) "Close search" else "Search") {
                            if (searching) {
                                query = ""
                                focusManager.clearFocus()
                            }
                            searching = !searching
                        }
                        Spacer(Modifier.width(4.dp))
                    }
                    ActionTile(PlaitIcon.Settings, "Settings") { open(Screen.Settings) }
                }
                else -> Row(
                    Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionTile(PlaitIcon.Back, "Back") {
                        screen = if (screen == Screen.Collection) Screen.Library else under
                        if (screen == Screen.Library) under = Screen.Library
                    }
                    Text(
                        when (screen) {
                            Screen.Settings -> "Settings"
                            Screen.NowPlaying -> "Now playing"
                            else -> when {
                                collectionAlbum != null -> "Album"
                                collectionPlaylist != null -> "Playlist"
                                else -> "Artist"
                            }
                        },
                        Modifier.weight(1f).padding(start = 8.dp),
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (offloadActive) OffloadBadge()
                    if (screen == Screen.NowPlaying && player?.currentMediaItem != null) {
                        ActionTile(PlaitIcon.QueueMusic, "Queue") { showQueue = true }
                    }
                    if (screen == Screen.Collection) {
                        ActionTile(PlaitIcon.MoreVert, "More options") { menuCollection = collectionKey }
                    }
                }
            }
        },
        bottomBar = {
            // The library's sections are the bottom bar (like the other Plait apps); the mini player sits on top of it
            val sections = screen == Screen.Library && granted && library != null && tracks.isNotEmpty()
            Column {
                if (current != null && (screen == Screen.Library || screen == Screen.Collection)) {
                    val canResume = !current.playRequested && !current.failed &&
                        player?.playbackState != Player.STATE_ENDED
                    MiniPlayer(
                        current, player, interactive, canResume,
                        openPlayer = { open(Screen.NowPlaying) },
                        togglePlayback = ::togglePlayback,
                        insetBottom = !sections,
                    )
                }
                if (sections) PlaitNavigationBar {
                    Tab.entries.forEach { PlaitNavItem(tab == it, { tab = it }, it.icon, it.label) }
                }
            }
        },
    ) { padding ->
        when (screen) {
            Screen.Library -> Column(Modifier.fillMaxSize().padding(padding)) {
                when {
                    !granted -> LibraryMessage(
                        "Allow music access",
                        "Give Music access to audio files on this device to load your library.",
                        "Allow access", { permission.launch(audioPermission) },
                        if (requested) ::openAppSettings else null,
                    )
                    libraryError -> LibraryMessage(
                        "Couldn’t load music", "Try loading the library again.", "Retry", { refresh++ }
                    )
                    connectionError -> LibraryMessage(
                        "Couldn’t connect to playback", "Reconnect to play your music.", "Reconnect", { reconnect++ }
                    )
                    library == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.semantics { contentDescription = "Loading music" })
                    }
                    tracks.isEmpty() -> LibraryMessage(
                        "No music yet",
                        "Copy music to this device’s Music folder, then refresh the library.",
                        "Refresh library", { refresh++ },
                    )
                    else -> {
                        if (searching || query.isNotEmpty()) {
                            val focus = remember { androidx.compose.ui.focus.FocusRequester() }
                            PlaitSearchField(
                                query, { query = it },
                                when (tab) {
                                    Tab.Songs -> "Search songs, albums or artists"
                                    Tab.Albums -> "Search albums"
                                    Tab.Artists -> "Search artists"
                                    Tab.Playlists -> "Search playlists"
                                },
                                Modifier.fillMaxWidth().padding(horizontal = 12.dp).focusRequester(focus),
                            )
                            LaunchedEffect(Unit) { if (query.isEmpty()) runCatching { focus.requestFocus() } }
                        }
                        when (tab) {
                            Tab.Songs -> {
                                Row(Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SectionLabel(
                                        if (visibleTracks.isEmpty()) "No matching songs" else songCount(visibleTracks.size),
                                        Modifier.weight(1f).offset(y = (-5).dp),
                                    )
                                    if (visibleTracks.size > 1) PlaitActionChip("Shuffle", { shuffleAll(visibleTracks) })
                                }
                                LazyColumn(
                                    Modifier.fillMaxWidth().weight(1f),
                                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
                                ) {
                                    trackItems(visibleTracks, current?.id, numbered = false, { menuTrack = TrackTarget(visibleTracks[it]) }) { playQueue(visibleTracks, it) }
                                }
                            }
                            Tab.Albums -> {
                                SectionLabel(when (visibleAlbums.size) {
                                    0 -> "No matching albums"; 1 -> "1 album"; else -> "${visibleAlbums.size} albums"
                                })
                                AlbumGrid(visibleAlbums, Modifier.weight(1f), longPress = { menuCollection = it.key }) { openCollection(it.key) }
                            }
                            Tab.Artists -> {
                                SectionLabel(when (visibleArtists.size) {
                                    0 -> "No matching artists"; 1 -> "1 artist"; else -> "${visibleArtists.size} artists"
                                })
                                ArtistList(visibleArtists, Modifier.weight(1f), longPress = { menuCollection = it.key }) { openCollection(it.key) }
                            }
                            Tab.Playlists -> if (playlistLoadError && storedPlaylists == null) {
                                LibraryMessage("Couldn’t load music", "Try loading the library again.", "Retry", { refresh++ })
                            } else if (storedPlaylists != null) {
                                Row(Modifier.fillMaxWidth().padding(end = 8.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SectionLabel(when (visiblePlaylists.size) {
                                        0 -> if (playlists.isEmpty()) "Playlists" else "No matching playlists"
                                        1 -> "1 playlist"; else -> "${visiblePlaylists.size} playlists"
                                    }, Modifier.weight(1f).offset(y = (-5).dp))
                                    PlaitActionChip(if (importing) "Importing…" else "Import", {
                                        if (!importing) importLauncher.launch(playlistTypes)
                                    })
                                    PlaitActionChip("New", { naming = NameRequest.New(emptyList()) })
                                }
                                if (playlists.isEmpty()) {
                                    LibraryMessage(
                                        "No playlists yet",
                                        "Make one here or from a song’s menu (long-press it), save the queue, or import an M3U or PLS file.",
                                        "New playlist", { naming = NameRequest.New(emptyList()) },
                                    )
                                } else {
                                    PlaylistList(visiblePlaylists, library, Modifier.weight(1f), longPress = { menuCollection = it.key }) {
                                        openCollection(it.key)
                                    }
                                }
                            }
                        }
                    }
                }
            }
            Screen.Collection -> {
                val playlist = collectionPlaylist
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
                            art = collectionAlbum?.artUri ?: if (playlist != null) songs.firstOrNull()?.uri else songs.firstOrNull()?.let { s ->
                                library?.albums?.firstOrNull { it.id == s.albumId }?.artUri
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
                        longPress = { menuTrack = TrackTarget(songs[it], playlist, entries.getOrNull(it)?.first) },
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
            Screen.NowPlaying -> if (current != null) {
                NowPlaying(
                    current, player, interactive, sleepTimer,
                    Modifier.fillMaxSize().padding(padding),
                    togglePlayback = ::togglePlayback,
                    openSleep = { showSleep = true },
                    openAlbum = currentTrack?.takeIf { it.albumId >= 0 }?.let { t -> { openCollection("album:${t.albumId}") } },
                )
            } else {
                Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                    Text("Choose a song from your library.")
                }
            }
            Screen.Settings -> Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
            ) {
                SectionLabel("Library")
                SettingsGroup {
                    if (granted) row {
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
                OffloadSettings()
            }
        }
    }

    if (showQueue && player != null && storedPlaylists != null) {
        QueueSheet(player, onDismiss = { showQueue = false }) { ids ->
            showQueue = false
            naming = NameRequest.New(ids)
        }
    }
    menuTrack?.let { target ->
        val track = target.track
        val quoted = "“${track.title}”"
        val inPlaylist = target.playlist.takeIf { screen == Screen.Collection && it?.id == collectionPlaylist?.id }
        val playlistPosition = target.playlistPosition
        val albumKey = "album:${track.albumId}".takeIf { track.albumId >= 0 && library?.album(it) != null && collectionKey != it }
        val artistKey = track.artist?.let { "artist:$it" }?.takeIf { library?.artist(it) != null && collectionKey != it }
        TrackActionsSheet(
            track,
            onDismiss = { menuTrack = null },
            playNext = { menuTrack = null; enqueue(listOf(track), next = true, quoted) },
            addToQueue = { menuTrack = null; enqueue(listOf(track), next = false, quoted) },
            addToPlaylist = { menuTrack = null; addingToPlaylist = listOf(track) },
            goToAlbum = albumKey?.let { k -> { menuTrack = null; openCollection(k) } },
            goToArtist = artistKey?.let { k -> { menuTrack = null; openCollection(k) } },
            removeFromPlaylist = if (inPlaylist != null && playlistPosition != null) {
                {
                    menuTrack = null
                    removeFromPlaylist(inPlaylist, playlistPosition, track.id)
                }
            } else null,
            showInfo = { menuTrack = null; infoTrack = track },
            hide = { menuTrack = null; hide(listOf(track), quoted) },
            delete = { menuTrack = null; delete(track) },
        )
    }
    menuCollection?.let { key ->
        val album = library?.album(key)
        val artist = library?.artist(key)
        val playlist = playlists.firstOrNull { it.key == key }
        val songs = album?.tracks ?: artist?.tracks ?: playlist?.tracks(library).orEmpty()
        val name = album?.title ?: artist?.name ?: playlist?.name ?: ""
        val quoted = "“$name”"
        val dismiss = { menuCollection = null }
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
                        MenuAction("Add to playlist", PlaitIcon.AlbumAdd) { addingToPlaylist = songs },
                        album.artist?.let { "artist:$it" }?.takeIf { library.artist(it) != null && collectionKey != it }?.let { k ->
                            MenuAction("Go to artist", PlaitIcon.Artist, chevron = true) { openCollection(k) }
                        },
                        MenuAction("Open album", PlaitIcon.Album, chevron = true) { openCollection(key) }.takeIf { collectionKey != key },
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
                        MenuAction("Add to playlist", PlaitIcon.AlbumAdd) { addingToPlaylist = songs },
                        MenuAction("Open artist", PlaitIcon.Artist, chevron = true) { openCollection(key) }.takeIf { collectionKey != key },
                    ),
                ),
            )
            playlist != null -> CollectionActionsSheet(
                playlist.name, songCount(songs.size), songs.firstOrNull()?.uri,
                round = false, fallbackIcon = PlaitIcon.QueueMusic, onDismiss = dismiss,
                groups = listOf(
                    play,
                    listOfNotNull(
                        MenuAction("Rename", PlaitIcon.Rename) { naming = NameRequest.Rename(playlist) },
                        MenuAction("Export as M3U", PlaitIcon.Export) {
                            exporting = playlist.id
                            exportLauncher.launch("${playlist.name.replace(Regex("[\\\\/:*?\"<>|]"), "_")}.m3u8")
                        }.takeIf { songs.isNotEmpty() },
                    ),
                    listOf(MenuAction("Delete playlist", PlaitIcon.Delete) { deletePlaylist(playlist) }),
                ),
            )
            else -> LaunchedEffect(key) { menuCollection = null }
        }
    }
    addingToPlaylist?.takeIf { storedPlaylists != null }?.let { songs ->
        AddToPlaylistSheet(
            songs.size, playlists, onDismiss = { addingToPlaylist = null },
            newPlaylist = {
                addingToPlaylist = null
                naming = NameRequest.New(songs.map { it.id })
            },
        ) { p ->
            addingToPlaylist = null
            addToPlaylist(p, songs.map { it.id })
        }
    }
    naming?.takeIf { storedPlaylists != null }?.let { request ->
        when (request) {
            is NameRequest.New -> PlaylistNameDialog(
                "New playlist", "", "Create", onDismiss = { naming = null },
            ) { name ->
                naming = null
                val created = createPlaylist(name, request.tracks)
                if (request.tracks.isEmpty()) {
                    openCollection(created.key)
                } else {
                    tell("Saved ${songCount(request.tracks.size)} to “$name”", "Open") { openCollection(created.key) }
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
    infoTrack?.let { TrackInfoSheet(it, onDismiss = { infoTrack = null }) }
    if (showSleep) {
        SleepSheet(sleepTimer, onDismiss = { showSleep = false }) {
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
private fun LibraryMessage(
    title: String,
    explanation: String,
    action: String,
    onAction: () -> Unit,
    openSettings: (() -> Unit)? = null,
) {
    PlaitCard(Modifier.fillMaxWidth().padding(12.dp)) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            TonalTile(PlaitIcon.Music, size = 48.dp)
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(explanation, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            PlaitFilledButton(onClick = onAction) { Text(action) }
            if (openSettings != null) PlaitTonalButton(onClick = openSettings) { Text("Open app settings") }
        }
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
    val radius = 14.dp
    // Playlist rows are keyed by position because a song may appear more than once.
    fun trackKey(index: Int, track: Track) = if (reorder != null) "row:$index" else track.id
    itemsIndexed(tracks, key = ::trackKey) { index, track ->
        val colors = MaterialTheme.colorScheme
        // Clip only the ends so even a large library reads as one continuous group.
        val top = if (index == 0) radius else 0.dp
        val bottom = if (index == tracks.lastIndex) radius else 0.dp
        val selected = track.id == currentId
        val rowKey = trackKey(index, track)
        Column(
            Modifier.then(if (reorder != null) Modifier.reorderRow(reorder, rowKey) else Modifier)
                .clip(RoundedCornerShape(top, top, bottom, bottom))
                .background(if (selected) colors.primary.copy(alpha = 0.12f) else colors.surfaceContainer)
        ) {
            if (index != 0) HorizontalDivider(
                Modifier.padding(start = 68.dp), color = colors.outlineVariant.copy(alpha = 0.5f)
            )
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
                        else -> CoverArt(track.uri)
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
                        PlaitReorderHandle(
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
private fun AlbumGrid(albums: List<Album>, modifier: Modifier, longPress: (Album) -> Unit, open: (Album) -> Unit) {
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), modifier.fillMaxWidth(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        items(albums, key = { it.key }) { album ->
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

@Composable
private fun ArtistList(artists: List<Artist>, modifier: Modifier, longPress: (Artist) -> Unit, open: (Artist) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val radius = 14.dp
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        itemsIndexed(artists, key = { _, a -> a.key }) { index, artist ->
            val top = if (index == 0) radius else 0.dp
            val bottom = if (index == artists.lastIndex) radius else 0.dp
            Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surfaceContainer)) {
                if (index != 0) HorizontalDivider(Modifier.padding(start = 68.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                ListRow(
                    title = artist.name,
                    subtitle = "${if (artist.albums == 1) "1 album" else "${artist.albums} albums"} · ${songCount(artist.tracks.size)}",
                    lead = { CoverArt(artist.tracks.first().uri, shape = CircleShape, fallbackIcon = PlaitIcon.Artist) },
                    modifier = Modifier.combinedClickable(
                        onLongClickLabel = "Artist options", onLongClick = { longPress(artist) }, onClick = { open(artist) },
                    ),
                    trailing = { PlaitIcon(PlaitIcon.ChevronRight, null, Modifier.size(20.dp), colors.onSurfaceVariant) },
                )
            }
        }
    }
}

@Composable
private fun PlaylistList(playlists: List<Playlist>, library: Library?, modifier: Modifier, longPress: (Playlist) -> Unit, open: (Playlist) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val radius = 14.dp
    LazyColumn(modifier.fillMaxWidth(), contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 12.dp)) {
        itemsIndexed(playlists, key = { _, p -> p.key }) { index, playlist ->
            val top = if (index == 0) radius else 0.dp
            val bottom = if (index == playlists.lastIndex) radius else 0.dp
            val songs = remember(playlist, library) { playlist.tracks(library) }
            Column(Modifier.clip(RoundedCornerShape(top, top, bottom, bottom)).background(colors.surfaceContainer)) {
                if (index != 0) HorizontalDivider(Modifier.padding(start = 68.dp), color = colors.outlineVariant.copy(alpha = 0.5f))
                ListRow(
                    title = playlist.name,
                    subtitle = listOf(songCount(songs.size), elapsedTime(songs.sumOf { it.duration })).joinToString(" · "),
                    lead = { CoverArt(songs.firstOrNull()?.uri, fallbackIcon = PlaitIcon.QueueMusic) },
                    modifier = Modifier.combinedClickable(
                        onLongClickLabel = "Playlist options", onLongClick = { longPress(playlist) }, onClick = { open(playlist) },
                    ),
                    trailing = { PlaitIcon(PlaitIcon.ChevronRight, null, Modifier.size(20.dp), colors.onSurfaceVariant) },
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
private fun MiniPlayer(
    playback: Playback,
    player: Player?,
    interactive: Boolean,
    canResume: Boolean,
    openPlayer: () -> Unit,
    togglePlayback: () -> Unit,
    insetBottom: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    val position by livePosition(playback, player, interactive)
    Column(
        Modifier.fillMaxWidth().background(colors.surfaceContainerLow)
            .then(if (insetBottom) Modifier.navigationBarsPadding() else Modifier)
    ) {
        if (playback.duration > 0) {
            LinearProgressIndicator(
                progress = { (position.toFloat() / playback.duration).coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(2.dp),
                color = colors.primary, trackColor = colors.surfaceContainerHighest, drawStopIndicator = {},
                gapSize = 0.dp,
            )
        }
        Row(
            Modifier.fillMaxWidth().height(76.dp).clickable(onClick = openPlayer).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CoverArt(playback.artUri, size = 48.dp)
            Column(Modifier.weight(1f)) {
                Text(playback.title.ifBlank { "Now playing" }, style = MaterialTheme.typography.titleSmall,
                    color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val subtitle = when {
                    playback.failed -> "Can’t play this file"
                    canResume -> "Resume at ${elapsedTime(playback.position)}"
                    else -> playback.artist ?: "Now playing"
                }
                Text(subtitle, color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelMedium,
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
            ActionTile(PlaitIcon.SkipNext, "Next song", enabled = player != null && playback.next) {
                player?.seekToNextMediaItem()
            }
        }
    }
}

private const val JUMP_MS = 10_000L

@Composable
private fun NowPlaying(
    playback: Playback,
    player: Player?,
    interactive: Boolean,
    sleepTimer: SleepTimer,
    modifier: Modifier,
    togglePlayback: () -> Unit,
    openSleep: () -> Unit,
    openAlbum: (() -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val positionState = livePosition(playback, player, interactive)
    var position by positionState
    var seekFraction by remember(playback.id) { mutableStateOf<Float?>(null) }
    val duration = playback.duration
    val canSeek = player != null && duration > 0 && playback.seekable
    val fraction = seekFraction ?: (position.toFloat() / duration.coerceAtLeast(1)).coerceIn(0f, 1f)

    // Double tap on the art's left or right half jumps 10 s; taps in a row add up, like a video player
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
        val target = (activePlayer.currentPosition + direction * JUMP_MS).coerceIn(0, duration)
        activePlayer.seekTo(target)
        position = target
        val previous = jump
        jump = direction to (if (previous?.first == direction) previous.second else 0) + (JUMP_MS / 1000).toInt()
        jumpStamp = SystemClock.uptimeMillis()
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        var dragTotal by remember { mutableFloatStateOf(0f) }
        // The gesture handlers outlive a recomposition: always call the latest actions
        val tap by rememberUpdatedState(togglePlayback)
        val doubleTap by rememberUpdatedState<(Int) -> Unit> { jumpBy(it) }
        Box(
            Modifier.widthIn(max = 380.dp).fillMaxWidth().aspectRatio(1f)
                .pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { tap() },
                        onDoubleTap = { doubleTap(if (it.x < size.width / 2f) -1 else 1) },
                    )
                }
                .pointerInput(player, playback.next, playback.previous) {
                    // Swipe the art sideways for the next or previous song
                    detectHorizontalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onDragEnd = {
                            val threshold = size.width / 4f
                            when {
                                dragTotal < -threshold && playback.next -> player?.seekToNextMediaItem()
                                dragTotal > threshold && playback.previous -> player?.seekToPreviousMediaItem()
                            }
                            dragTotal = 0f
                        },
                        onDragCancel = { dragTotal = 0f },
                    ) { change, amount ->
                        change.consume()
                        dragTotal += amount
                    }
                }
                .semantics { contentDescription = "Album art. Tap to play or pause, double tap a side to jump 10 seconds, swipe for another song" },
        ) {
            CoverArt(
                playback.artUri, Modifier.fillMaxSize().graphicsOffset(dragTotal), size = null,
                shape = RoundedCornerShape(28.dp), px = 1024,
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
                    PlaitIcon(if (shown.first < 0) PlaitIcon.Replay10 else PlaitIcon.Forward10, null, tint = Color.White)
                    Text("${if (shown.first < 0) "−" else "+"}${shown.second} s", color = Color.White,
                        style = MaterialTheme.typography.titleMedium)
                }
            }
        }

        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(playback.title.ifBlank { "Untitled track" }, style = MaterialTheme.typography.headlineSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            val byline = listOfNotNull(playback.artist, playback.album).joinToString(" · ")
            if (byline.isNotEmpty()) Text(
                byline,
                Modifier.then(if (openAlbum != null) Modifier.clip(MaterialTheme.shapes.small).clickable(onClick = openAlbum) else Modifier),
                color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }

        Column(Modifier.fillMaxWidth()) {
            Slider(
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
        }

        val canResume = !playback.playRequested && !playback.failed && player?.playbackState != Player.STATE_ENDED
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionTile(PlaitIcon.SkipPrevious, "Previous or restart", enabled = player != null && playback.previous) {
                player?.seekToPrevious()
            }
            ActionTile(PlaitIcon.Replay10, "Back 10 seconds", enabled = canSeek) { jumpBy(-1) }
            ActionTile(
                if (playback.playRequested) PlaitIcon.Pause else PlaitIcon.Play,
                when {
                    playback.playRequested -> "Pause"
                    canResume -> "Resume playback"
                    else -> "Play"
                },
                primary = true, enabled = player != null, size = 72, onClick = togglePlayback,
            )
            ActionTile(PlaitIcon.Forward10, "Forward 10 seconds", enabled = canSeek) { jumpBy(1) }
            ActionTile(PlaitIcon.SkipNext, "Next song", enabled = player != null && playback.next) {
                player?.seekToNextMediaItem()
            }
        }

        val live = player?.currentMediaItem != null
        Row(
            Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            ModeChip(PlaitIcon.Shuffle, "Shuffle", playback.shuffle, enabled = live) {
                player?.shuffleModeEnabled = !playback.shuffle
            }
            ModeChip(
                if (playback.repeat == Player.REPEAT_MODE_ONE) PlaitIcon.RepeatOne else PlaitIcon.Repeat,
                when (playback.repeat) {
                    Player.REPEAT_MODE_ONE -> "Repeat one"
                    Player.REPEAT_MODE_ALL -> "Repeat all"
                    else -> "Repeat"
                },
                playback.repeat != Player.REPEAT_MODE_OFF, enabled = live,
            ) {
                player?.repeatMode = when (playback.repeat) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
            ModeChip(PlaitIcon.Bedtime, sleepLabel(sleepTimer), sleepTimer != SleepTimer.Off, enabled = live, onClick = openSleep)
        }

        if (playback.failed) NoticeCard(Tone.Danger, Modifier.fillMaxWidth()) {
            Text("Can’t play this file. Retry or choose another song.", Modifier.padding(16.dp))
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
        is SleepTimer.At -> elapsedTime((timer.endsAt - now).coerceAtLeast(0) + 999)
    }
}

/** A mode that is on or off (shuffle, repeat, the sleep timer): a pill with an icon, tinted while it is on. */
@Composable
private fun ModeChip(icon: Int, label: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    val fg = when {
        !enabled -> c.onSurface.copy(alpha = 0.38f)
        on -> c.onPrimaryContainer
        else -> c.onSurfaceVariant
    }
    Row(
        Modifier.minimumInteractiveComponentSize().clip(CircleShape)
            .background(if (on && enabled) c.primaryContainer else c.surfaceContainerHigh)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp)
            .semantics { contentDescription = label + if (on) ", on" else ", off" },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PlaitIcon(icon, null, Modifier.size(20.dp), tint = fg)
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg, maxLines = 1)
    }
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
private fun SleepSheet(timer: SleepTimer, onDismiss: () -> Unit, set: (Int) -> Unit) {
    PlaitSheet(onDismiss, title = "Sleep timer") {
        Text(
            "Pause the music after a while. Timed stops fade out over the last few seconds.",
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
            row {
                SettingsRow(
                    "End of song", onClick = { set(PlaybackService.SLEEP_END_OF_SONG) }, chevron = false,
                    trailing = if (timer == SleepTimer.EndOfSong) {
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
private fun ActionTile(
    icon: Int,
    label: String,
    primary: Boolean = false,
    enabled: Boolean = true,
    size: Int = 48,
    onClick: () -> Unit,
) {
    val c = MaterialTheme.colorScheme
    IconButton(onClick, Modifier.size(size.dp), enabled = enabled) {
        val background = when {
            !enabled -> c.surfaceContainerHighest
            primary -> c.primary
            else -> c.primaryContainer
        }
        val tint = when {
            !enabled -> c.onSurface.copy(alpha = 0.38f)
            primary -> c.onPrimary
            else -> c.onPrimaryContainer
        }
        Box(Modifier.size((size - 8).dp).background(background, RoundedCornerShape(if (size > 48) 22.dp else 12.dp)),
            contentAlignment = Alignment.Center) {
            PlaitIcon(icon, label, Modifier.size(if (size > 48) 32.dp else 24.dp), tint = tint)
        }
    }
}
