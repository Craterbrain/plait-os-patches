package app.plait.listen

import kotlin.math.abs

/** Null means a field is absent. The same shape represents file tags and sparse overrides. */
internal data class TrackMetadata(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    val genre: String? = null,
    val year: Int? = null,
    val author: String? = null,
    val explicit: Boolean? = null,
    val track: Int? = null,
    val tracks: Int? = null,
    val disc: Int? = null,
    val discs: Int? = null,
    val art: String? = null,
    val releaseDate: String? = null,
    val advisory: Int? = null,
) {
    fun value(field: DetailField): Any? = when (field) {
        DetailField.Title -> title
        DetailField.Artist -> artist
        DetailField.Album -> album
        DetailField.AlbumArtist -> albumArtist
        DetailField.Genre -> genre
        DetailField.Year -> year
        DetailField.Track -> track
        DetailField.Tracks -> tracks
        DetailField.Disc -> disc
        DetailField.Discs -> discs
        DetailField.Explicit -> explicit
        DetailField.Artwork -> art
    }

    // Keep the file's three advisory values while preserving the existing Boolean explicit filter.
    val itunesAdvisory get() = advisory ?: explicit?.let { if (it) 1 else 0 }

    fun sameDetail(other: TrackMetadata, field: DetailField): Boolean =
        if (field == DetailField.Explicit) itunesAdvisory == other.itunesAdvisory else value(field) == other.value(field)

    fun selected(fields: Set<DetailField>) = TrackMetadata(
        title = title.takeIf { DetailField.Title in fields },
        artist = artist.takeIf { DetailField.Artist in fields },
        album = album.takeIf { DetailField.Album in fields },
        albumArtist = albumArtist.takeIf { DetailField.AlbumArtist in fields },
        genre = genre.takeIf { DetailField.Genre in fields },
        year = year.takeIf { DetailField.Year in fields },
        releaseDate = releaseDate.takeIf { DetailField.Year in fields },
        track = track.takeIf { DetailField.Track in fields },
        tracks = tracks.takeIf { DetailField.Tracks in fields },
        disc = disc.takeIf { DetailField.Disc in fields },
        discs = discs.takeIf { DetailField.Discs in fields },
        explicit = explicit.takeIf { DetailField.Explicit in fields },
        advisory = advisory.takeIf { DetailField.Explicit in fields },
        art = art.takeIf { DetailField.Artwork in fields },
    )

    fun merged(patch: TrackMetadata?): TrackMetadata {
        if (patch == null) return this
        return TrackMetadata(
            title = patch.title ?: title,
            artist = patch.artist ?: artist,
            album = patch.album ?: album,
            albumArtist = patch.albumArtist ?: albumArtist,
            genre = patch.genre ?: genre,
            year = patch.year ?: year,
            releaseDate = patch.releaseDate ?: releaseDate.takeIf { patch.year == null || patch.year == year },
            author = patch.author ?: author,
            explicit = patch.explicit ?: explicit,
            advisory = if (patch.explicit != null) patch.advisory else advisory,
            track = patch.track ?: track,
            tracks = patch.tracks ?: tracks,
            disc = patch.disc ?: disc,
            discs = patch.discs ?: discs,
            art = patch.art ?: art,
        )
    }

    fun missingFrom(candidate: TrackMetadata) = candidate.selected(
        DetailField.entries.filterTo(mutableSetOf()) { value(it) == null || value(it) == "" },
    )

    val isEmpty get() = DetailField.entries.all { value(it) == null }
}

internal enum class DetailField(val label: String) {
    Title("Title"), Artist("Artist"), Album("Album"), AlbumArtist("Album artist"), Genre("Genre"),
    Year("Year"), Track("Track number"), Tracks("Track count"), Disc("Disc number"), Discs("Disc count"),
    Explicit("Explicit"), Artwork("Artwork"),
}

internal enum class AppleEntity(val key: String) {
    Song("song"), Album("album"), Book("audiobook"), Ebook("ebook"), Podcast("podcast"),
}

internal data class AppleCandidate(
    val id: Long?,
    val metadata: TrackMetadata,
    val duration: Long?,
    val image: String?,
    val feed: String? = null,
    val collectionId: Long? = null,
)

internal fun automaticMatch(
    original: TrackMetadata,
    duration: Long,
    candidates: List<AppleCandidate>,
): AppleCandidate? {
    val title = original.title?.let(::normalizeSearch)?.takeIf(String::isNotEmpty) ?: return null
    val artist = original.artist?.let(::normalizeSearch)?.takeIf(String::isNotEmpty) ?: return null
    if (duration <= 0) return null
    return candidates.filter {
        val length = it.duration
        length != null && length > 0 && abs(length - duration) <= 3_000 &&
            it.metadata.title?.let(::normalizeSearch) == title &&
            it.metadata.artist?.let(::normalizeSearch) == artist
    }.distinct().singleOrNull()
}

internal data class MediaFingerprint(val id: String, val path: String?, val size: Long?, val duration: Long)
internal data class StoredDetails(val source: MediaFingerprint, val values: TrackMetadata)

private data class FileSignature(val size: Long, val duration: Long)
private val MediaFingerprint.signature get() =
    size?.takeIf { it > 0 && duration > 0 }?.let { FileSignature(it, duration) }

/** Prefer identity and then path. A moved, re-indexed file needs a unique size/duration match on both sides. */
internal class FingerprintMatches(rows: List<StoredDetails>, current: List<MediaFingerprint>) {
    private val byId = rows.associateBy { it.source.id }
    private val byPath = rows.filter { it.source.path != null }.groupBy { it.source.path }
    private val bySignature = rows.filter { it.source.signature != null }.groupBy { it.source.signature }
    private val signatureCount = current.distinctBy { it.id }.groupingBy { it.signature }.eachCount()
    private val liveIds = current.associateBy { it.id }

    fun find(file: MediaFingerprint): StoredDetails? {
        byId[file.id]?.takeIf { compatible(it.source, file) }?.let { return it }
        if (file.path != null) {
            byPath[file.path]?.filter { compatible(it.source, file) && free(it) }?.singleOrNull()?.let { return it }
        }
        val signature = file.signature ?: return null
        if (signatureCount[signature] != 1) return null
        return bySignature[signature]?.singleOrNull()?.takeIf(::free)
    }

    private fun compatible(old: MediaFingerprint, file: MediaFingerprint): Boolean {
        if (old.size != null && file.size != null && old.size != file.size) return false
        if (old.duration > 0 && file.duration > 0 && old.duration != file.duration) return false
        return old.signature != null && old.signature == file.signature ||
            old.path != null && old.path == file.path ||
            old.id == file.id && old.path == null && file.path == null
    }

    private fun free(row: StoredDetails) = liveIds[row.source.id]?.let { !compatible(row.source, it) } ?: true
}

internal fun appleAdvisory(value: String?): Int? = when (value?.lowercase(java.util.Locale.ROOT)) {
    "explicit" -> 1
    "cleaned", "clean" -> 2
    "notexplicit" -> 0
    else -> null
}

internal fun yearForFile(year: Int, existing: String?): String {
    require(year in 1..9999)
    val digits = year.toString().padStart(4, '0')
    return existing?.takeIf { it.startsWith(digits) && it.getOrNull(4) in listOf('-', 'T', '/') } ?: digits
}
