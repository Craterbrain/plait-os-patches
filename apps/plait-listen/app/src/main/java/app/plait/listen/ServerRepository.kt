package app.plait.listen

import android.content.Context
import android.net.Uri
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.coroutineContext
import org.json.JSONArray
import org.json.JSONObject

internal data class ListenServer(
    val id: String, val address: String, val name: String, val username: String, val version: String,
    val pin: String?, val libraries: List<AbsLibrary>, val visible: Set<String>, val apiKey: Boolean = false,
    val signInAgain: Boolean = false,
    val type: ServerType = ServerType.Audiobookshelf,
    val userId: String = "",
    val extensions: Set<String> = emptySet(),
    val wifiQuality: StreamQuality = StreamQuality.Original,
    val mobileQuality: StreamQuality = StreamQuality.Low,
    val keepDownloaded: Set<String> = emptySet(),
) {
    fun json() = JSONObject().put("id", id).put("address", address).put("name", name).put("username", username)
        .put("version", version).put("pin", pin).put("libraries", JSONArray(libraries.map {
            JSONObject().put("id", it.id).put("name", it.name).put("mediaType", if (it.podcast) "podcast" else "book")
        })).put("visible", JSONArray(visible.toList())).put("apiKey", apiKey).put("signInAgain", signInAgain)
        .put("type", type.name).put("userId", userId).put("extensions", JSONArray(extensions.toList()))
        .put("wifiQuality", wifiQuality.name).put("mobileQuality", mobileQuality.name)
        .put("keepDownloaded", JSONArray(keepDownloaded.toList()))

    companion object {
        fun read(row: JSONObject) = ListenServer(row.getString("id"), row.getString("address"), row.getString("name"),
            row.getString("username"), row.getString("version"), row.absText("pin"),
            row.getJSONArray("libraries").objects().map(::AbsLibrary), row.getJSONArray("visible").let { list ->
                (0 until list.length()).mapTo(hashSetOf(), list::getString)
            }, row.optBoolean("apiKey"), row.optBoolean("signInAgain"),
            ServerType.entries.firstOrNull { it.name == row.optString("type") } ?: ServerType.Audiobookshelf,
            row.optString("userId"), row.optJSONArray("extensions").strings().toSet(),
            StreamQuality.entries.firstOrNull { it.name == row.optString("wifiQuality") } ?: StreamQuality.Original,
            StreamQuality.entries.firstOrNull { it.name == row.optString("mobileQuality") } ?: StreamQuality.Low,
            row.optJSONArray("keepDownloaded").strings().toSet())
    }
}

internal data class AbsView(
    val servers: List<ListenServer> = emptyList(),
    val rows: Map<String, AbsCatalog> = emptyMap(),
    val music: Map<String, List<MusicRow>> = emptyMap(),
    val musicPlaylists: Map<String, List<MusicPlaylist>> = emptyMap(),
    val progress: Map<AbsKey, AbsProgress> = emptyMap(),
    val downloaded: Set<AbsKey> = emptySet(),
    val downloads: Map<AbsKey, Int> = emptyMap(),
    val bookmarks: Map<AbsKey, List<JSONObject>> = emptyMap(),
    val certificates: Map<String, AbsCertificate> = emptyMap(),
    val optionsRevision: Int = 0,
    val initialized: Boolean = false,
) {
    val items get() = rows.values.flatMap { it.books + it.shows + it.episodes }
    val visibleCatalogs get() = servers.mapNotNull { server -> rows[server.id]?.let { catalog ->
        AbsCatalog(catalog.books.filter { it.library in server.visible }, catalog.shows.filter { it.library in server.visible },
            catalog.episodes.filter { it.library in server.visible })
    } }
}

internal class ServerRepository private constructor(private val context: Context) {
    private val home = File(context.noBackupFilesDir, "audiobookshelf")
    private val config = File(home, "servers.json")
    private val secrets = absSecrets(context)
    private val prefs = context.getSharedPreferences("abs-device", Context.MODE_PRIVATE)
    val device: String = prefs.getString("device", null) ?: UUID.randomUUID().toString().also {
        prefs.edit().putString("device", it).apply()
    }
    private val mutable = MutableStateFlow(AbsView())
    val view = mutable.asStateFlow()
    private val musicIndex by lazy { MusicServerIndex(ListenDatabase.get(context)) }
    private val musicClients = ConcurrentHashMap<String, MusicProtocol>()
    private val reportSequence = java.util.concurrent.atomic.AtomicLong()
    private val reportWriter = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val musicById = ConcurrentHashMap<String, Map<String, MusicRow>>()
    private val clients = ConcurrentHashMap<String, AbsClient>()
    private val refreshGate = Mutex()
    private val downloadScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloads = ConcurrentHashMap<AbsKey, Deferred<Unit>>()
    private val syncLocks = ConcurrentHashMap<String, Any>()
    private val programs = ConcurrentHashMap<AbsKey, List<AbsTrack>>()
    private val itemIndex = ConcurrentHashMap<AbsKey, AbsItem>()
    private val coverLocks = Array(16) { Any() }
    private var initialized = false

    private fun directory(id: String) = File(home, id)
    private fun diskName(value: String) = absFingerprint(value.toByteArray()).replace(":", "").lowercase()
    private fun files(key: AbsKey) = File(directory(key.server), "downloads/${diskName(key.stable)}")
    private fun resumeFile(key: AbsKey) = File(directory(key.server), "resume/${diskName(key.stable)}.json")
    fun downloadedTrack(key: AbsKey, index: Int): File? = File(files(key), "$index.audio")
        .takeIf { File(files(key), "complete").isFile && it.isFile }
    fun item(key: AbsKey): AbsItem? = itemIndex[key]
    fun episode(id: Long) = itemIndex.values.firstOrNull { it.key.episode != null && it.key.episodeId == id }
    fun setProgram(key: AbsKey, tracks: List<AbsTrack>?) {
        if (tracks.isNullOrEmpty()) programs.remove(key) else programs[key] = tracks
    }

    @Synchronized private fun readInitial() {
        if (initialized) return
        val list = runCatching { JSONArray(AtomicFile(config).readFully().toString(Charsets.UTF_8)).objects().map(ListenServer::read) }.getOrDefault(emptyList())
        mutable.value = AbsView(servers = list)
        for (server in list) {
            if (server.type.music) installMusic(server.id)
            else installRows(server.id, cachedRows(server.id))
        }
        if (list.any { it.keepDownloaded.isNotEmpty() }) AbsSyncJob.scheduleMusicDownloads(context)
        initialized = true
        mutable.update { it.copy(initialized = true) }
    }

    private fun cachedRows(id: String) = runCatching {
        JSONArray(AtomicFile(File(directory(id), "items.json")).readFully().toString(Charsets.UTF_8)).objects()
    }.getOrDefault(emptyList())

    private fun installRows(id: String, rows: List<JSONObject>) {
        val catalog = absCatalog(id, rows)
        val items = catalog.books + catalog.shows + catalog.episodes
        itemIndex.keys.removeAll { it.server == id }
        items.forEach { itemIndex[it.key] = it }
        val entries = items.mapNotNull { item -> readProgress(item.key)?.let { item.key to it } }.toMap()
        val downloaded = items.filter { File(files(it.key), "complete").isFile }.map { it.key }
        mutable.update { it.copy(rows = it.rows + (id to catalog),
            progress = it.progress.filterKeys { key -> key.server != id } + entries,
            downloaded = it.downloaded.filterNot { key -> key.server == id }.toSet() + downloaded) }
    }

    @Synchronized private fun storeServer(server: ListenServer) {
        val list = mutable.value.servers
        val updated = if (list.any { it.id == server.id }) list.map { if (it.id == server.id) server else it } else list + server
        atomicAbsWrite(config, JSONArray(updated.map(ListenServer::json)).toString().toByteArray())
        mutable.update { it.copy(servers = updated) }
    }

    @Synchronized private fun updateServer(id: String, transform: (ListenServer) -> ListenServer) {
        val old = server(id) ?: return
        val updated = transform(old)
        if (updated != old) storeServer(updated)
    }

    fun server(id: String) = mutable.value.servers.firstOrNull { it.id == id }
    private fun saveTokens(server: ListenServer, tokens: AbsTokens?) {
        secrets.write(server.id, "tokens", server.address, tokens?.let {
            JSONObject().put("access", it.access).put("refresh", it.refresh).toString()
        })
    }

    fun client(id: String): AbsClient {
        readInitial()
        return clients.computeIfAbsent(id) {
            val server = server(id) ?: throw IOException("Server is signed out.")
            val tokens = secrets.read(id, "tokens", server.address)?.let(::JSONObject)?.let {
                AbsTokens(it.getString("access"), it.getString("refresh"))
            }
            AbsClient(AbsHttp(requireNotNull(absBase(server.address)), server.pin), tokens, persist = {
                if (this.server(id) != null) saveTokens(server, it)
            }, password = {
                if (this.server(id) == null || this.server(id)?.signInAgain == true) null
                else secrets.read(id, "password", server.address)?.let { server.username to it }
            }, apiKey = { if (server.apiKey) secrets.read(id, "key", server.address) else null },
                rejected = { updateServer(id) { it.copy(signInAgain = true) } })
        }
    }

    suspend fun add(http: AbsHttp, username: String, password: String, remember: Boolean, key: String? = null, previous: ListenServer? = null,
        sso: AbsLogin? = null, pin: String? = null) = withContext(Dispatchers.IO) {
        readInitial()
        val temporary = AbsClient(http, sso?.tokens, apiKey = { key })
        val login = if (key == null) sso ?: temporary.login(username, password) else null
        val name = login?.username ?: temporary.get("/api/me").getString("username")
        val version = login?.version?.takeIf(String::isNotBlank) ?: temporary.discover().optString("serverVersion")
        val libraries = temporary.libraries().map(::AbsLibrary)
        val address = http.base.toString()
        require(previous == null || previous.address == address)
        val server = ListenServer(previous?.id ?: UUID.randomUUID().toString(), address,
            previous?.name ?: http.base.host + if (http.base.port >= 0) ":${http.base.port}" else "",
            name, version, pin, libraries, previous?.visible?.intersect(libraries.mapTo(hashSetOf(), AbsLibrary::id))
                ?: libraries.mapTo(hashSetOf(), AbsLibrary::id), key != null)
        // Store credentials before publishing the account. Nothing submits a password to another origin.
        secrets.write(server.id, "password", address, password.takeIf { remember && key == null && sso == null })
        secrets.write(server.id, "key", address, key)
        saveTokens(server, login?.tokens)
        clients.remove(server.id)
        storeServer(server)
        server
    }

    fun musicClient(id: String): MusicProtocol {
        readInitial()
        return musicClients.computeIfAbsent(id) {
            val server = server(id) ?: throw IOException("Server is signed out.")
            val http = AbsHttp(requireNotNull(absBase(server.address)), server.pin)
            fun rejected() {
                updateServer(id) { it.copy(signInAgain = true) }
            }
            fun secret(type: String) = if (this.server(id) == null) null else secrets.read(id, type, server.address)
            when (server.type) {
                ServerType.Jellyfin -> JellyfinProtocol(http, device, android.os.Build.MODEL, secret("tokens"), server.userId,
                    persist = { token -> if (this.server(id) != null) secrets.write(id, "tokens", server.address, token) },
                    password = { if (this.server(id)?.signInAgain == true) null else secret("password")?.let { server.username to it } },
                    rejected = ::rejected)
                ServerType.Subsonic -> SubsonicProtocol(http, auth = {
                    if (server.apiKey) secret("key")?.let { SubAuth(server.username, null, it) }
                    else secret("password")?.let { SubAuth(server.username, it) }
                }, initialExtensions = server.extensions, rejected = ::rejected)
                ServerType.Audiobookshelf -> throw IOException("This server does not provide music.")
            }
        }
    }

    suspend fun addMusic(http: AbsHttp, type: ServerType, username: String, password: String, remember: Boolean,
        key: String?, previous: ListenServer?, pin: String?, quick: MusicLogin? = null): ListenServer = withContext(Dispatchers.IO) {
        readInitial()
        val login = when (type) {
            ServerType.Jellyfin -> quick ?: JellyfinProtocol(http, device, android.os.Build.MODEL).login(username, password)
            ServerType.Subsonic -> SubsonicProtocol(http, { SubAuth(username, password.takeIf(String::isNotEmpty), key) }).login()
            ServerType.Audiobookshelf -> error("Audiobookshelf uses its own login.")
        }
        val address = http.base.toString()
        require(previous == null || (previous.address == address && previous.type == type))
        val server = ListenServer(previous?.id ?: UUID.randomUUID().toString(), address,
            previous?.name ?: if (type == ServerType.Jellyfin) login.name else "${login.name} · ${http.base.host}",
            login.user, login.version, pin, login.libraries,
            previous?.visible?.intersect(login.libraries.mapTo(hashSetOf(), AbsLibrary::id))
                ?: login.libraries.mapTo(hashSetOf(), AbsLibrary::id), key != null, type = type,
            userId = login.userId, extensions = login.extensions,
            wifiQuality = previous?.wifiQuality ?: StreamQuality.Original, mobileQuality = previous?.mobileQuality ?: StreamQuality.Low,
            keepDownloaded = previous?.keepDownloaded.orEmpty())
        secrets.write(server.id, "password", address, password.takeIf { key == null && quick == null && (remember || type == ServerType.Subsonic) })
        secrets.write(server.id, "key", address, key)
        secrets.write(server.id, "tokens", address, login.token)
        musicClients.remove(server.id)
        storeServer(server)
        server
    }

    suspend fun quality(id: String, wifi: Boolean, quality: StreamQuality) = withContext(Dispatchers.IO) {
        updateServer(id) { if (wifi) it.copy(wifiQuality = quality) else it.copy(mobileQuality = quality) }
    }

    private fun unmetered(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        return cm.activeNetwork != null && !cm.isActiveNetworkMetered
    }

    private fun wifi(): Boolean {
        val cm = context.getSystemService(android.net.ConnectivityManager::class.java)
        val capabilities = cm.getNetworkCapabilities(cm.activeNetwork)
        return capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true ||
            capabilities?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true
    }

    private fun installMusic(id: String) {
        val rows = musicIndex.rows(id)
        musicById[id] = rows.associateBy(MusicRow::id)
        val playlists = musicIndex.playlists(id)
        val downloaded = rows.map { MusicKey(id, it.id).storage }.filter { File(files(it), "complete").isFile }
        mutable.update { it.copy(music = it.music + (id to rows), musicPlaylists = it.musicPlaylists + (id to playlists),
            downloaded = it.downloaded + downloaded) }
    }

    private fun refreshMusic(server: ListenServer, force: Boolean, checkActive: () -> Unit) {
        val client = musicClient(server.id)
        if (pendingFiles(server.id, "music-reports").isNotEmpty()) AbsSyncJob.schedule(context)
        val libraries = client.libraries()
        updateServer(server.id) { it.copy(libraries = libraries) }
        for (library in libraries.filter { it.id in server.visible }) {
            checkActive()
            val stamp = System.currentTimeMillis()
            val since = musicIndex.cursor(server.id, library.id).incremental(stamp, force)
            val marker = client.index(library.id, since) { page ->
                checkActive()
                musicIndex.upsert(server.id, page, stamp)
            }
            val full = since == null || (server.type == ServerType.Subsonic && marker != since)
            musicIndex.finish(server.id, library.id, marker, stamp, full)
        }
        try {
            musicIndex.remember(server.id, client.playlists())
        } finally {
            installMusic(server.id)
        }
        mutable.update { it.copy(certificates = it.certificates - server.id) }
    }

    fun musicRow(key: MusicKey) = musicById[key.server]?.get(key.id)

    fun musicTrack(id: String): Track? {
        val key = MusicKey.from(id) ?: return null
        val server = server(key.server) ?: return null
        return musicRow(key)?.toTrack(server, key.storage in mutable.value.downloaded)
    }
    fun musicQuality(key: MusicKey): StreamQuality {
        val server = server(key.server) ?: throw IOException("Server is signed out.")
        return if (wifi()) server.wifiQuality else server.mobileQuality
    }

    fun musicStream(key: MusicKey, range: String?, quality: StreamQuality): java.net.HttpURLConnection =
        musicClient(key.server).stream(key.id, quality, range)

    fun musicCover(key: MusicKey): File? = cachedCover(key.storage) { musicClient(key.server).cover(key.id) }

    suspend fun lyrics(key: MusicKey): String? = withContext(Dispatchers.IO) {
        musicRow(key)?.let { musicClient(key.server).lyrics(it) }
    }

    suspend fun favourite(key: MusicKey, value: Boolean) = withContext(Dispatchers.IO) {
        musicClient(key.server).favourite(key.id, value)
        updateMusicRow(key) { it.copy(favourite = value) }
    }

    suspend fun rating(key: MusicKey, stars: Int) = withContext(Dispatchers.IO) {
        if (server(key.server)?.type != ServerType.Subsonic) return@withContext
        musicClient(key.server).rating(key.id, stars)
        updateMusicRow(key) { it.copy(rating = stars.takeIf { value -> value > 0 }) }
    }

    private fun updateMusicRow(key: MusicKey, change: (MusicRow) -> MusicRow) {
        val old = musicRow(key) ?: return
        val updated = change(old)
        // Keep the last scan stamp, so a metadata edit cannot invalidate the next full sweep.
        musicIndex.edit(key.server, updated)
        musicById.computeIfPresent(key.server) { _, rows -> rows + (updated.id to updated) }
        mutable.update { view ->
            val rows = view.music[key.server] ?: return@update view
            view.copy(music = view.music + (key.server to rows.map { if (it.id == updated.id) updated else it }))
        }
    }

    suspend fun searchMusic(server: ListenServer, query: String): List<MusicRow> = withContext(Dispatchers.IO) {
        val client = musicClient(server.id)
        val rows = server.visible.flatMap { library -> client.search(query, library) }.distinctBy(MusicRow::id)
        if (rows.isNotEmpty()) downloadScope.launch {
            try {
                indexMusicResults(server.id, rows)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: android.database.sqlite.SQLiteException) {
                // This search can still show its result even if the local cache cannot be updated.
            }
        }
        rows
    }

    suspend fun radio(key: MusicKey, seed: RadioSeed): List<MusicRow> = withContext(Dispatchers.IO) {
        val rows = musicClient(key.server).radio(key.id, seed)
        indexMusicResults(key.server, rows)
        rows
    }

    private suspend fun indexMusicResults(server: String, rows: List<MusicRow>) {
        if (rows.none { musicById[server]?.containsKey(it.id) != true }) return
        refreshGate.withLock {
            if (this.server(server) == null) return@withLock
            val new = rows.filter { musicById[server]?.containsKey(it.id) != true }
            if (new.isNotEmpty()) {
                musicIndex.upsert(server, new, System.currentTimeMillis())
                installMusic(server)
            }
        }
    }

    suspend fun saveMusicPlaylist(ref: MusicKey, old: List<String>, desired: List<String>, name: String, rename: Boolean) =
        refreshGate.withLock { withContext(Dispatchers.IO) {
            val client = musicClient(ref.server)
            try {
                if (old != desired) client.replacePlaylist(ref.id, old, desired)
                if (rename) client.renamePlaylist(ref.id, name)
            } finally {
                val updated = runCatching { client.playlist(ref.id) }.getOrNull()
                if (updated != null) rememberPlaylists(ref.server,
                    mutable.value.musicPlaylists[ref.server].orEmpty().map { if (it.id == ref.id) updated else it })
            }
        } }

    suspend fun createMusicPlaylist(server: String, name: String, ids: List<String>): MusicKey = refreshGate.withLock {
        withContext(Dispatchers.IO) {
            val client = musicClient(server)
            val id = client.createPlaylist(name, ids)
            rememberPlaylists(server, client.playlists())
            MusicKey(server, id)
        }
    }

    suspend fun deleteMusicPlaylist(key: MusicKey) = refreshGate.withLock { withContext(Dispatchers.IO) {
        musicClient(key.server).deletePlaylist(key.id)
        rememberPlaylists(key.server, mutable.value.musicPlaylists[key.server].orEmpty().filterNot { it.id == key.id })
        updateServer(key.server) { it.copy(keepDownloaded = it.keepDownloaded - key.id) }
    } }

    private fun rememberPlaylists(id: String, playlists: List<MusicPlaylist>) {
        musicIndex.remember(id, playlists)
        mutable.update { it.copy(musicPlaylists = it.musicPlaylists + (id to playlists)) }
    }

    suspend fun keepMusic(key: MusicKey, keep: Boolean) = withContext(Dispatchers.IO) {
        updateServer(key.server) { it.copy(keepDownloaded = if (keep) it.keepDownloaded + key.id else it.keepDownloaded - key.id) }
        if (keep) AbsSyncJob.scheduleMusicDownloads(context, immediate = true)
    }

    suspend fun syncKeptMusic(): Boolean = withContext(Dispatchers.IO) {
        readInitial()
        if (!unmetered()) return@withContext true
        var retry = false
        for (server in mutable.value.servers.filter { it.type.music && !it.signInAgain }) {
            for (id in server.keepDownloaded) {
                coroutineContext.ensureActive()
                if (!unmetered()) return@withContext true
                val tracks = try {
                    musicClient(server.id).playlist(id).songs.distinct()
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    retry = true
                    continue
                }
                if (syncKeptTracks(tracks, ::unmetered) { track -> download(MusicKey(server.id, track).storage) }) retry = true
            }
        }
        retry
    }

    fun reportMusic(server: String, report: MusicReport) {
        reportWriter.execute {
            try {
                synchronized(syncLock(server)) {
                    if (this.server(server) == null) return@execute
                    // Retain the newest paused/progress report per session during a long outage.
                    val folder = File(directory(server), "music-reports")
                    if (report.action == PlayReport.Progress) {
                        folder.listFiles { file -> file.name.endsWith("-${report.session}-Progress.json") }.orEmpty().forEach(File::delete)
                    }
                    val name = "%013d-%09d-%s-%s.json".format(report.at, reportSequence.incrementAndGet(), report.session, report.action.name)
                    atomicAbsWrite(File(folder, name), report.json().toString().toByteArray())
                }
                if (flushMusicReports(server, musicClient(server))) AbsSyncJob.schedule(context)
            } catch (_: Exception) { AbsSyncJob.schedule(context) }
        }
    }

    private fun flushMusicReports(server: String, client: MusicProtocol): Boolean = synchronized(syncLock(server)) {
        replayMusicReports(pendingFiles(server, "music-reports").sortedBy(File::getName), read = { file ->
            AtomicFile(file).openRead().use { decodeMusicReport(it.readPodcastBytes(32 * 1024)) }
        }, remove = { AtomicFile(it).delete() }, report = client::report)
    }

    suspend fun trust(id: String, certificate: AbsCertificate) = withContext(Dispatchers.IO) {
        if (server(id) == null || mutable.value.certificates[id] != certificate) return@withContext
        updateServer(id) { it.copy(pin = certificate.fingerprint) }
        clients.remove(id)
        musicClients.remove(id)
        mutable.update { it.copy(certificates = it.certificates - id) }
    }

    suspend fun enabled(id: String, library: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        updateServer(id) { it.copy(visible = if (enabled) it.visible + library else it.visible - library) }
    }

    fun showOptions(id: Long) = ShowSettings(speedStep = prefs.getInt("$id.speed", 10), skipSilence = prefs.getBoolean("$id.silence", false))

    suspend fun options(id: Long, settings: ShowSettings) = withContext(Dispatchers.IO) {
        prefs.edit().putInt("$id.speed", settings.speedStep).putBoolean("$id.silence", settings.skipSilence).apply()
        mutable.update { it.copy(optionsRevision = it.optionsRevision + 1) }
    }

    fun remembers(server: ListenServer) = server.type != ServerType.Subsonic && runCatching { secrets.read(server.id, "password", server.address) != null }.getOrDefault(false)
    suspend fun forget(server: ListenServer) = withContext(Dispatchers.IO) {
        if (server.type != ServerType.Subsonic) secrets.write(server.id, "password", server.address, null)
    }

    suspend fun signOut(server: ListenServer) = refreshGate.withLock {
        withContext(Dispatchers.IO) {
            val logout = runCatching {
                if (server.type.music) musicClient(server.id)::logout else client(server.id)::logout
            }.getOrNull()
            downloads.entries.filter { it.key.server == server.id }.forEach { it.value.cancel() }
            synchronized(this@ServerRepository) {
                val updated = mutable.value.servers.filterNot { it.id == server.id }
                atomicAbsWrite(config, JSONArray(updated.map(ListenServer::json)).toString().toByteArray())
                mutable.update { it.copy(servers = updated, rows = it.rows - server.id,
                    music = it.music - server.id, musicPlaylists = it.musicPlaylists - server.id,
                    downloaded = it.downloaded.filterNot { key -> key.server == server.id }.toSet(),
                    progress = it.progress.filterKeys { key -> key.server != server.id },
                    bookmarks = it.bookmarks.filterKeys { key -> key.server != server.id },
                    certificates = it.certificates - server.id) }
            }
            try {
                logout?.invoke()
            } catch (_: IOException) {
                // The local sign-out still completes when the server is unreachable.
            } finally {
                secrets.wipe(server.id, server.address)
                clients.remove(server.id)
                musicClients.remove(server.id)
                musicById.remove(server.id)
                if (server.type.music) musicIndex.forget(server.id)
                itemIndex.keys.removeAll { it.server == server.id }
                programs.keys.removeAll { it.server == server.id }
                directory(server.id).deleteRecursively()
            }
        }
    }

    suspend fun refresh(forceMusic: Boolean = false): Set<String> = refreshGate.withLock {
        withContext(Dispatchers.IO) {
            readInitial()
            buildSet {
                for (server in mutable.value.servers) {
                    coroutineContext.ensureActive()
                    if (server.signInAgain) continue
                    try {
                        if (server.type.music) {
                            val scope = coroutineContext
                            refreshMusic(server, forceMusic) { scope.ensureActive() }
                            continue
                        }
                        val client = client(server.id)
                        client.credentials.maintain()
                        uploadOffline(server.id, client)
                        if (refreshProgress(server, client)) add(server.name)
                        val rows = mutableListOf<JSONObject>()
                        val seen = hashSetOf<String>()
                        val libraries = client.libraries().map(::AbsLibrary)
                        updateServer(server.id) { it.copy(libraries = libraries) }
                        for (library in libraries.filter { it.id in server.visible }) {
                            var page = 0
                            while (true) {
                                coroutineContext.ensureActive()
                                val items = client.items(library.id, page++)
                                if (items.isEmpty()) break
                                for (summary in items) {
                                    coroutineContext.ensureActive()
                                    // Title-sorted pages can repeat an item across a page boundary when the library changes mid-sync.
                                    if (seen.add(summary.getString("id"))) rows.add(client.item(summary.getString("id")))
                                }
                                if (items.size < 100) break
                            }
                        }
                        // Retain disabled libraries' cache for already-downloaded files and restored queues.
                        val active = libraries.filter { it.id in server.visible }.mapTo(hashSetOf(), AbsLibrary::id)
                        rows.addAll(cachedRows(server.id).filter { it.optString("libraryId") !in active })
                        atomicAbsWrite(File(directory(server.id), "items.json"), JSONArray(rows).toString().toByteArray())
                        installRows(server.id, rows)
                        mutable.update { it.copy(certificates = it.certificates - server.id) }
                        fetchBookmarks(server, client)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: AbsTlsFailure) {
                        mutable.update { it.copy(certificates = it.certificates + (server.id to e.certificate)) }
                    } catch (_: Exception) {
                        // Offline inventory and completed downloads remain available.
                    }
                }
            }
        }
    }

    private fun fetchBookmarks(server: ListenServer, client: AbsClient) {
        val rows = try { client.get("/api/me/bookmarks").getJSONArray("bookmarks").objects() }
        catch (e: AbsHttpError) { if (e.status == 404) return else throw e }
        mutable.update { state ->
            val bookmarks = rows.groupBy { AbsKey(server.id, it.getString("libraryItemId")) }
            state.copy(bookmarks = state.bookmarks.filterKeys { it.server != server.id } + bookmarks)
        }
    }

    fun refreshProgress(server: ListenServer, client: AbsClient): Boolean {
        var changed = false
        for (row in client.progress()) {
            val key = AbsKey(server.id, row.getString("libraryItemId"), row.absText("episodeId"))
            val local = readProgress(key)
            val remote = AbsProgress.read(row)
            if (absNewest(local, remote) == remote && remote != local) {
                saveProgress(key, remote)
                if (remote.position != local?.position || remote.finished != local?.finished) changed = true
            }
        }
        return changed
    }

    fun readProgress(key: AbsKey): AbsProgress? = runCatching {
        AbsProgress.read(JSONObject(AtomicFile(resumeFile(key)).readFully().toString(Charsets.UTF_8)))
    }.getOrNull()

    @Synchronized fun saveProgress(key: AbsKey, progress: AbsProgress) {
        if (server(key.server) == null || absNewest(readProgress(key), progress) != progress) return
        atomicAbsWrite(resumeFile(key), progress.json().toString().toByteArray())
        mutable.update { it.copy(progress = it.progress + (key to progress)) }
    }

    private fun syncLock(server: String) = syncLocks.computeIfAbsent(server) { Any() }

    fun saveOffline(session: AbsOfflineSession) {
        val id = session.item.key.server
        synchronized(syncLock(id)) {
            if (server(id) == null) return
            atomicAbsWrite(File(directory(id), "offline/${diskName(session.id)}.json"), session.payload(device).toString().toByteArray())
        }
        AbsSyncJob.schedule(context)
    }

    private fun pendingFiles(server: String, kind: String) =
        File(directory(server), kind).listFiles { file -> file.extension == "json" }.orEmpty()

    suspend fun flushPending(): Boolean = withContext(Dispatchers.IO) {
        readInitial()
        var retry = false
        for (server in mutable.value.servers) {
            coroutineContext.ensureActive()
            if (server.signInAgain) continue
            try {
                if (server.type.music) {
                    if (pendingFiles(server.id, "music-reports").isNotEmpty() && flushMusicReports(server.id, musicClient(server.id))) retry = true
                } else if (pendingFiles(server.id, "offline").isNotEmpty() || pendingFiles(server.id, "marks").isNotEmpty()) {
                    uploadOffline(server.id, client(server.id))
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                if (this@ServerRepository.server(server.id)?.signInAgain == false) retry = true
            }
        }
        retry
    }

    fun uploadOffline(server: String, client: AbsClient) = synchronized(syncLock(server)) {
        for (file in pendingFiles(server, "offline").sortedBy(File::lastModified)) {
            val data = JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
            client.localSession(data)
            AtomicFile(file).delete()
        }
        val marks = pendingFiles(server, "marks")
        val remote = if (marks.isEmpty()) emptyMap() else client.progress().associateBy {
            it.optString("libraryItemId") to it.absText("episodeId")
        }
        for (file in marks) {
            val data = JSONObject(AtomicFile(file).readFully().toString(Charsets.UTF_8))
            val id = data.getString("item")
            val episode = data.absText("episode")
            val latest = remote[id to episode]?.let(AbsProgress::read)
            val local = AbsProgress.read(data)
            if (absNewest(local, latest) == local) {
                data.remove("item")
                data.remove("episode")
                client.updateProgress(id, episode, data.put("progress", if (local.finished) 1 else 0))
            }
            AtomicFile(file).delete()
        }
    }

    suspend fun mark(key: AbsKey, finished: Boolean) = withContext(Dispatchers.IO) {
        val item = item(key) ?: return@withContext
        val value = AbsProgress(if (finished) item.duration else 0, System.currentTimeMillis(), finished)
        saveProgress(key, value)
        try {
            client(key.server).updateProgress(key.item, key.episode, value.json().put("progress", if (finished) 1 else 0))
        } catch (_: IOException) {
            synchronized(syncLock(key.server)) {
                val file = File(directory(key.server), "marks/${diskName(key.stable)}.json")
                atomicAbsWrite(file, value.json().put("item", key.item).put("episode", key.episode ?: JSONObject.NULL).toString().toByteArray())
            }
            AbsSyncJob.schedule(context)
        }
    }

    suspend fun addBookmark(key: AbsKey, title: String, position: Long) = withContext(Dispatchers.IO) {
        val client = client(key.server)
        val body = JSONObject().put("title", title).put("time", position / 1000.0)
        client.request("POST", "/api/me/item/${absEncode(key.item)}/bookmark", body)
        server(key.server)?.let { fetchBookmarks(it, client) }
    }

    fun openTrack(key: AbsKey, index: Int, range: String?): java.net.HttpURLConnection {
        val track = programs[key]?.getOrNull(index) ?: item(key)?.tracks?.getOrNull(index)
            ?: throw IOException("Audiobookshelf track is unavailable.")
        val client = client(key.server)
        return client.openMedia(absEndpoint(client.http.base, track.path), range)
    }

    fun cover(key: AbsKey): File? {
        if (item(key.copy(episode = null))?.hasCover != true && item(key)?.hasCover != true) return null
        return cachedCover(key) {
            val client = client(key.server)
            val url = client.http.url("/api/items/${absEncode(key.item)}/cover?width=600&format=jpeg")
            val connection = client.openMedia(url, null)
            try { connection.inputStream.use { it.readPodcastBytes(2 * 1024 * 1024) } }
            finally { connection.disconnect() }
        }
    }

    private fun cachedCover(key: AbsKey, fetch: () -> ByteArray): File? {
        val lock = coverLocks[key.item.hashCode() and (coverLocks.size - 1)]
        return synchronized(lock) {
            val file = File(directory(key.server), "covers/${diskName(key.item)}.jpg")
            if (file.isFile) return@synchronized file
            try {
                val bytes = fetch()
                if (server(key.server) == null) return@synchronized null
                atomicAbsWrite(file, bytes)
                file
            } catch (_: IOException) { null }
        }
    }

    suspend fun download(key: AbsKey) {
        val work = downloads.computeIfAbsent(key) {
            downloadScope.async(start = CoroutineStart.LAZY) { downloadFiles(key) }
        }
        work.invokeOnCompletion { downloads.remove(key, work) }
        work.await()
    }

    private suspend fun downloadFiles(key: AbsKey) = withContext(Dispatchers.IO) {
        val music = key.episode == "music"
        val item = if (music) null else item(key) ?: throw IOException("Item is unavailable.")
        val tracks = item?.tracks?.size ?: 1
        if (downloadedTrack(key, 0) != null || key in mutable.value.downloaded || key in mutable.value.downloads) return@withContext
        mutable.update { it.copy(downloads = it.downloads + (key to 0)) }
        val folder = files(key)
        try {
            folder.mkdirs()
            for (index in 0 until tracks) {
                val connection = if (music) musicStream(MusicKey(key.server, key.item), null, StreamQuality.Original)
                    else openTrack(key, index, null)
                val length = connection.contentLengthLong
                try {
                    connection.inputStream.use { source ->
                        File(folder, "$index.audio").outputStream().use { target ->
                            val buffer = ByteArray(64 * 1024)
                            var copied = 0L
                            while (true) {
                                coroutineContext.ensureActive()
                                if (server(key.server) == null) throw IOException("Server is signed out.")
                                val count = source.read(buffer)
                                if (count < 0) break
                                target.write(buffer, 0, count)
                                copied += count
                                val fraction = if (length > 0) (copied.toDouble() / length).coerceIn(0.0, 1.0) else 0.0
                                val percent = ((index + fraction) * 100 / tracks).toInt().coerceAtMost(99)
                                mutable.update { if (it.downloads[key] == percent) it else it.copy(downloads = it.downloads + (key to percent)) }
                            }
                            if (copied == 0L || (length > 0 && copied != length)) throw IOException("Incomplete download.")
                        }
                    }
                } finally { connection.disconnect() }
            }
            if (item != null) {
                cover(key)
                atomicAbsWrite(File(folder, "chapters.json"), JSONArray(item.chapters.map {
                    JSONObject().put("title", it.title).put("part", it.part).put("start", it.start).put("end", it.end)
                }).toString().toByteArray())
            } else musicRow(MusicKey(key.server, key.item))?.cover?.let { musicCover(MusicKey(key.server, it)) }
            atomicAbsWrite(File(folder, "complete"), byteArrayOf(1))
            mutable.update { it.copy(downloaded = it.downloaded + key) }
        } catch (e: Exception) {
            folder.deleteRecursively()
            throw e
        } finally {
            mutable.update { it.copy(downloads = it.downloads - key) }
        }
    }

    suspend fun removeDownload(key: AbsKey) = withContext(Dispatchers.IO) {
        files(key).deleteRecursively()
        mutable.update { it.copy(downloaded = it.downloaded - key) }
    }

    companion object {
        @Volatile private var instance: ServerRepository? = null
        fun get(context: Context): ServerRepository = instance ?: synchronized(this) {
            instance ?: ServerRepository(context.applicationContext).also { instance = it }
        }
    }
}
