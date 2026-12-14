package app.plait.listen

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.DataInputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest
import java.util.zip.CRC32

internal data class Mp3Details(val tags: TrackMetadata, val cover: ByteArray? = null)
internal data class Mp3WriteResult(val version: Int, val audioOffset: Long, val audioHash: String)

private const val MAX_TAG = 32 * 1024 * 1024
private const val NEW_PADDING = 2_048
private const val HEADER = 10
private const val UNSYNC = 0x80
private const val EXTENDED = 0x40
private const val FOOTER = 0x10

private data class Id3Frame(val id: String, val flags: Int, val bytes: ByteArray)
private data class Id3Extended(val crc: Boolean, val update: Boolean = false, val restrictions: Int? = null)
private data class Id3Tag(
    val version: Int,
    val flags: Int,
    val extended: Id3Extended?,
    val frames: List<Id3Frame>,
    val padding: Int,
    val end: Long,
)
private data class Mp3Layout(val tag: Id3Tag, val audio: Long, val end: Long, val id3v1: ByteArray?)

internal fun readMp3Details(file: File): Mp3Details =
    RandomAccessFile(file, "r").use { input -> details(parseId3(input)) }

/** Writes a private candidate and verifies it fully. This function only opens the source for reading. */
internal fun prepareMp3Copy(original: File, candidate: File, patch: Mp3Details): Mp3WriteResult {
    require(original.canonicalFile != candidate.canonicalFile)
    checkMp3(patch.cover == null || patch.cover.size in 4..MAX_TAG && patch.cover.u(0) == 255 && patch.cover.u(1) == 216)
    return RandomAccessFile(original, "r").use { source ->
        val old = layout(source)
        val newFrames = updateFrames(old.tag, patch)
        val header = rewriteTag(old.tag, newFrames)
        val priorAudio = shaRange(source, old.audio, old.end)
        candidate.outputStream().use { out ->
            out.write(header)
            source.seek(old.tag.end)
            val buffer = ByteArray(64 * 1024)
            var left = old.end - old.tag.end
            while (left > 0) {
                val count = minOf(left, buffer.size.toLong()).toInt()
                source.readFully(buffer, 0, count)
                out.write(buffer, 0, count)
                left -= count
            }
            old.id3v1?.let { out.write(updateV1(it, patch.tags)) }
            out.fd.sync()
        }
        verifyMp3Copy(original, candidate, patch, priorAudio)
    }
}

internal fun verifyMp3Copy(original: File, candidate: File, patch: Mp3Details): Mp3WriteResult =
    verifyMp3Copy(original, candidate, patch, null)

private fun verifyMp3Copy(original: File, candidate: File, patch: Mp3Details, expectedAudio: String?): Mp3WriteResult =
    RandomAccessFile(original, "r").use { source ->
        RandomAccessFile(candidate, "r").use { staged ->
            val old = layout(source)
            val new = layout(staged)
            checkMp3(old.tag.version == new.tag.version)
            val wanted = updateFrames(old.tag, patch)
            checkMp3(wanted.size == new.tag.frames.size && wanted.zip(new.tag.frames).all { (a, b) ->
                a.id == b.id && a.flags == b.flags && a.bytes.contentEquals(b.bytes)
            }, "Preserved ID3 frames did not verify")
            val readBack = details(new.tag)
            for (field in DetailField.entries) {
                if (field == DetailField.Artwork) continue
                if (patch.tags.value(field) == null) continue
                if (field == DetailField.Tracks && patch.tags.track == null && readBack.tags.track == null) continue
                if (field == DetailField.Discs && patch.tags.disc == null && readBack.tags.disc == null) continue
                checkMp3(readBack.tags.sameDetail(patch.tags, field), "${field.label} did not verify")
            }
            if (patch.cover != null) checkMp3(readBack.cover?.contentEquals(patch.cover) == true, "Artwork did not verify")
            checkMp3(
                old.id3v1?.let { updateV1(it, patch.tags).contentEquals(new.id3v1) } ?: (new.id3v1 == null),
                "ID3v1 did not verify",
            )
            val actualAudio = shaRange(staged, new.audio, new.end)
            checkMp3(actualAudio == (expectedAudio ?: shaRange(source, old.audio, old.end)), "Audio checksum changed")
            Mp3WriteResult(new.tag.version, new.audio, actualAudio)
        }
    }

private fun layout(input: RandomAccessFile): Mp3Layout {
    val tag = parseId3(input)
    var end = input.length()
    val id3v1 = if (end >= 128) input.at(end - 128, 128).takeIf { it.ascii(0, 3) == "TAG" } else null
    if (id3v1 != null) end -= 128
    checkMp3(end - tag.end >= 4, "No MPEG audio found")
    // An appended v2.4 tag would lie in the byte range that this writer guarantees to preserve.
    if (end - tag.end >= HEADER) checkMp3(input.at(end - HEADER, 3).ascii(0, 3) != "3DI", "Appended ID3 tags are unsupported")
    return Mp3Layout(tag, firstAudio(input, tag.end, end), end, id3v1)
}

internal fun readMp3Details(input: InputStream): Mp3Details = details(parseId3Stream(input))

private fun parseId3Stream(input: InputStream): Id3Tag {
    val reader = DataInputStream(input)
    val first = ByteArray(3)
    reader.readFully(first)
    if (first.ascii(0, 3) != "ID3") return emptyTag()
    val header = first + ByteArray(7).also(reader::readFully)
    return parseId3(header) { length, hasFooter ->
        val raw = reader.readMetadataBytes(length)
        if (hasFooter) checkMp3(ByteArray(HEADER).also(reader::readFully).contentEquals(footer(header)))
        raw
    }
}

private fun parseId3(input: RandomAccessFile): Id3Tag {
    if (input.length() < 3 || input.at(0, 3).ascii(0, 3) != "ID3") return emptyTag()
    val header = input.at(0, HEADER)
    return parseId3(header) { length, hasFooter ->
        val end = HEADER.toLong() + length + if (hasFooter) HEADER else 0
        checkMp3(end <= input.length())
        if (hasFooter) checkMp3(input.at(end - HEADER, HEADER).contentEquals(footer(header)), "Invalid ID3 footer")
        input.at(HEADER.toLong(), length)
    }
}

private fun emptyTag() = Id3Tag(3, 0, null, emptyList(), 0, 0)

private fun parseId3(header: ByteArray, read: (Int, Boolean) -> ByteArray): Id3Tag {
    val version = header.u(3)
    val flags = header.u(5)
    checkMp3(version in 3..4 && header.u(4) == 0, "Unsupported ID3 version")
    checkMp3(flags and (if (version == 3) 0x1F else 0x0F) == 0)
    val length = header.syncInt(6, 4)
    checkMp3(length <= MAX_TAG)
    val hasFooter = version == 4 && flags and FOOTER != 0
    val end = HEADER.toLong() + length + if (hasFooter) HEADER else 0
    val raw = read(length, hasFooter)
    val body = if (version == 3 && flags and UNSYNC != 0) raw.unstuff() else raw
    var position = 0
    var expectedPadding: Int? = null
    var crc: Long? = null
    val extended = if (flags and EXTENDED == 0) null else if (version == 3) {
        checkMp3(body.size >= 10)
        val size = body.integer(0)
        val features = (body.u(4) shl 8) or body.u(5)
        checkMp3(size in setOf(6, 10) && 4 + size <= body.size && features in setOf(0, 0x8000))
        checkMp3((size == 10) == (features != 0))
        expectedPadding = body.integer(6)
        checkMp3(expectedPadding >= 0)
        if (size == 10) crc = body.integer(10).toLong() and 0xFFFFFFFFL
        position = 4 + size
        Id3Extended(crc != null)
    } else {
        checkMp3(body.size >= 6)
        val size = body.syncInt(0, 4)
        val features = body.u(5)
        checkMp3(size in 6..body.size && body.u(4) == 1 && features and 0x8F == 0)
        var at = 6
        fun flag(bit: Int, length: Int): Int? {
            if (features and bit == 0) return null
            checkMp3(at + 1 + length <= size && body.u(at) == length)
            return (++at).also { at += length }
        }
        val update = flag(0x40, 0) != null
        crc = flag(0x20, 5)?.let { body.syncLong(it, 5) }
        checkMp3(crc == null || crc <= 0xFFFFFFFFL)
        val restrictions = flag(0x10, 1)?.let(body::u)
        checkMp3(at == size)
        position = size
        Id3Extended(crc != null, update, restrictions)
    }
    val framesStart = position
    val frames = buildList {
        while (position < body.size && body.u(position) != 0) {
            checkMp3(size < 100_000, "Too many ID3 frames")
            val frame = readId3Frame(body, position, version)
            add(frame)
            position += HEADER + frame.bytes.size
        }
    }
    val padding = body.size - position
    for (i in position until body.size) checkMp3(body[i] == 0.toByte())
    checkMp3((expectedPadding == null || expectedPadding == padding) && (!hasFooter || padding == 0))
    if (crc != null) {
        val limit = if (version == 3) position else body.size
        checkMp3(checksum(body, framesStart, limit) == crc, "Invalid ID3 checksum")
    }
    return Id3Tag(version, flags, extended, frames, padding, end)
}

private fun readId3Frame(body: ByteArray, offset: Int, version: Int): Id3Frame {
    checkMp3(body.size - offset >= HEADER)
    val id = body.ascii(offset, 4)
    checkMp3(id.all { it in 'A'..'Z' || it in '0'..'9' })
    val size = if (version == 4) body.syncInt(offset + 4, 4) else body.integer(offset + 4)
    val flags = (body.u(offset + 8) shl 8) or body.u(offset + 9)
    val start = offset + HEADER
    checkMp3(size > 0 && size <= body.size - start)
    return Id3Frame(id, flags, body.copyOfRange(start, start + size))
}

internal fun readId3Chapters(input: InputStream, duration: Long?): List<Chapter> {
    val tag = try { parseId3Stream(input) } catch (_: IOException) { return emptyList() }
    val chapters = linkedMapOf<String, Chapter>()
    data class Contents(val topOrdered: Boolean, val children: List<String>)
    val tables = linkedMapOf<String, Contents>()
    for (frame in tag.frames) {
        if (frame.id != "CHAP" && frame.id != "CTOC") continue
        try {
            val data = tag.payload(frame)
            fun id(offset: Int): Pair<String, Int> {
                var end = offset
                while (end < data.size && data[end] != 0.toByte()) end++
                checkMp3(end > offset && end < data.size)
                return data.ascii(offset, end - offset) to (end + 1)
            }
            val (element, offset) = id(0)
            if (frame.id == "CTOC") {
                checkMp3(data.size - offset >= 2)
                var cursor = offset + 2
                val children = List(data.u(offset + 1)) {
                    val (child, after) = id(cursor)
                    cursor = after
                    child
                }
                tables.putIfAbsent(element, Contents(data.u(offset) and 3 == 3, children))
            } else {
                checkMp3(data.size - offset >= 16)
                val start = data.integer(offset).toLong() and 0xffffffffL
                val end = (data.integer(offset + 4).toLong() and 0xffffffffL).takeUnless { it == 0xffffffffL }
                var title: String? = null
                var cursor = offset + 16
                while (cursor < data.size && data[cursor] != 0.toByte()) {
                    val sub = readId3Frame(data, cursor, tag.version)
                    if (sub.id == "TIT2" && title == null) {
                        // The parent frame's unsynchronisation has already been removed.
                        title = tag.copy(flags = tag.flags and UNSYNC.inv()).text(sub)
                    }
                    cursor += HEADER + sub.bytes.size
                }
                if (start != 0xffffffffL) chapters.putIfAbsent(element, Chapter(0, start, title.orEmpty(), end))
            }
        } catch (_: IOException) {
            // A malformed chapter frame does not invalidate other chapter markers.
        }
    }
    val root = tables.entries.firstOrNull { it.value.topOrdered }
    if (root != null) {
        val visited = mutableSetOf(root.key)
        val pending = ArrayDeque(root.value.children)
        val ordered = buildList {
            while (pending.isNotEmpty()) {
                val child = pending.removeFirst()
                if (!visited.add(child)) continue
                chapters[child]?.let(::add)
                tables[child]?.children?.asReversed()?.forEach(pending::addFirst)
            }
        }
        if (ordered.isNotEmpty()) return normalizeEpisodeChapters(ordered, duration, ordered = true)
    }
    return normalizeEpisodeChapters(chapters.values.toList(), duration)
}

private fun updateFrames(tag: Id3Tag, patch: Mp3Details): List<Id3Frame> {
    val current = details(tag)
    val tags = patch.tags.selected(DetailField.entries.filterTo(mutableSetOf()) { field ->
        !patch.tags.sameDetail(current.tags, field)
    })
    val cover = patch.cover?.takeUnless { it.contentEquals(current.cover) }
    val replacements = linkedMapOf<String, Id3Frame>()
    fun put(id: String, value: String?) {
        if (value != null) replacements[id] = tag.frame(id, encodedText(value, tag.version))
    }
    put("TIT2", tags.title)
    put("TPE1", tags.artist)
    put("TALB", tags.album)
    put("TPE2", tags.albumArtist)
    put("TCON", tags.genre)
    val removedDates = mutableSetOf<String>()
    tags.year?.let {
        checkMp3(it in 1..9999)
        val dateId = if (tag.version == 3) "TYER" else "TDRC"
        val year = yearForFile(it, null)
        put(dateId, year)
        if (tag.version == 3) removedDates.addAll(listOf("TDAT", "TIME"))
        else removedDates.addAll(listOf("TYER", "TDAT", "TIME"))
    }
    fun pair(id: String, number: Int?, total: Int?) {
        if (number == null && total == null) return
        val old = tag.frames.firstOrNull { it.id == id }?.let { tag.text(it) }
        val first = number?.takeIf { it > 0 } ?: old?.beforeNumber() ?: return
        val count = total ?: old?.afterNumber()
        put(id, if (count == null) first.toString() else "$first/$count")
    }
    pair("TRCK", tags.track, tags.tracks)
    pair("TPOS", tags.disc, tags.discs)
    tags.itunesAdvisory?.let { value ->
        replacements["advisory"] = tag.frame("TXXX", byteArrayOf(0) + "ITUNESADVISORY\u0000$value".toByteArray(Charsets.ISO_8859_1))
    }
    if (cover != null) {
        replacements["front"] = tag.frame("APIC", byteArrayOf(0) + "image/jpeg\u0000".toByteArray(Charsets.ISO_8859_1) +
            byteArrayOf(3, 0) + cover)
    }
    val updated = mutableSetOf<String>()
    return buildList {
        for (frame in tag.frames) {
            if (frame.id in removedDates) continue
            val key = when {
                frame.id == "TXXX" && "advisory" in replacements &&
                    readable { tag.userText(frame) }?.first.equals("ITUNESADVISORY", ignoreCase = true) -> "advisory"
                frame.id == "APIC" && "front" in replacements && readable { tag.picture(frame) }?.first == 3 -> "front"
                else -> frame.id
            }
            val replacement = replacements[key]
            if (replacement == null) add(frame) else {
                tag.payload(frame) // Refuse to replace encrypted or compressed fields we cannot inspect.
                if (updated.add(key)) add(replacement)
            }
        }
        replacements.forEach { (key, frame) -> if (key !in updated) add(frame) }
    }
}

private fun Id3Tag.frame(id: String, bytes: ByteArray): Id3Frame =
    if (version == 4 && flags and UNSYNC != 0) Id3Frame(id, 0x02, bytes.stuff()) else Id3Frame(id, 0, bytes)

private fun Id3Tag.payload(frame: Id3Frame): ByteArray {
    val flags = frame.flags and 0xFF
    checkMp3(if (version == 3) flags and 0xC0 == 0 else flags and 0x0C == 0, "Selected frame is encrypted or compressed")
    val body = if (version == 4 && (this.flags and UNSYNC != 0 || flags and 0x02 != 0)) frame.bytes.unstuff() else frame.bytes
    val prefix = if (version == 3) {
        if (flags and 0x20 != 0) 1 else 0
    } else {
        (if (flags and 0x40 != 0) 1 else 0) + (if (flags and 0x01 != 0) 4 else 0)
    }
    checkMp3(prefix < body.size)
    return if (prefix == 0) body else body.copyOfRange(prefix, body.size)
}

private fun Id3Tag.text(frame: Id3Frame): String {
    val body = payload(frame)
    return decodedText(body, 1, body.size, body.u(0)).trimEnd('\u0000')
}

private fun Id3Tag.userText(frame: Id3Frame): Pair<String, String>? {
    val body = payload(frame)
    val encoding = body.u(0)
    val end = stringEnd(body, 1, encoding)
    val description = decodedText(body, 1, end, encoding)
    val from = end + terminator(encoding)
    if (from > body.size) return null
    // UTF-16 descriptions and values may share the first string's byte order.
    val value = decodedText(body, from, body.size, encoding, body.copyOfRange(1, minOf(end, 3))).trimEnd('\u0000')
    return description to value
}

private fun Id3Tag.picture(frame: Id3Frame): Pair<Int, ByteArray>? {
    val body = payload(frame)
    val encoding = body.u(0)
    val mimeEnd = stringEnd(body, 1, 0)
    if (mimeEnd + 2 > body.size) return null
    val type = body.u(mimeEnd + 1)
    val descriptionEnd = stringEnd(body, mimeEnd + 2, encoding)
    val start = descriptionEnd + terminator(encoding)
    if (start > body.size) return null
    return type to body.copyOfRange(start, body.size)
}

private fun details(tag: Id3Tag): Mp3Details {
    fun text(id: String) = tag.frames.firstOrNull { it.id == id }?.let { readable { tag.text(it) } }
    val track = text("TRCK")
    val disc = text("TPOS")
    val advisory = tag.frames.asSequence().filter { it.id == "TXXX" }
        .mapNotNull { readable { tag.userText(it) } }
        .firstOrNull { it.first.equals("ITUNESADVISORY", true) }?.second?.toIntOrNull()?.takeIf { it in 0..2 }
    val picture = tag.frames.asSequence().filter { it.id == "APIC" }
        .mapNotNull { readable { tag.picture(it) } }.firstOrNull { it.first == 3 }?.second
    val date = text(if (tag.version == 3) "TYER" else "TDRC") ?: text("TYER")
    val year = date?.take(4)?.toIntOrNull()?.takeIf { it > 0 }
    val dayMonth = if (tag.version == 3) text("TDAT")?.takeIf { it.length == 4 && it.all(Char::isDigit) } else null
    val releaseDate = when {
        year == null -> null
        dayMonth != null -> "${yearForFile(year, null)}-${dayMonth.takeLast(2)}-${dayMonth.take(2)}"
        (date?.length ?: 0) > 4 -> date
        else -> null
    }
    return Mp3Details(TrackMetadata(
        title = text("TIT2"), artist = text("TPE1"), album = text("TALB"), albumArtist = text("TPE2"),
        genre = text("TCON"), year = year, releaseDate = releaseDate,
        track = track?.beforeNumber(), tracks = track?.takeIf { it.beforeNumber() != null }?.afterNumber(),
        disc = disc?.beforeNumber(), discs = disc?.takeIf { it.beforeNumber() != null }?.afterNumber(),
        explicit = advisory?.let { it == 1 }, advisory = advisory?.takeIf { it == 2 },
    ), picture)
}

private inline fun <T> readable(block: () -> T): T? = try { block() } catch (_: IOException) { null }

private fun rewriteTag(tag: Id3Tag, frames: List<Id3Frame>): ByteArray {
    val output = ByteArrayOutputStream()
    for (frame in frames) {
        output.write(frame.id.toByteArray(Charsets.ISO_8859_1))
        output.write(if (tag.version == 4) syncBytes(frame.bytes.size.toLong(), 4) else intBytes(frame.bytes.size))
        output.write(frame.flags ushr 8)
        output.write(frame.flags and 255)
        output.write(frame.bytes)
        checkMp3(output.size() < MAX_TAG, "ID3 tag is too large")
    }
    val frameBytes = output.toByteArray()
    fun body(padding: Int): ByteArray {
        checkMp3(padding >= 0 && frameBytes.size + padding <= MAX_TAG)
        val frameAndPadding = frameBytes + ByteArray(padding)
        val ext = tag.extended?.let { x ->
            if (tag.version == 3) intBytes(if (x.crc) 10 else 6) +
                byteArrayOf(if (x.crc) 0x80.toByte() else 0, 0) + intBytes(padding) +
                if (x.crc) intBytes(checksum(frameBytes, 0, frameBytes.size).toInt()) else ByteArray(0)
            else {
                // Omitting optional restrictions avoids claiming old size/encoding guarantees after adding artwork.
                val data = (if (x.update) byteArrayOf(0) else ByteArray(0)) +
                    (if (x.crc) byteArrayOf(5) + syncBytes(checksum(frameAndPadding, 0, frameAndPadding.size), 5)
                    else ByteArray(0))
                syncBytes((6 + data.size).toLong(), 4) +
                    byteArrayOf(1, ((if (x.update) 0x40 else 0) or (if (x.crc) 0x20 else 0)).toByte()) + data
            }
        }.orEmptyBytes()
        val raw = ext + frameAndPadding
        return if (tag.version == 3 && tag.flags and UNSYNC != 0) raw.stuff() else raw
    }
    fun assemble(data: ByteArray, flags: Int): ByteArray {
        checkMp3(data.size <= MAX_TAG)
        val header = "ID3".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(tag.version.toByte(), 0, flags.toByte()) +
            syncBytes(data.size.toLong(), 4)
        return header + data + if (flags and FOOTER != 0) footer(header) else ByteArray(0)
    }
    val minimal = body(0)
    val flags = tag.flags and FOOTER.inv()
    if (tag.flags and FOOTER != 0 && tag.end == HEADER * 2L + minimal.size) return assemble(minimal, tag.flags)
    val capacity = (tag.end - HEADER).toInt()
    if (capacity >= minimal.size) {
        var padding = capacity - minimal.size
        // Under v2.3 unsynchronisation, the extended header's padding count can change its encoded length.
        repeat(12) {
            if (padding >= 0 && frameBytes.size + padding <= MAX_TAG) {
                val data = body(padding)
                if (data.size == capacity) return assemble(data, flags)
                padding += capacity - data.size
            }
        }
    }
    return assemble(body(NEW_PADDING), flags)
}

private fun encodedText(value: String, version: Int): ByteArray {
    checkMp3('\u0000' !in value, "Text contains a tag separator")
    return if (version == 3) byteArrayOf(1) + value.toByteArray(Charsets.UTF_16)
    else byteArrayOf(3) + value.toByteArray(Charsets.UTF_8)
}

private fun decodedText(bytes: ByteArray, start: Int, end: Int, encoding: Int, inherited: ByteArray = ByteArray(0)): String {
    val charset = when (encoding) {
        0 -> Charsets.ISO_8859_1
        1 -> if (end - start >= 2 && bytes.u(start) !in setOf(254, 255) && inherited.size == 2 &&
            inherited.u(0) == 255 && inherited.u(1) == 254) Charsets.UTF_16LE else Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> throw IOException("Unsupported ID3 text encoding")
    }
    return decodeStrict(bytes, start, end, charset)
}

private fun decodeStrict(bytes: ByteArray, start: Int, end: Int, charset: Charset): String =
    charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(bytes, start, end - start)).toString()

private fun stringEnd(bytes: ByteArray, start: Int, encoding: Int): Int {
    val width = terminator(encoding)
    var cursor = start
    while (cursor <= bytes.size - width) {
        if (bytes[cursor] == 0.toByte() && (width == 1 || bytes[cursor + 1] == 0.toByte())) return cursor
        cursor += width
    }
    return bytes.size
}

private fun terminator(encoding: Int) = if (encoding == 1 || encoding == 2) 2 else 1
private fun String.beforeNumber() = substringBefore('/').trim().toIntOrNull()?.takeIf { it > 0 }
private fun String.afterNumber() = substringAfter('/', "").trim().toIntOrNull()?.takeIf { it > 0 }

private fun updateV1(original: ByteArray, tags: TrackMetadata): ByteArray = original.copyOf().apply {
    fun put(offset: Int, length: Int, value: String?) {
        if (value == null) return
        fill(0, offset, offset + length)
        val bytes = value.toByteArray(Charsets.ISO_8859_1)
        bytes.copyInto(this, offset, 0, minOf(length, bytes.size))
    }
    put(3, 30, tags.title)
    put(33, 30, tags.artist)
    put(63, 30, tags.album)
    put(93, 4, tags.year?.toString()?.padStart(4, '0'))
    if (u(125) == 0) tags.track?.takeIf { it in 1..255 }?.let { this[126] = it.toByte() }
    tags.genre?.let { value ->
        val genre = v1Genres.indexOfFirst { it.equals(value.trim(), ignoreCase = true) }
        if (genre >= 0) this[127] = genre.toByte()
    }
}

private val v1Genres = ("Blues|Classic Rock|Country|Dance|Disco|Funk|Grunge|Hip-Hop|Jazz|Metal|New Age|Oldies|Other|" +
    "Pop|R&B|Rap|Reggae|Rock|Techno|Industrial|Alternative|Ska|Death Metal|Pranks|Soundtrack|Euro-Techno|Ambient|" +
    "Trip-Hop|Vocal|Jazz+Funk|Fusion|Trance|Classical|Instrumental|Acid|House|Game|Sound Clip|Gospel|Noise|" +
    "AlternRock|Bass|Soul|Punk|Space|Meditative|Instrumental Pop|Instrumental Rock|Ethnic|Gothic|Darkwave|" +
    "Techno-Industrial|Electronic|Pop-Folk|Eurodance|Dream|Southern Rock|Comedy|Cult|Gangsta|Top 40|Christian Rap|" +
    "Pop/Funk|Jungle|Native American|Cabaret|New Wave|Psychedelic|Rave|Showtunes|Trailer|Lo-Fi|Tribal|Acid Punk|" +
    "Acid Jazz|Polka|Retro|Musical|Rock & Roll|Hard Rock").split('|')

private data class MpegFrame(val size: Int, val format: Int)

private fun mpeg(bytes: ByteArray, at: Int): MpegFrame? {
    if (bytes.size - at < 4 || bytes.u(at) != 255 || bytes.u(at + 1) and 0xE0 != 0xE0) return null
    val version = (bytes.u(at + 1) ushr 3) and 3
    val layer = (bytes.u(at + 1) ushr 1) and 3
    val rate = bytes.u(at + 2) ushr 4
    val sample = (bytes.u(at + 2) ushr 2) and 3
    if (version == 1 || layer != 1 || rate !in 1..14 || sample == 3 || bytes.u(at + 3) and 3 == 2) return null
    val hz = sampleRates[sample] / when (version) { 3 -> 1; 2 -> 2; else -> 4 }
    val bitrate = if (version == 3) v1Rates[rate - 1] else v2Rates[rate - 1]
    val pad = (bytes.u(at + 2) ushr 1) and 1
    return MpegFrame((if (version == 3) 144_000 else 72_000) * bitrate / hz + pad, version * 4 + sample)
}

private val sampleRates = intArrayOf(44_100, 48_000, 32_000)
private val v1Rates = intArrayOf(32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
private val v2Rates = intArrayOf(8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)

private fun firstAudio(input: RandomAccessFile, start: Long, end: Long): Long {
    val window = input.at(start, minOf(end - start, 64 * 1024L).toInt())
    for (offset in 0..window.size - 4) {
        val frame = mpeg(window, offset) ?: continue
        val next = start + offset + frame.size
        if (next > end) continue
        if (next == end || next + 4 <= end && mpeg(input.at(next, 4), 0)?.format == frame.format) return start + offset
    }
    throw IOException("No valid MPEG Layer III frames found")
}

private fun shaRange(input: RandomAccessFile, start: Long, end: Long): String {
    input.seek(start)
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(64 * 1024)
    var left = end - start
    while (left > 0) {
        val count = minOf(left, buffer.size.toLong()).toInt()
        input.readFully(buffer, 0, count)
        digest.update(buffer, 0, count)
        left -= count
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private fun footer(header: ByteArray) = header.copyOf().apply { "3DI".toByteArray(Charsets.ISO_8859_1).copyInto(this) }

private fun ByteArray.stuff(): ByteArray = ByteArrayOutputStream(size).also { out ->
    for (i in indices) {
        val value = u(i)
        out.write(value)
        if (value == 255 && (i == lastIndex || u(i + 1) == 0 || u(i + 1) >= 224)) out.write(0)
    }
}.toByteArray()

private fun ByteArray.unstuff(): ByteArray = ByteArrayOutputStream(size).also { out ->
    var i = 0
    while (i < size) {
        val value = u(i++)
        out.write(value)
        if (value == 255 && i < size && u(i) == 0 && (i + 1 == size || u(i + 1) == 0 || u(i + 1) >= 224)) i++
    }
}.toByteArray()

private fun ByteArray.u(i: Int) = this[i].toInt() and 255
private fun ByteArray.ascii(start: Int, length: Int) = String(this, start, length, Charsets.ISO_8859_1)
private fun ByteArray.integer(start: Int) = ByteBuffer.wrap(this, start, 4).int
private fun ByteArray.syncInt(start: Int, bytes: Int) = syncLong(start, bytes).toInt()
private fun ByteArray.syncLong(start: Int, bytes: Int): Long {
    var value = 0L
    repeat(bytes) {
        val unit = u(start + it)
        checkMp3(unit < 128, "Invalid synchsafe size")
        value = (value shl 7) or unit.toLong()
    }
    return value
}
private fun syncBytes(value: Long, length: Int) = ByteArray(length) { index ->
    ((value ushr ((length - index - 1) * 7)) and 127).toByte()
}
private fun intBytes(value: Int) = ByteBuffer.allocate(4).putInt(value).array()
private fun checksum(bytes: ByteArray, start: Int, end: Int) = CRC32().apply { update(bytes, start, end - start) }.value
private fun ByteArray?.orEmptyBytes() = this ?: ByteArray(0)
private fun RandomAccessFile.at(offset: Long, size: Int) = ByteArray(size).also { seek(offset); readFully(it) }
private fun checkMp3(ok: Boolean, message: String = "Corrupt or unsupported ID3 tag") {
    if (!ok) throw IOException(message)
}

internal fun readId3YoutubeTags(input: InputStream): List<String> {
    val tag = parseId3Stream(input)
    return tag.frames.mapNotNull { frame -> readable {
        if (frame.id != "COMM" && frame.id != "WXXX") return@readable null
        val body = tag.payload(frame)
        val encoding = body.u(0)
        val start = if (frame.id == "COMM") 4 else 1
        val separator = stringEnd(body, start, encoding)
        val from = separator + terminator(encoding)
        if (from > body.size) null
        else if (frame.id == "WXXX") decodedText(body, from, body.size, 0)
        else decodedText(body, from, body.size, encoding, body.copyOfRange(start, minOf(separator, start + 2)))
    } }
}
