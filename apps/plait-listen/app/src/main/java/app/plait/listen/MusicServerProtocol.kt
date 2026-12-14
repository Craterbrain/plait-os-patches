package app.plait.listen

import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.ensureActive
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject

internal enum class ServerType(val label: String) {
    Audiobookshelf("Audiobookshelf"), Jellyfin("Jellyfin"), Subsonic("Subsonic-compatible");
    val music get() = this != Audiobookshelf
}

internal enum class StreamQuality(val label: String, val kbps: Int, val opus: Boolean = false) {
    Original("Original", 0), High("320 kbps", 320), Medium("192 kbps", 192), Low("128 kbps", 128),
    Opus("Opus · 128 kbps", 128, true)
}

internal data class MusicLogin(val user: String, val userId: String, val token: String?, val version: String,
    val name: String, val libraries: List<AbsLibrary>, val extensions: Set<String> = emptySet()) {
    override fun toString() = "MusicLogin(${user}, ${version})"
}

internal data class MusicKey(val server: String, val id: String) {
    val storage get() = AbsKey(server, id, "music")
    val uri get() = "musicserver://$server/${absEncode(id)}"
    fun art(cover: String = id) = "musicserver://$server/${absEncode(cover)}/cover"

    companion object {
        fun from(value: String?): MusicKey? {
            if (value?.startsWith("musicserver://") != true) return null
            val parsed = runCatching { URI(value) }.getOrNull() ?: return null
            val server = parsed.host ?: return null
            val id = parsed.rawPath.removePrefix("/").substringBefore('/').takeIf(String::isNotBlank) ?: return null
            return MusicKey(server, java.net.URLDecoder.decode(id.replace("+", "%2B"), "UTF-8"))
        }
    }
}

internal data class MusicRow(
    val id: String, val library: String, val title: String, val artist: String?, val album: String?,
    val albumArtist: String?, val albumId: String?, val artistId: String?, val genre: String?, val duration: Long,
    val track: Int?, val disc: Int?, val year: Int?, val cover: String?, val format: String?, val size: Long?,
    val date: Long, val rating: Int?, val favourite: Boolean, val plays: Long, val artistIds: List<String> = emptyList(),
) {
    fun encode() = JSONObject().put("id", id).put("library", library).put("title", title).put("artist", artist)
        .put("album", album).put("albumArtist", albumArtist).put("albumId", albumId).put("artistId", artistId)
        .put("genre", genre).put("duration", duration).put("track", track).put("disc", disc).put("year", year)
        .put("cover", cover).put("format", format).put("size", size).put("date", date).put("rating", rating)
        .put("favourite", favourite).put("plays", plays).put("artistIds", JSONArray(artistIds))

    companion object {
        fun decode(row: JSONObject) = MusicRow(row.getString("id"), row.getString("library"), row.getString("title"),
            row.absText("artist"), row.absText("album"), row.absText("albumArtist"), row.absText("albumId"),
            row.absText("artistId"), row.absText("genre"), row.optLong("duration"), row.positive("track"),
            row.positive("disc"), row.positive("year"), row.absText("cover"), row.absText("format"),
            row.optLong("size").takeIf { it > 0 }, row.optLong("date"), row.positive("rating"), row.optBoolean("favourite"),
            row.optLong("plays"), row.optJSONArray("artistIds").strings())
    }
}

internal data class MusicPlaylist(val id: String, val name: String, val songs: List<String>, val entries: List<String> = emptyList())
internal data class QuickConnect(val code: String, val secret: String) {
    override fun toString() = "QuickConnect(redacted)"
}
internal enum class PlayReport { Start, Progress, Stop, Played }
internal data class MusicReport(val id: String, val action: PlayReport, val position: Long, val paused: Boolean, val session: String, val at: Long = System.currentTimeMillis()) {
    fun json() = JSONObject().put("id", id).put("action", action.name).put("position", position)
        .put("paused", paused).put("session", session).put("at", at)
    companion object {
        fun read(row: JSONObject) = MusicReport(row.getString("id"), PlayReport.valueOf(row.getString("action")),
            row.getLong("position"), row.getBoolean("paused"), row.getString("session"), row.getLong("at"))
    }
}

internal interface MusicProtocol {
    fun libraries(): List<AbsLibrary>
    fun index(library: String, since: String?, page: (List<MusicRow>) -> Unit): String?
    fun stream(id: String, quality: StreamQuality, range: String?): HttpURLConnection
    fun cover(id: String): ByteArray
    fun lyrics(row: MusicRow): String?
    fun favourite(id: String, enabled: Boolean)
    fun rating(id: String, stars: Int)
    fun report(event: MusicReport)
    fun playlists(): List<MusicPlaylist>
    fun playlist(id: String): MusicPlaylist
    fun createPlaylist(name: String, ids: List<String>): String
    fun replacePlaylist(id: String, old: List<String>, desired: List<String>)
    fun renamePlaylist(id: String, name: String)
    fun deletePlaylist(id: String)
    fun radio(id: String, seed: RadioSeed): List<MusicRow>
    fun search(text: String, library: String): List<MusicRow>
    fun logout()
}

internal data class MusicReportContext(val key: MusicKey, val session: String, val paused: Boolean)

internal fun playedMusicReport(key: MusicKey, position: Long, active: MusicReportContext?, departed: MusicReportContext?): MusicReport? =
    (active?.takeIf { it.key == key } ?: departed?.takeIf { it.key == key })?.let {
        MusicReport(key.id, PlayReport.Played, position, it.paused, it.session)
    }

internal enum class RadioSeed { Song, Album, Artist }
internal fun subRadioAction(seed: RadioSeed) = if (seed == RadioSeed.Artist) "getSimilarSongs2" else "getSimilarSongs"

internal fun requireSubsonicAuth(auth: () -> SubAuth?, signedOut: Boolean, rejected: () -> Unit): SubAuth {
    if (signedOut) throw AbsHttpError(401)
    return auth() ?: run {
        rejected()
        throw AbsHttpError(401)
    }
}

internal fun permanentMusicReportFailure(status: Int) =
    status in 400..499 && status !in setOf(401, 408, 425, 429)

internal fun decodeMusicReport(bytes: ByteArray): MusicReport {
    if (!boundedJson(bytes)) throw IOException("Invalid play report")
    return MusicReport.read(JSONObject(bytes.toString(Charsets.UTF_8)))
}

internal fun <T> replayMusicReports(records: List<T>, read: (T) -> MusicReport, remove: (T) -> Unit,
    report: (MusicReport) -> Unit): Boolean {
    val deferred = hashSetOf<String>()
    for (record in records) {
        val event = try {
            read(record)
        } catch (_: IOException) {
            remove(record)
            continue
        } catch (_: org.json.JSONException) {
            remove(record)
            continue
        } catch (_: IllegalArgumentException) {
            remove(record)
            continue
        }
        if (event.session in deferred) continue
        try {
            report(event)
            remove(record)
        } catch (e: AbsHttpError) {
            if (permanentMusicReportFailure(e.status)) remove(record) else deferred += event.session
        } catch (_: IOException) {
            deferred += event.session
        } catch (_: org.json.JSONException) {
            deferred += event.session
        }
    }
    return deferred.isNotEmpty()
}

internal suspend fun syncKeptTracks(tracks: List<String>, unmetered: () -> Boolean,
    download: suspend (String) -> Unit): Boolean {
    var retry = false
    for (track in tracks) {
        kotlin.coroutines.coroutineContext.ensureActive()
        if (!unmetered()) return true
        try {
            download(track)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            retry = true
        }
    }
    return retry
}

/** A progressive media period reopens its data source at extractor-selected byte offsets. */
internal class MusicStreamQuality(private val choose: (MusicKey) -> StreamQuality) {
    private var selected: Pair<MusicKey, StreamQuality>? = null
    fun forItem(key: MusicKey): StreamQuality {
        selected?.takeIf { it.first == key }?.let { return it.second }
        return choose(key).also { selected = key to it }
    }
}

/** A download can finish mid-stream. Keep the same representation across byte seeks. */
internal class MediaPeriodFile(private val find: (AbsKey, Int) -> java.io.File?) {
    private data class Selection(val key: AbsKey, val track: Int, val file: java.io.File?)
    private var selected: Selection? = null

    fun forTrack(key: AbsKey, track: Int): java.io.File? {
        selected?.takeIf { it.key == key && it.track == track }?.let { return it.file }
        return find(key, track).also { selected = Selection(key, track, it) }
    }
}

internal fun serverIndexTime(response: AbsResponse): Instant? =
    response.header("Date").singleOrNull()?.let { date ->
        runCatching { java.time.ZonedDateTime.parse(date, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
            .getOrNull()?.minusSeconds(5)
    }

internal fun query(values: List<Pair<String, String>>) =
    values.joinToString("&") { (key, value) -> "${absEncode(key)}=${absEncode(value)}" }
private fun path(id: String) = absEncode(id)
internal fun JSONArray?.strings(): List<String> = if (this == null) emptyList()
    else (0 until length()).mapNotNull { opt(it) as? String }
internal fun JSONObject.positive(name: String) = optInt(name).takeIf { it > 0 }
private fun musicDate(row: JSONObject, key: String) = row.absText(key)?.let {
    runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
} ?: 0L

internal fun jellyHeader(device: String, model: String, token: String? = null): String {
    fun quote(input: String) = input.filter { it.code in 32..126 && it != '"' && it != '\\' }
    return """MediaBrowser Client="Plait Listen", Device="${quote(model)}", DeviceId="${quote(device)}", Version="${BuildConfig.VERSION_NAME}"""" +
        (token?.let { """, Token="${quote(it)}"""" } ?: "")
}

internal fun jellyTrack(row: JSONObject, library: String): MusicRow {
    val data = row.optJSONObject("UserData") ?: JSONObject()
    val artists = row.optJSONArray("ArtistItems")?.objects().orEmpty()
    val media = row.optJSONArray("MediaSources")?.optJSONObject(0)
    val id = row.getString("Id")
    return MusicRow(id, library, row.optString("Name", "Untitled track"),
        row.optJSONArray("Artists").strings().joinToString(", ").takeIf(String::isNotEmpty),
        row.absText("Album"), row.absText("AlbumArtist"), row.absText("AlbumId"), artists.firstOrNull()?.absText("Id"),
        row.optJSONArray("Genres").strings().firstOrNull(), row.optLong("RunTimeTicks") / 10_000,
        row.positive("IndexNumber"), row.positive("ParentIndexNumber"), row.positive("ProductionYear"),
        if (row.optJSONObject("ImageTags")?.has("Primary") == true) id else row.absText("AlbumId"),
        media?.absText("Container") ?: row.absText("Container"), media?.optLong("Size")?.takeIf { it > 0 },
        musicDate(row, "DateCreated"), data.optDouble("Rating").takeIf { it.isFinite() && it > 0 }?.let {
            kotlin.math.round(it / 2).toInt().coerceIn(1, 5)
        }, data.optBoolean("IsFavorite"), data.optLong("PlayCount"), artists.mapNotNull { it.absText("Id") })
}

private const val JELLY_FIELDS = "DateCreated,MediaSources,Genres,ParentId"
internal fun jellyStreamParams(user: String, device: String, quality: StreamQuality): List<Pair<String, String>> {
    val common = listOf("UserId" to user, "DeviceId" to device, "EnableRedirection" to "true", "MaxAudioChannels" to "8")
    return if (quality == StreamQuality.Original) common + ("Container" to "mp3,aac,m4a,mp4,flac,ogg,opus,wav,webm")
    else common + listOf("Container" to if (quality.opus) "ogg" else "aac",
        "AudioCodec" to if (quality.opus) "opus" else "aac", "TranscodingContainer" to if (quality.opus) "ogg" else "aac",
        "TranscodingProtocol" to "http", "MaxStreamingBitrate" to (quality.kbps * 1000).toString(),
        "AudioBitRate" to (quality.kbps * 1000).toString())
}

internal fun musicMediaConnection(http: AbsHttp, address: URI, authorization: String?, range: String?,
    redirects: Boolean): HttpURLConnection {
    var target = address
    repeat(5) {
        val connection = http.connection(target)
        try {
            authorization?.let { connection.setRequestProperty("Authorization", it) }
            range?.let { connection.setRequestProperty("Range", it) }
            val code = connection.responseCode
            if (code in 200..299) return connection
            if (redirects && code in setOf(301, 302, 303, 307, 308)) {
                val location = connection.getHeaderField("Location") ?: throw IOException("Missing media location.")
                target = absEndpoint(http.base, target.resolve(location).toString())
                if (target.hasQueryName(setOf("api_key", "apikey"))) {
                    throw IOException("The server returned a credential in a media URL.")
                }
            } else throw AbsHttpError(code)
        } catch (e: Exception) {
            connection.disconnect()
            // URLConnection failures can contain the authenticated stream URL.
            if (e is AbsHttpError || e is AbsTlsFailure) throw e
            if (e is IOException) throw IOException("Couldn’t open the server audio.")
            throw e
        }
        connection.disconnect()
    }
    throw IOException("Too many media redirects.")
}

internal class JellyfinProtocol(
    val http: AbsHttp, private val device: String, private val model: String = "Android",
    initialToken: String? = null, initialUser: String = "", persist: (String?) -> Unit = {},
    password: () -> Pair<String, String>? = { null }, rejected: () -> Unit = {},
) : MusicProtocol {
    @Volatile private var user = initialUser
    private val credentials = AbsCredentialSession(initialToken?.let { AbsTokens(it, "") }, { persist(it?.access) },
        exchange = { throw AbsHttpError(401) }, relogin = { password()?.let { signIn(it.first, it.second).also(::applyLogin).toTokens() } },
        rejected = rejected)
    private data class Auth(val name: String, val user: String, val token: String) {
        override fun toString() = "Auth(redacted)"
        fun toTokens() = AbsTokens(token, "")
    }
    private fun info(raw: JSONObject) = Auth(raw.getJSONObject("User").getString("Name"),
        raw.getJSONObject("User").getString("Id"), raw.getString("AccessToken"))
    private fun applyLogin(auth: Auth) { user = auth.user }
    private fun signIn(name: String, password: String) = info(http.request("POST", "/Users/AuthenticateByName",
        JSONObject().put("Username", name).put("Pw", password), mapOf("Authorization" to jellyHeader(device, model))).json())
    fun discover() = http.request("GET", "/System/Info/Public").json()
    fun login(name: String, password: String): MusicLogin = finishLogin(signIn(name, password))
    fun quickEnabled(): Boolean = http.request("GET", "/QuickConnect/Enabled").body.toString(Charsets.UTF_8).trim().equals("true", true)
    fun quickStart(): QuickConnect {
        val result = http.request("POST", "/QuickConnect/Initiate", headers = mapOf("Authorization" to jellyHeader(device, model))).json()
        return QuickConnect(result.getString("Code"), result.getString("Secret"))
    }
    fun quickCheck(request: QuickConnect): MusicLogin? {
        val headers = mapOf("Authorization" to jellyHeader(device, model))
        val status = http.request("GET", "/QuickConnect/Connect?secret=${path(request.secret)}", headers = headers).json()
        if (!status.optBoolean("Authenticated")) return null
        return finishLogin(info(http.request("POST", "/Users/AuthenticateWithQuickConnect",
            JSONObject().put("Secret", request.secret), headers).json()))
    }
    private fun finishLogin(auth: Auth): MusicLogin {
        applyLogin(auth)
        credentials.change(auth.toTokens())
        val info = discover()
        return MusicLogin(auth.name, user, auth.token, info.optString("Version"), info.optString("ServerName", http.base.host), libraries())
    }
    private fun send(method: String, path: String, body: JSONObject? = null) = credentials.authorized {
        http.request(method, path, body, mapOf("Authorization" to jellyHeader(device, model, it)))
    }
    private fun get(path: String) = send("GET", path).json()
    override fun libraries() = get("/UserViews?userId=${path(user)}").getJSONArray("Items").objects()
        .filter { it.optString("CollectionType") == "music" }.map { AbsLibrary(it.getString("Id"), it.getString("Name"), false) }

    override fun index(library: String, since: String?, page: (List<MusicRow>) -> Unit): String? {
        var cursor: Instant? = null
        val base = listOf("UserId" to user, "ParentId" to library, "Recursive" to "true",
            "IncludeItemTypes" to "Audio,MusicAlbum,MusicArtist", "Fields" to JELLY_FIELDS,
            "EnableUserData" to "true", "SortBy" to "Id")
        fun scan(marker: Pair<String, String>?) {
            paginate(500) { from, limit ->
                val args = base + listOf("StartIndex" to "$from", "Limit" to "$limit") + listOfNotNull(marker)
                val response = send("GET", "/Items?${query(args)}")
                if (cursor == null) cursor = serverIndexTime(response)
                val rows = response.json().getJSONArray("Items").objects()
                page(rows.filter { it.optString("Type") == "Audio" }.map { jellyTrack(it, library) })
                rows.size
            }
        }
        scan(since?.let { "MinDateLastSaved" to it })
        if (since != null) scan("MinDateLastSavedForUser" to since)
        return cursor?.toString()
    }

    override fun search(text: String, library: String): List<MusicRow> {
        val args = listOf("UserId" to user, "ParentId" to library, "Recursive" to "true", "IncludeItemTypes" to "Audio",
            "SearchTerm" to text, "Fields" to JELLY_FIELDS, "EnableUserData" to "true", "Limit" to "50")
        return get("/Items?${query(args)}").getJSONArray("Items").objects().map { jellyTrack(it, library) }
    }

    override fun stream(id: String, quality: StreamQuality, range: String?) = credentials.authorized { token ->
        musicMediaConnection(http, http.url("/Audio/${path(id)}/universal?${query(jellyStreamParams(user, device, quality))}"),
            jellyHeader(device, model, token), range, redirects = true)
    }

    override fun cover(id: String) = send("GET", "/Items/${path(id)}/Images/Primary?maxWidth=600").body
    override fun lyrics(row: MusicRow): String? = get("/Audio/${path(row.id)}/Lyrics").optJSONArray("Lyrics")
        ?.objects()?.mapNotNull { it.absText("Text") }?.joinToString("\n")?.takeIf(String::isNotBlank)
    override fun favourite(id: String, enabled: Boolean) {
        send(if (enabled) "POST" else "DELETE", "/UserFavoriteItems/${path(id)}?userId=${path(user)}")
    }
    // Jellyfin 10.11 exposes boolean Likes for this write endpoint. Keep arbitrary stars in Listen.
    override fun rating(id: String, stars: Int) = Unit
    override fun report(event: MusicReport) {
        // Jellyfin sets Played and increments PlayCount on Sessions/Playing.
        if (event.action == PlayReport.Played) return
        val body = JSONObject().put("ItemId", event.id).put("PositionTicks", event.position.coerceAtLeast(0) * 10_000)
            .put("IsPaused", event.paused).put("CanSeek", true).put("PlaySessionId", event.session)
            .put("PlayMethod", "DirectPlay")
        val route = when (event.action) {
            PlayReport.Start -> ""
            PlayReport.Progress -> "/Progress"
            PlayReport.Stop -> "/Stopped"
            PlayReport.Played -> error("Handled above")
        }
        send("POST", "/Sessions/Playing$route", body)
    }

    override fun playlists(): List<MusicPlaylist> = get("/Items?userId=${path(user)}&Recursive=true&IncludeItemTypes=Playlist")
        .getJSONArray("Items").objects().filter { it.optString("MediaType") in setOf("", "Audio", "Unknown") }
        .map { playlist(it.getString("Id")) }
    override fun playlist(id: String): MusicPlaylist {
        val meta = get("/Items/${path(id)}?userId=${path(user)}")
        val entries = mutableListOf<JSONObject>()
        paginate(500) { from, limit ->
            val page = get("/Playlists/${path(id)}/Items?UserId=${path(user)}&StartIndex=$from&Limit=$limit").getJSONArray("Items").objects()
            entries.addAll(page)
            page.size
        }
        return MusicPlaylist(id, meta.getString("Name"), entries.map { it.getString("Id") },
            entries.map { it.optString("PlaylistItemId") })
    }
    override fun createPlaylist(name: String, ids: List<String>) = send("POST", "/Playlists",
        JSONObject().put("Name", name).put("Ids", JSONArray(ids)).put("UserId", user).put("MediaType", "Audio").put("IsPublic", false))
        .json().getString("Id")

    override fun replacePlaylist(id: String, old: List<String>, desired: List<String>) {
        val live = playlist(id)
        if (live.songs != old) throw IOException("The playlist changed on the server.")
        val route = "/Playlists/${path(id)}/Items"
        val common = commonPlaylistPrefix(old, desired)
        if (old.size == desired.size && old.groupingBy { it }.eachCount() == desired.groupingBy { it }.eachCount() &&
            live.entries.all(String::isNotBlank)
        ) {
            val items = old.toMutableList()
            val entries = live.entries.toMutableList()
            for (index in desired.indices) {
                if (items[index] == desired[index]) continue
                val from = (index + 1 until items.size).first { items[it] == desired[index] }
                send("POST", "$route/${path(entries[from])}/Move/$index")
                items.add(index, items.removeAt(from))
                entries.add(index, entries.removeAt(from))
            }
        } else {
            val prefix = common.coerceAtMost(live.entries.size)
            val remove = live.entries.drop(prefix)
            if (remove.any(String::isBlank)) throw IOException("The server did not return playlist entry IDs.")
            remove.chunked(100).forEach { ids -> send("DELETE", "$route?entryIds=${path(ids.joinToString(","))}") }
            desired.drop(prefix).chunked(100).forEach { ids -> send("POST", "$route?ids=${path(ids.joinToString(","))}&userId=${path(user)}") }
        }
    }
    override fun renamePlaylist(id: String, name: String) {
        val details = get("/Playlists/${path(id)}")
        send("POST", "/Playlists/${path(id)}", details.put("Name", name))
    }
    override fun deletePlaylist(id: String) { send("DELETE", "/Items/${path(id)}") }
    override fun radio(id: String, seed: RadioSeed) = get("/Items/${path(id)}/InstantMix?userId=${path(user)}&limit=50&fields=$JELLY_FIELDS")
        .getJSONArray("Items").objects().map { jellyTrack(it, "") }
    override fun logout() = credentials.end { tokens ->
        http.request("POST", "/Sessions/Logout", headers = mapOf("Authorization" to jellyHeader(device, model, tokens.access)))
    }
}

internal fun commonPlaylistPrefix(old: List<String>, desired: List<String>) =
    (0 until minOf(old.size, desired.size)).firstOrNull { old[it] != desired[it] } ?: minOf(old.size, desired.size)

internal inline fun paginate(size: Int, read: (Int, Int) -> Int) {
    var from = 0
    while (true) {
        val count = read(from, size)
        if (count < size) return
        from += count
    }
}

internal fun subToken(password: String, salt: String) = MessageDigest.getInstance("MD5")
    .digest((password + salt).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

internal data class SubAuth(val username: String, val password: String?, val key: String? = null) {
    fun parameters(salt: String) = if (key != null) listOf("apiKey" to key) else
        listOf("u" to username, "t" to subToken(password.orEmpty(), salt), "s" to salt)
    override fun toString() = "SubAuth(redacted)"
}
internal data class SubRequest(val path: String, val form: String?) {
    override fun toString() = "SubRequest(redacted)"
}

internal fun subRequest(action: String, args: List<Pair<String, String>>, auth: SubAuth?, salt: String, post: Boolean): SubRequest {
    require(action.matches(Regex("[A-Za-z][A-Za-z0-9]*")))
    val parameters = query(listOf("v" to "1.16.1", "c" to "PlaitListen", "f" to "json") + auth?.parameters(salt).orEmpty() + args)
    val endpoint = "/rest/$action.view"
    return if (post) SubRequest(endpoint, parameters) else SubRequest("$endpoint?$parameters", null)
}

internal fun subStreamParams(id: String, quality: StreamQuality) = listOf("id" to id, "maxBitRate" to quality.kbps.toString(),
    "format" to when { quality == StreamQuality.Original -> "raw"; quality.opus -> "opus"; else -> "mp3" })

internal fun subTrack(row: JSONObject, library: String) = MusicRow(row.getString("id"), library, row.optString("title", "Untitled track"),
    row.absText("artist"), row.absText("album"), row.absText("albumArtist") ?: row.absText("artist"),
    row.absText("albumId"), row.absText("artistId"), row.absText("genre"), absMillis(row.optDouble("duration")),
    row.positive("track"), row.positive("discNumber"), row.positive("year"), row.absText("coverArt"),
    row.absText("suffix"), row.optLong("size").takeIf { it > 0 }, musicDate(row, "created"),
    row.positive("userRating")?.coerceIn(1, 5), row.absText("starred") != null, row.optLong("playCount"))

internal class SubsonicProtocol(private val http: AbsHttp, private val auth: () -> SubAuth?,
    initialExtensions: Set<String> = emptySet(), private val rejected: () -> Unit = {}) : MusicProtocol {
    var extensions: Set<String> = initialExtensions
        private set
    private val random = SecureRandom()
    @Volatile private var signedOut = false
    private fun salt() = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    private fun unpack(response: AbsResponse): JSONObject {
        val data = response.json().getJSONObject("subsonic-response")
        if (data.optString("status") != "ok") {
            val code = data.optJSONObject("error")?.optInt("code") ?: 0
            if (code in 40..44) {
                rejected()
                throw AbsHttpError(401)
            }
            if (code == 70) throw AbsHttpError(404)
            if (code in setOf(10, 20, 30)) throw AbsHttpError(400)
            throw IOException("Subsonic returned error $code.")
        }
        return data
    }
    fun discoverExtensions(): Set<String> {
        val request = subRequest("getOpenSubsonicExtensions", emptyList(), null, "", false)
        extensions = try {
            http.request("GET", request.path).json().getJSONObject("subsonic-response")
                .optJSONArray("openSubsonicExtensions")?.objects().orEmpty().mapTo(hashSetOf()) { it.getString("name") }
        } catch (e: AbsHttpError) {
            if (e.status !in setOf(400, 401, 404)) throw e
            emptySet()
        }
        return extensions
    }
    fun probe(): Boolean {
        val request = subRequest("ping", emptyList(), null, "", false)
        return try { http.request("GET", request.path).json().has("subsonic-response") }
        catch (e: AbsHttpError) { if (e.status != 401) throw e; false }
    }
    fun login(): MusicLogin {
        discoverExtensions()
        val key = auth()?.key
        if (key != null && "apiKeyAuthentication" !in extensions) throw IOException("This server does not advertise API keys.")
        val ping = call("ping")
        val username = if (key == null) auth()?.username.orEmpty()
            else call("tokenInfo").optJSONObject("tokenInfo")?.optString("username").orEmpty()
        return MusicLogin(username, username, null, ping.optString("serverVersion", ping.optString("version")),
            ping.optString("type", http.base.host), libraries(), extensions)
    }
    fun call(action: String, vararg args: Pair<String, String>): JSONObject = call(action, args.toList())
    private fun call(action: String, args: List<Pair<String, String>>): JSONObject = unpack(callResponse(action, args))

    private fun callResponse(action: String, args: List<Pair<String, String>>): AbsResponse {
        val credential = requireSubsonicAuth(auth, signedOut, rejected)
        val request = subRequest(action, args, credential, salt(), "formPost" in extensions)
        return try {
            http.request(if (request.form == null) "GET" else "POST", request.path, form = request.form)
        } catch (e: AbsHttpError) {
            if (e.status == 401) rejected()
            throw e
        } catch (e: AbsTlsFailure) {
            throw e
        } catch (_: java.net.SocketException) {
            throw IOException("Couldn’t connect to the Subsonic server.")
        }
    }

    override fun libraries() = call("getMusicFolders").optJSONObject("musicFolders")?.optJSONArray("musicFolder")
        ?.objects().orEmpty().map { AbsLibrary(it.optString("id"), it.getString("name"), false) }.filter { it.id.isNotEmpty() }

    override fun index(library: String, since: String?, page: (List<MusicRow>) -> Unit): String? {
        val status = try { callResponse("getScanStatus", emptyList()) } catch (_: IOException) { null }
        val scan = status?.let { response ->
            try { unpack(response).optJSONObject("scanStatus")?.optString("lastScan")?.takeIf(String::isNotBlank) }
            catch (e: AbsHttpError) { if (e.status == 401) throw e else null }
            catch (_: IOException) { null }
        }
        val marker = scan ?: status?.let(::serverIndexTime)?.toEpochMilli()?.toString()
        if (since == scan && scan != null) return since
        if (scan == null && since != null) {
            val indexes = call("getIndexes", "musicFolderId" to library, "ifModifiedSince" to since)
            if (!indexes.has("indexes")) return since
        }
        val artists = try {
            val indexes = call("getArtists", "musicFolderId" to library).optJSONObject("artists")
            indexes?.optJSONArray("index")?.objects().orEmpty().flatMap { it.optJSONArray("artist")?.objects().orEmpty() }
                .associate { normalizeSearch(it.optString("name")) to it.optString("id") }
        } catch (_: IOException) { emptyMap() }
        paginate(100) { from, count ->
            val albums = call("getAlbumList2", "type" to "alphabeticalByName", "size" to "$count",
                "offset" to "$from", "musicFolderId" to library)
                .optJSONObject("albumList2")?.optJSONArray("album")?.objects().orEmpty()
            for (album in albums) {
                val songs = call("getAlbum", "id" to album.getString("id")).getJSONObject("album").optJSONArray("song")?.objects().orEmpty()
                page(songs.map { song ->
                    val row = subTrack(song, library)
                    if (row.artistId != null) row else row.copy(artistId = artists[normalizeSearch(row.artist.orEmpty())])
                })
            }
            albums.size
        }
        return marker
    }

    override fun search(text: String, library: String): List<MusicRow> =
        call("search3", "query" to text, "musicFolderId" to library, "songCount" to "50", "albumCount" to "0", "artistCount" to "0")
            .optJSONObject("searchResult3")?.optJSONArray("song")?.objects().orEmpty().map { subTrack(it, library) }

    private fun streamLike(action: String, args: List<Pair<String, String>>, range: String?): HttpURLConnection {
        val request = subRequest(action, args, requireSubsonicAuth(auth, signedOut, rejected), salt(), false)
        return try { musicMediaConnection(http, http.url(request.path), null, range, redirects = false) }
        catch (e: AbsHttpError) { if (e.status == 401) rejected(); throw e }
        catch (_: IOException) { throw IOException("Couldn’t open the Subsonic media stream.") }
    }
    override fun stream(id: String, quality: StreamQuality, range: String?) =
        streamLike("stream", subStreamParams(id, quality), range)
    override fun cover(id: String): ByteArray {
        val connection = streamLike("getCoverArt", listOf("id" to id, "size" to "600"), null)
        return try { connection.inputStream.use { it.readPodcastBytes(2 * 1024 * 1024) } } finally { connection.disconnect() }
    }
    override fun lyrics(row: MusicRow): String? {
        if ("songLyrics" in extensions) try {
            val lyrics = call("getLyricsBySongId", "id" to row.id).optJSONObject("lyricsList")?.optJSONArray("structuredLyrics")
                ?.optJSONObject(0)?.optJSONArray("line")?.objects().orEmpty().mapNotNull { it.absText("value") }
            if (lyrics.isNotEmpty()) return lyrics.joinToString("\n")
        } catch (e: AbsHttpError) { if (e.status != 404) throw e }
        return call("getLyrics", "artist" to row.artist.orEmpty(), "title" to row.title).optJSONObject("lyrics")?.absText("value")
    }
    override fun favourite(id: String, enabled: Boolean) { call(if (enabled) "star" else "unstar", "id" to id) }
    override fun rating(id: String, stars: Int) { call("setRating", "id" to id, "rating" to stars.coerceIn(0, 5).toString()) }
    override fun report(event: MusicReport) {
        if (event.action == PlayReport.Start || event.action == PlayReport.Played)
            call("scrobble", "id" to event.id, "time" to event.at.toString(), "submission" to (event.action == PlayReport.Played).toString())
    }
    override fun playlists() = call("getPlaylists").optJSONObject("playlists")?.optJSONArray("playlist")
        ?.objects().orEmpty().map { playlist(it.getString("id")) }
    override fun playlist(id: String): MusicPlaylist {
        val data = call("getPlaylist", "id" to id).getJSONObject("playlist")
        return MusicPlaylist(id, data.getString("name"), data.optJSONArray("entry")?.objects().orEmpty().map { it.getString("id") })
    }
    override fun createPlaylist(name: String, ids: List<String>): String {
        val result = call("createPlaylist", listOf("name" to name) + ids.map { "songId" to it })
        return result.optJSONObject("playlist")?.getString("id") ?: call("getPlaylists").getJSONObject("playlists")
            .getJSONArray("playlist").objects().last { it.optString("name") == name }.getString("id")
    }
    override fun replacePlaylist(id: String, old: List<String>, desired: List<String>) {
        if (playlist(id).songs != old) throw IOException("The playlist changed on the server.")
        val prefix = commonPlaylistPrefix(old, desired)
        call("updatePlaylist", listOf("playlistId" to id) + (prefix until old.size).map { "songIndexToRemove" to "$it" } +
            desired.drop(prefix).map { "songIdToAdd" to it })
    }
    override fun renamePlaylist(id: String, name: String) { call("updatePlaylist", "playlistId" to id, "name" to name) }
    override fun deletePlaylist(id: String) { call("deletePlaylist", "id" to id) }
    override fun radio(id: String, seed: RadioSeed): List<MusicRow> {
        val action = subRadioAction(seed)
        return call(action, "id" to id, "count" to "50")
            .optJSONObject(action.removePrefix("get").replaceFirstChar(Char::lowercaseChar))
            ?.optJSONArray("song")?.objects().orEmpty().map { subTrack(it, "") }
    }
    override fun logout() { signedOut = true }
}
