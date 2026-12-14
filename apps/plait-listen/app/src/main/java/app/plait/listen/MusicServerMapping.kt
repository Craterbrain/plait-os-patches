package app.plait.listen

import android.net.Uri
import kotlin.math.abs

internal data class MusicSource(val key: MusicKey, val serverName: String, val row: MusicRow, val downloaded: Boolean, val type: ServerType)
internal data class TrackIdentity(val title: String, val artist: String?, val duration: Long) {
    val name = normalizeSearch(title) to normalizeSearch(artist.orEmpty())
}

internal fun <L, R> linkMusicDuplicates(local: List<L>, remote: List<R>, localKey: (L) -> TrackIdentity,
    remoteKey: (R) -> TrackIdentity): Map<R, L> {
    val byName = local.map { it to localKey(it) }.filter { it.second.duration > 0 }.groupBy { it.second.name }
    return buildMap {
        for (item in remote) {
            val identity = remoteKey(item)
            if (identity.duration <= 0) continue
            val match = byName[identity.name]?.asSequence()
                ?.map { (track, key) -> track to abs(identity.duration - key.duration) }
                ?.filter { it.second <= 2_000 }?.minByOrNull { it.second }?.first ?: continue
            put(item, match)
        }
    }
}

internal fun MusicRow.toTrack(server: ListenServer, downloaded: Boolean): Track {
    val key = MusicKey(server.id, id)
    return Track(Uri.parse(key.uri), TrackMetadata(title = title, artist = artist, album = album, albumArtist = albumArtist,
        genre = genre, year = year, track = track, disc = disc), duration, size = size, displayTitle = title,
        albumKey = albumId?.let { "server-album:${server.id}:$it" }, dateAdded = date, format = format,
        remoteMusic = MusicSource(key, server.name, this, downloaded, server.type))
}

internal fun serverTracks(view: AbsView): List<Track> = view.servers.flatMap { server ->
    view.music[server.id].orEmpty().filter { it.library in server.visible }
        .map { it.toTrack(server, MusicKey(server.id, it.id).storage in view.downloaded) }
}

internal fun combineMusic(local: Library?, remote: List<Track>): Library {
    val files = local?.tracks.orEmpty()
    if (remote.isEmpty()) return local ?: Library(emptyList())
    val key: (Track) -> TrackIdentity = { TrackIdentity(it.title, it.artist, it.duration) }
    val aliases = linkMusicDuplicates(files, remote, key, key)
    val sources = aliases.entries.groupBy({ it.value.id }, { requireNotNull(it.key.remoteMusic) })
    val visible = files.map { file -> sources[file.id]?.let { file.copy(alsoOn = it) } ?: file } + remote.filterNot(aliases::containsKey)
    return Library(visible.sortedBy { normalizeSearch(it.title) }, aliases.keys.toList())
}

internal fun serverPlaylists(view: AbsView): List<Playlist> = view.servers.flatMap { server ->
    view.musicPlaylists[server.id].orEmpty().map { playlist ->
        val key = MusicKey(server.id, playlist.id)
        Playlist(podcastId("music-playlist", "${server.id}:${playlist.id}"), playlist.name,
            playlist.songs.map { MusicKey(server.id, it).uri }, remote = key, sourceName = server.name)
    }
}

internal fun trackFilterStats(track: Track?, stored: FilterStats): FilterStats {
    val source = track?.remoteMusic
    if (source != null) return mergeServerMusicStats(source.row, source.type, stored)
    val matches = track?.alsoOn.orEmpty()
    val seed = matches.maxOfOrNull { it.row.rating ?: if (it.row.favourite) 5 else 0 } ?: 0
    return stored.copy(plays = maxOf(stored.plays, matches.maxOfOrNull { it.row.plays } ?: 0),
        rating = if (stored.rated) stored.rating else seed.toLong(), rated = stored.rated || seed > 0)
}

internal fun mergeServerMusicStats(seed: MusicRow, type: ServerType, stored: FilterStats): FilterStats {
    val serverRating = seed.rating ?: if (seed.favourite) 5 else 0
    val localRating = stored.rated && type != ServerType.Subsonic
    return stored.copy(plays = maxOf(stored.plays, seed.plays),
        rating = if (localRating) stored.rating else serverRating.toLong(),
        rated = if (localRating) true else serverRating > 0)
}

internal fun localMusicReady(granted: Boolean, scanComplete: Boolean, scanFailed: Boolean): Boolean =
    !granted || scanComplete || scanFailed
