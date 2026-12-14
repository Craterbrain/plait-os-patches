package app.plait.listen

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.Locale

internal const val MAX_COMMENT_PACKET = 16 * 1024 * 1024

/** Raw vendor, entries and codec-specific suffix preserve spelling, binary extensions and unknown keys. */
internal class VorbisComments(
    val vendor: ByteArray,
    val entries: List<ByteArray>,
    val suffix: ByteArray = byteArrayOf(),
) {
    fun encode(): ByteArray {
        val size = 8L + vendor.size + suffix.size + entries.sumOf { 4L + it.size }
        requireTag(size < MAX_COMMENT_PACKET, "The comment header is too large.")
        return ByteBuffer.allocate(size.toInt()).order(ByteOrder.LITTLE_ENDIAN).apply {
            putInt(vendor.size).put(vendor).putInt(entries.size)
            entries.forEach { putInt(it.size).put(it) }
            put(suffix)
        }.array()
    }

    private fun get(key: String) = entries.firstOrNull { commentKey(it) == key }
        ?.let { String(it, key.length + 1, it.size - key.length - 1, Charsets.UTF_8) }

    fun tags(): TrackMetadata {
        fun number(key: String) = get(key)?.substringBefore('/')?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        fun total(key: String, count: String, alternate: String) =
            if (number(key) == null) null else number(count) ?: number(alternate)
                ?: get(key)?.substringAfter('/', "")?.trim()?.toIntOrNull()?.takeIf { it > 0 }
        val date = get("DATE")
        return TrackMetadata(
            title = get("TITLE"), artist = get("ARTIST"), album = get("ALBUM"), albumArtist = get("ALBUMARTIST"),
            genre = get("GENRE"), year = date?.take(4)?.toIntOrNull()?.takeIf { it in 1..9999 },
            releaseDate = date, track = number("TRACKNUMBER"), tracks = total("TRACKNUMBER", "TRACKTOTAL", "TOTALTRACKS"),
            disc = number("DISCNUMBER"), discs = total("DISCNUMBER", "DISCTOTAL", "TOTALDISCS"),
        )
    }

    fun edited(tags: TrackMetadata, picture: ByteArray? = null): VorbisComments {
        val changed = linkedMapOf<String, String>()
        fun put(key: String, value: String?) { if (value != null) changed[key] = value }
        put("TITLE", tags.title)
        put("ARTIST", tags.artist)
        put("ALBUM", tags.album)
        put("ALBUMARTIST", tags.albumArtist)
        put("GENRE", tags.genre)
        tags.year?.let { put("DATE", yearForFile(it, get("DATE"))) }
        val prior = tags()
        fun pair(key: String, countKey: String, number: Int?, total: Int?, oldNumber: Int?, oldTotal: Int?) {
            if (number == null && total == null) return
            val index = number?.takeIf { it > 0 } ?: oldNumber ?: return
            if (number != null || get(key)?.contains('/') == true) put(key, index.toString())
            val count = total ?: oldTotal
            if (count != null && count > 0) put(countKey, count.toString())
        }
        pair("TRACKNUMBER", "TRACKTOTAL", tags.track, tags.tracks, prior.track, prior.tracks)
        pair("DISCNUMBER", "DISCTOTAL", tags.disc, tags.discs, prior.disc, prior.discs)
        picture?.let { put(PICTURE_KEY, Base64.getEncoder().encodeToString(it)) }

        val written = mutableSetOf<String>()
        val revised = buildList {
            for (entry in entries) {
                val key = when (val original = commentKey(entry)) {
                    "TOTALTRACKS" -> "TRACKTOTAL"
                    "TOTALDISCS" -> "DISCTOTAL"
                    PICTURE_KEY -> if (commentPictureType(entry) == FRONT_COVER) original else null
                    else -> original
                }
                val replacement = changed[key]
                if (replacement == null) add(entry)
                else if (key != null && written.add(key)) add("$key=$replacement".toByteArray(Charsets.UTF_8))
            }
            for ((key, value) in changed) if (key !in written) add("$key=$value".toByteArray(Charsets.UTF_8))
        }
        return VorbisComments(vendor, revised, suffix)
    }

    fun frontPicture(): ByteArray? = entries.firstOrNull {
        commentKey(it) == PICTURE_KEY && commentPictureType(it) == FRONT_COVER
    }?.let(::commentPicture)

    companion object {
        fun empty() = VorbisComments("Plait Listen".toByteArray(), emptyList())

        fun decode(payload: ByteArray): VorbisComments {
            requireTag(payload.size <= MAX_COMMENT_PACKET, "The comment header is too large.")
            val input = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            fun blob(): ByteArray {
                requireTag(input.remaining() >= 4)
                val size = input.int
                requireTag(size in 0..input.remaining())
                return ByteArray(size).also(input::get)
            }
            val vendor = blob()
            requireTag(input.remaining() >= 4)
            val count = input.int
            requireTag(count in 0..minOf(input.remaining() / 4, 200_000))
            val entries = List(count) { blob() }
            return VorbisComments(vendor, entries, ByteArray(input.remaining()).also(input::get))
        }
    }
}

private fun commentKey(bytes: ByteArray): String? {
    val end = bytes.indexOf('='.code.toByte())
    if (end <= 0 || (0 until end).any { (bytes[it].toInt() and 255) !in 0x20..0x7d }) return null
    return String(bytes, 0, end, Charsets.US_ASCII).uppercase(Locale.ROOT)
}

private const val PICTURE_KEY = "METADATA_BLOCK_PICTURE"
internal const val FRONT_COVER = 3

private fun commentPicture(entry: ByteArray): ByteArray? = try {
    Base64.getDecoder().decode(String(entry, PICTURE_KEY.length + 1, entry.size - PICTURE_KEY.length - 1, Charsets.US_ASCII))
} catch (_: IllegalArgumentException) {
    null
}

private fun commentPictureType(entry: ByteArray): Int? = commentPicture(entry)?.let(::flacPictureType)
internal fun flacPictureType(bytes: ByteArray): Int? = if (bytes.size >= 4) ByteBuffer.wrap(bytes).int else null

/** The shared staging flow supplies a 600 × 600 JPEG. */
internal fun flacFrontPicture(jpeg: ByteArray): ByteArray {
    requireTag(jpeg.size in 4..(MAX_COMMENT_PACKET - 42) && jpeg[0] == 0xff.toByte() && jpeg[1] == 0xd8.toByte(),
        "Artwork must be a JPEG.")
    val mime = "image/jpeg".toByteArray()
    return ByteBuffer.allocate(32 + mime.size + jpeg.size)
        .putInt(FRONT_COVER).putInt(mime.size).put(mime).putInt(0)
        .putInt(600).putInt(600).putInt(24).putInt(0).putInt(jpeg.size).put(jpeg).array()
}

internal fun requireTag(condition: Boolean, message: String = "Corrupt or unsupported audio tags.") {
    if (!condition) throw IOException(message)
}

internal fun verifyVorbisFields(expected: TrackMetadata, actual: TrackMetadata) {
    for (field in DetailField.entries) {
        if (field == DetailField.Explicit || field == DetailField.Artwork || expected.value(field) == null) continue
        if (field == DetailField.Tracks && expected.track == null && actual.track == null) continue
        if (field == DetailField.Discs && expected.disc == null && actual.disc == null) continue
        requireTag(expected.sameDetail(actual, field), "${field.label} did not verify.")
    }
}

internal fun vorbisYoutubeTags(entries: List<ByteArray>): List<String> = entries.mapNotNull { bytes ->
    val equal = bytes.indexOf('='.code.toByte())
    if (equal !in 1..7) return@mapNotNull null
    val key = String(bytes, 0, equal, Charsets.US_ASCII)
    if (!key.equals("COMMENT", true) && !key.equals("PURL", true)) return@mapNotNull null
    String(bytes, equal + 1, bytes.size - equal - 1, Charsets.UTF_8)
}
