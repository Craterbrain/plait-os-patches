package app.plait.listen

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.charset.CodingErrorAction
import java.security.MessageDigest

private const val UINT32 = 0xffff_ffffL
private const val MAX_MOVIE = 64 * 1024 * 1024
private const val PADDING = 4096
private val paddingTypes = setOf("free", "skip")

private data class FileBox(val type: String, val start: Long, val end: Long, val header: Int, val toEnd: Boolean = false) {
    val size get() = end - start
    val data get() = start + header
}

private class MovieBox(
    val type: String,
    val payload: ByteArray,
    val extended: Boolean = false,
    val toEnd: Boolean = false,
) {
    val children get() = children(0)
    fun children(prefix: Int): List<MovieBox> {
        checkMp4(payload.size >= prefix)
        return boxRanges(prefix.toLong(), payload.size.toLong()) { position, count ->
            payload.copyOfRange(position.toInt(), position.toInt() + count)
        }.map { MovieBox(it.type, payload.copyOfRange(it.data.toInt(), it.end.toInt()), it.header == 16, it.toEnd) }
    }

    fun bytes(): ByteArray {
        val header = boxHeader(type, payload.size.toLong(), extended)
        if (toEnd) header.fill(0, 0, 4)
        return header + payload
    }

    fun withChildren(children: List<MovieBox>, prefix: Int = 0): MovieBox {
        val length = children.sumOf { it.payload.size.toLong() + if (it.extended) 16 else 8 } + prefix
        checkMp4(length <= MAX_MOVIE, "MP4 movie metadata is too large.")
        val output = ByteArrayOutputStream(length.toInt())
        output.write(payload, 0, prefix)
        children.forEachIndexed { index, child ->
            // An untouched terminal box keeps its exact header. A terminal box cannot have siblings appended after it.
            checkMp4(!child.toEnd || index == children.lastIndex, "Cannot extend metadata after a size-zero MP4 box.")
            output.write(child.bytes())
        }
        return MovieBox(type, output.toByteArray(), extended, toEnd)
    }

    val size get() = payload.size + if (extended) 16 else 8
}

private data class Mp4Layout(
    val boxes: List<FileBox>,
    val movie: FileBox,
    val moov: MovieBox,
    val media: List<FileBox>,
)

internal data class Mp4FileDetails(val tags: TrackMetadata, val cover: ByteArray?)

internal fun readMp4FileDetails(source: File): Mp4FileDetails =
    RandomAccessFile(source, "r").use { readMp4FileDetails(it) }

internal fun readMp4FileDetails(source: RandomAccessFile): Mp4FileDetails = readMp4FileDetails(source.channel)

internal fun readMp4FileDetails(channel: FileChannel): Mp4FileDetails =
    readIlst(readMp4Ilst(channel, 0, channel.size()))

internal fun readMp4YoutubeTags(channel: FileChannel, offset: Long = 0, length: Long = channel.size() - offset): List<String> =
    readMp4Ilst(channel, offset, length)?.children.orEmpty()
        .filter { it.type == "©cmt" || it.type == "purl" }.mapNotNull(::tagText)

private fun readMp4Ilst(channel: FileChannel, start: Long, length: Long): MovieBox? {
    val layout = loadMp4(length, writing = false) { offset, count ->
        val bytes = ByteBuffer.allocate(count)
        var position = start + offset
        while (bytes.hasRemaining()) {
            val read = channel.read(bytes, position)
            checkMp4(read > 0)
            position += read
        }
        bytes.array()
    }
    return layout.moov.metadata()?.ilst
}

internal fun prepareMp4Copy(original: File, candidate: File, patch: Mp4FileDetails) {
    require(original.canonicalFile != candidate.canonicalFile)
    try {
        RandomAccessFile(original, "r").use { source ->
            val layout = loadMp4(source, writing = true)
            val plan = editMovie(layout, patch)
            candidate.outputStream().use { output ->
                val buffer = ByteArray(128 * 1024)
                val before = layout.movie.start
                source.seek(0)
                transfer(source, before, buffer, output::write)
                output.write(plan.moov.bytes())
                if (plan.padding >= 8) {
                    val extended = plan.padding > UINT32
                    var remaining = plan.padding - if (extended) 16 else 8
                    output.write(boxHeader(plan.paddingType, remaining, extended))
                    buffer.fill(0)
                    while (remaining > 0) {
                        val count = minOf(remaining, buffer.size.toLong()).toInt()
                        output.write(buffer, 0, count)
                        remaining -= count
                    }
                }
                val tail = layout.movie.end + plan.consumed
                source.seek(tail)
                transfer(source, source.length() - tail, buffer, output::write)
                output.fd.sync()
            }
        }
        verifyMp4Copy(original, candidate, patch)
    } catch (e: Exception) {
        candidate.delete()
        throw e
    }
}

private data class MovieEdit(
    val moov: MovieBox,
    val consumed: Long = 0,
    val padding: Long = 0,
    val paddingType: String = "free",
)

private fun editMovie(layout: Mp4Layout, patch: Mp4FileDetails): MovieEdit {
    val metadata = layout.moov.metadata()
    val items = editIlst(metadata?.ilst, patch)
    val base = replaceMetadata(layout.moov, metadata, items, pad = false, absorb = true)
    if (base.size == layout.moov.size) return MovieEdit(base)
    val adjacent = layout.boxes.getOrNull(layout.boxes.indexOf(layout.movie) + 1)
        ?.takeIf { it.type in paddingTypes }
    if (adjacent != null) {
        val remaining = layout.movie.size + adjacent.size - base.size
        if (fitsPadding(remaining)) return MovieEdit(base, adjacent.size, remaining, adjacent.type)
    }

    val rebuilt = replaceMetadata(layout.moov, metadata, items, pad = true, absorb = false)
    if (layout.media.all { it.start < layout.movie.start }) return MovieEdit(rebuilt)
    checkMp4(layout.boxes.none { it.type in setOf("sidx", "mfra", "ssix", "meta") },
        "This MP4 uses indexes Listen cannot move safely.")
    var delta = rebuilt.size - layout.movie.size
    // Widening an offset table grows moov again and can force further promotions.
    while (true) {
        val moved = rewriteOffsets(rebuilt) { offset ->
            val region = layout.media.firstOrNull { offset in it.data until it.end }
                ?: throw IOException("An MP4 chunk points outside its media data.")
            if (region.start >= layout.movie.end) Math.addExact(offset, delta) else offset
        }
        val actual = moved.size - layout.movie.size
        if (actual == delta) return MovieEdit(moved)
        checkMp4(if (delta >= 0) actual > delta else actual >= delta)
        delta = actual
    }
}

private data class MetadataPath(val udta: MovieBox, val meta: MovieBox, val ilst: MovieBox?)

private fun MovieBox.metadata(): MetadataPath? {
    val candidates = children.filter { it.type == "udta" }.flatMap { udta ->
        udta.children.filter { it.type == "meta" }.map { udta to it }
    }.filter { (_, meta) ->
        val children = meta.children(4)
        val handler = children.unique("hdlr")
        if (handler == null) children.any { it.type == "ilst" }
        else handler.payload.size >= 12 && handler.payload.string(8, 4) == "mdir"
    }
    checkMp4(candidates.size <= 1, "This MP4 has multiple iTunes metadata containers.")
    return candidates.singleOrNull()?.let { (udta, meta) ->
        MetadataPath(udta, meta, meta.children(4).unique("ilst"))
    }
}

private fun replaceMetadata(
    movie: MovieBox, path: MetadataPath?, ilst: MovieBox, pad: Boolean, absorb: Boolean,
): MovieBox {
    val oldUdta = path?.udta ?: movie.children.firstOrNull { it.type == "udta" }
    val oldMeta = path?.meta
    val meta = oldMeta ?: MovieBox("meta", ByteArray(4)).withChildren(listOf(
        MovieBox("hdlr", ByteArray(25).apply {
            "mdirappl".toByteArray().copyInto(this, 8)
        }),
    ), 4)
    val editedMeta = replaceChild(meta, path?.ilst, ilst, 4, absorb, pad)
    val udta = oldUdta ?: MovieBox("udta", byteArrayOf())
    val editedUdta = replaceChild(udta, oldMeta, editedMeta, 0, absorb)
    return replaceChild(movie, oldUdta, editedUdta, 0, absorb)
}

private fun replaceChild(
    parent: MovieBox, old: MovieBox?, fresh: MovieBox, prefix: Int, absorb: Boolean, pad: Boolean = false,
): MovieBox {
    val boxes = parent.children(prefix).toMutableList()
    val index = if (old == null) boxes.size else boxes.indexOfFirst { it.same(old) }
    checkMp4(index >= 0)
    if (old == null) boxes.add(fresh) else boxes[index] = fresh
    if (absorb && fresh.size != (old?.size ?: 0)) {
        for (neighbor in listOf(index + 1, index - 1)) {
            val free = boxes.getOrNull(neighbor)?.takeIf { it.type in paddingTypes } ?: continue
            val remaining = free.size.toLong() + (old?.size ?: 0) - fresh.size
            if (!fitsPadding(remaining)) continue
            if (remaining == 0L) boxes.removeAt(neighbor)
            else boxes[neighbor] = MovieBox(free.type, free.payload.copyOf(remaining.toInt() - 8))
            break
        }
    }
    if (pad) boxes.add(index + 1, MovieBox("free", ByteArray(PADDING - 8)))
    return parent.withChildren(boxes, prefix)
}

private fun fitsPadding(size: Long) = size == 0L || size >= 8

private val textKeys = mapOf(
    "©nam" to DetailField.Title, "©ART" to DetailField.Artist, "©alb" to DetailField.Album,
    "aART" to DetailField.AlbumArtist, "©gen" to DetailField.Genre, "©day" to DetailField.Year,
)

private fun editIlst(old: MovieBox?, patch: Mp4FileDetails): MovieBox {
    val changed = linkedMapOf<String, MovieBox>()
    fun put(key: String, type: Int, bytes: ByteArray) {
        val data = MovieBox("data", ByteBuffer.allocate(bytes.size + 8).putInt(type).putInt(0).put(bytes).array())
        changed[key] = MovieBox(key, data.bytes())
    }
    val tags = patch.tags
    for ((key, field) in textKeys) {
        val value = if (field == DetailField.Year) tags.year?.let { year ->
            yearForFile(year, old?.children?.firstOrNull { it.type == key }?.let(::tagText))
        } else tags.value(field) as? String
        if (value != null) put(key, 1, value.toByteArray(Charsets.UTF_8))
    }
    val prior = readIlst(old).tags
    fun pair(key: String, number: Int?, total: Int?, previousNumber: Int?, previousTotal: Int?) {
        if (number == null && total == null) return
        val index = number?.takeIf { it > 0 } ?: previousNumber ?: return
        val count = total ?: previousTotal ?: 0
        checkMp4(index in 0..65535 && count in 0..65535, "MP4 track or disc number is too large.")
        val bytes = ByteBuffer.allocate(if (key == "trkn") 8 else 6)
            .putShort(0).putShort(index.toShort()).putShort(count.toShort()).array()
        put(key, 0, bytes)
    }
    pair("trkn", tags.track, tags.tracks, prior.track, prior.tracks)
    pair("disk", tags.disc, tags.discs, prior.disc, prior.discs)
    tags.itunesAdvisory?.let { put("rtng", 21, byteArrayOf(it.toByte())) }
    patch.cover?.let {
        checkMp4(it.size in 4..MAX_MOVIE && it[0] == 0xff.toByte() && it[1] == 0xd8.toByte(), "MP4 artwork must be JPEG.")
        put("covr", 13, it)
    }
    val written = hashSetOf<String>()
    val items = old?.children.orEmpty().mapNotNull { atom ->
        val key = if (atom.type == "gnre" && "©gen" in changed) "©gen" else atom.type
        if (key !in changed) atom else changed[key]?.takeIf { written.add(key) }
    } + changed.filterKeys { it !in written }.values
    return (old ?: MovieBox("ilst", byteArrayOf())).withChildren(items)
}

private fun tagData(atom: MovieBox): ByteArray? =
    atom.children.firstOrNull { it.type == "data" }?.payload?.takeIf { it.size >= 8 }

private fun tagText(atom: MovieBox): String? {
    val data = tagData(atom) ?: return null
    val charset = when (ByteBuffer.wrap(data).int) {
        1 -> Charsets.UTF_8
        2 -> Charsets.UTF_16BE
        else -> return null
    }
    return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
        .decode(ByteBuffer.wrap(data, 8, data.size - 8)).toString()
}

private fun readIlst(ilst: MovieBox?): Mp4FileDetails {
    val entries = ilst?.children.orEmpty().groupBy { it.type }
    fun text(key: String) = entries[key]?.firstOrNull()?.let(::tagText)
    fun number(key: String, offset: Int) = entries[key]?.firstOrNull()?.let(::tagData)
        ?.takeIf { it.size >= offset + 2 }?.let { ByteBuffer.wrap(it).getShort(offset).toInt() and 65535 }?.takeIf { it > 0 }
    val release = text("©day")
    val rating = entries["rtng"]?.firstOrNull()?.let(::tagData)?.getOrNull(8)?.toInt()
    val cover = entries["covr"]?.firstOrNull()?.let(::tagData)?.let { it.copyOfRange(8, it.size) }
    return Mp4FileDetails(TrackMetadata(
        title = text("©nam"), artist = text("©ART"), album = text("©alb"), albumArtist = text("aART"),
        genre = text("©gen"), year = release?.take(4)?.toIntOrNull()?.takeIf { it > 0 },
        releaseDate = release,
        track = number("trkn", 10), tracks = number("trkn", 10)?.let { number("trkn", 12) },
        disc = number("disk", 10), discs = number("disk", 10)?.let { number("disk", 12) },
        explicit = when (rating) { 0, 2 -> false; 1, 4 -> true; else -> null },
        advisory = rating?.takeIf { it == 2 },
    ), cover)
}

private fun MovieBox.same(other: MovieBox) =
    type == other.type && extended == other.extended && toEnd == other.toEnd && payload.contentEquals(other.payload)

private fun List<MovieBox>.unique(type: String): MovieBox? {
    val matches = filter { it.type == type }
    checkMp4(matches.size <= 1)
    return matches.singleOrNull()
}

private fun List<MovieBox>.required(type: String) = unique(type) ?: throw IOException("MP4 is missing $type.")

private fun loadMp4(file: RandomAccessFile, writing: Boolean): Mp4Layout =
    loadMp4(file.length(), writing, file::at)

private fun loadMp4(length: Long, writing: Boolean, read: (Long, Int) -> ByteArray): Mp4Layout {
    val boxes = boxRanges(0, length, read)
    if (writing) checkMp4(boxes.none { it.type == "moof" }, "Saving details in fragmented MP4 files is unsupported.")
    val movie = boxes.singleOrNull { it.type == "moov" } ?: throw IOException("Expected one MP4 movie box.")
    checkMp4(movie.end - movie.data <= MAX_MOVIE, "MP4 movie metadata is too large.")
    val atom = MovieBox("moov", read(movie.data, (movie.end - movie.data).toInt()), movie.header == 16, movie.toEnd)
    val media = boxes.filter { it.type == "mdat" }
    if (writing) {
        checkMp4(atom.children.none { it.type == "mvex" }, "Saving details in fragmented MP4 files is unsupported.")
        val handlers = atom.children.filter { it.type == "trak" }.map {
            val handler = it.children.required("mdia").children.required("hdlr")
            checkMp4(handler.payload.size >= 12)
            handler.payload.string(8, 4)
        }
        checkMp4("soun" in handlers && "vide" !in handlers, "Save to file supports MP4 audio files.")
        checkMp4(media.isNotEmpty())
    }
    return Mp4Layout(boxes, movie, atom, media)
}

private fun boxRanges(start: Long, end: Long, read: (Long, Int) -> ByteArray): List<FileBox> = buildList {
    var at = start
    while (at < end) {
        checkMp4(size < 100_000, "Too many MP4 boxes.")
        checkMp4(end - at >= 8)
        val raw = read(at, 8)
        val size32 = ByteBuffer.wrap(raw).uint()
        val header = if (size32 == 1L) 16 else 8
        checkMp4(end - at >= header)
        val size = when (size32) {
            0L -> end - at
            1L -> ByteBuffer.wrap(read(at + 8, 8)).long
            else -> size32
        }
        checkMp4(size in header.toLong()..(end - at))
        add(FileBox(raw.string(4, 4), at, at + size, header, size32 == 0L))
        at += size
    }
}

private fun boxHeader(type: String, payload: Long, extended: Boolean = false): ByteArray {
    val wide = extended || payload + 8 > UINT32
    return ByteBuffer.allocate(if (wide) 16 else 8).apply {
        putInt(if (wide) 1 else (payload + 8).toInt())
        put(type.toByteArray(Charsets.ISO_8859_1))
        if (wide) putLong(payload + 16)
    }.array()
}

private fun ByteArray.string(start: Int, count: Int) = String(this, start, count, Charsets.ISO_8859_1)
private fun ByteBuffer.uint() = int.toLong() and UINT32
private fun RandomAccessFile.at(position: Long, count: Int) = ByteArray(count).also { seek(position); readFully(it) }
private fun checkMp4(valid: Boolean, message: String = "Corrupt or unsupported MP4 box.") {
    if (!valid) throw IOException(message)
}

private inline fun transfer(file: RandomAccessFile, size: Long, bytes: ByteArray, write: (ByteArray, Int, Int) -> Unit) {
    var remaining = size
    while (remaining > 0) {
        val count = minOf(remaining, bytes.size.toLong()).toInt()
        file.readFully(bytes, 0, count)
        write(bytes, 0, count)
        remaining -= count
    }
}

private val trackPath = listOf("trak", "mdia", "minf", "stbl")

private fun rewriteOffsets(moov: MovieBox, move: (Long) -> Long): MovieBox {
    fun rewrite(parent: MovieBox, depth: Int): MovieBox = parent.withChildren(parent.children.map { child ->
        when {
            depth < trackPath.size -> if (child.type == trackPath[depth]) rewrite(child, depth + 1) else child
            child.type in setOf("stco", "co64") -> {
                val offsets = chunkOffsets(child).map(move)
                val wide = child.type == "co64" || offsets.any { it > UINT32 }
                val bytes = ByteBuffer.allocate(8 + offsets.size * if (wide) 8 else 4)
                    .putInt(ByteBuffer.wrap(child.payload).int).putInt(offsets.size)
                offsets.forEach { if (wide) bytes.putLong(it) else bytes.putInt(it.toInt()) }
                MovieBox(if (wide) "co64" else "stco", bytes.array(), child.extended, child.toEnd)
            }
            else -> child
        }
    })
    return rewrite(moov, 0)
}

private fun chunkOffsets(box: MovieBox): LongArray {
    val width = if (box.type == "co64") 8 else 4
    val data = table(box, width)
    checkMp4(data.remaining() / width <= 2_000_000, "Too many MP4 chunks.")
    return LongArray(data.remaining() / width) {
        (if (width == 8) data.long else data.uint()).also { checkMp4(it >= 0) }
    }
}

private fun table(box: MovieBox, width: Int): ByteBuffer {
    val data = ByteBuffer.wrap(box.payload)
    checkMp4(data.remaining() >= 8)
    checkMp4(data.int == 0)
    val count = data.uint()
    checkMp4(count * width == data.remaining().toLong())
    return data
}

private fun Mp4Layout.sampleHashes(file: RandomAccessFile): List<List<Byte>> {
    val buffer = ByteArray(128 * 1024)
    var remainingMediaBytes = media.sumOf { it.end - it.data }
    return moov.children.filter { it.type == "trak" }.map { track ->
        val boxes = trackPath.drop(1).fold(track) { parent, name -> parent.children.required(name) }.children
        val offsetBox = boxes.filter { it.type == "stco" || it.type == "co64" }.singleOrNull()
            ?: throw IOException("Expected one MP4 chunk-offset table per track.")
        val chunks = chunkOffsets(offsetBox)
        val stsz = ByteBuffer.wrap(boxes.required("stsz").payload)
        checkMp4(stsz.remaining() >= 12 && stsz.int == 0)
        val fixed = stsz.uint()
        val count = stsz.uint()
        checkMp4(stsz.remaining().toLong() == if (fixed == 0L) count * 4 else 0L)
        val descriptionBox = boxes.required("stsd")
        val descriptions = ByteBuffer.wrap(descriptionBox.payload)
        checkMp4(descriptions.remaining() >= 8 && descriptions.int == 0)
        val descriptionCount = descriptions.uint()
        checkMp4(descriptionCount == descriptionBox.children(8).size.toLong())
        val runs = table(boxes.required("stsc"), 12)
        var previous = 0L
        checkMp4(runs.remaining() / 12 <= 250_000, "Too many MP4 sample-to-chunk entries.")
        val mappings = List(runs.remaining() / 12) {
            val first = runs.uint()
            val samples = runs.uint()
            val description = runs.uint()
            checkMp4(first > previous && first <= chunks.size && samples > 0 && description in 1..descriptionCount)
            previous = first
            first to samples
        }
        checkMp4(if (chunks.isEmpty()) count == 0L && mappings.isEmpty() else mappings.firstOrNull()?.first == 1L)
        val digest = MessageDigest.getInstance("SHA-256")
        var consumed = 0L
        var run = 0
        for ((index, offset) in chunks.withIndex()) {
            if (mappings.getOrNull(run + 1)?.first == index + 1L) run++
            val samples = mappings[run].second
            checkMp4(samples <= count - consumed)
            val match = media.binarySearchBy(offset) { it.data }
            val region = media.getOrNull(if (match >= 0) match else -match - 2)
                ?.takeIf { offset <= it.end }
                ?: throw IOException("An MP4 chunk points outside its media data.")
            val available = region.end - offset
            val length = if (fixed != 0L) {
                checkMp4(samples <= available / fixed)
                fixed * samples
            } else {
                var size = 0L
                repeat(samples.toInt()) {
                    size += stsz.uint()
                    checkMp4(size <= available)
                }
                size
            }
            checkMp4(length <= remainingMediaBytes, "The sample tables describe more data than the MP4 contains.")
            remainingMediaBytes -= length
            file.seek(offset)
            // stsc describes contiguous samples within a chunk. stsz is independently checked byte for byte.
            transfer(file, length, buffer, digest::update)
            consumed += samples
        }
        checkMp4(consumed == count)
        digest.digest().toList()
    }
}

internal fun verifyMp4Copy(original: File, candidate: File, patch: Mp4FileDetails) {
    RandomAccessFile(original, "r").use { source ->
        RandomAccessFile(candidate, "r").use { staged ->
            val before = loadMp4(source, writing = true)
            val after = loadMp4(staged, writing = true)
            val plan = editMovie(before, patch)
            if (plan.padding > 0) {
                val padding = after.boxes.firstOrNull { it.start == after.movie.end }
                checkMp4(padding?.type == plan.paddingType && padding.size == plan.padding, "MP4 padding did not verify.")
            }
            checkMp4(after.moov.same(plan.moov), "MP4 metadata or preserved atoms did not verify.")
            val actual = readIlst(after.moov.metadata()?.ilst)
            for (field in DetailField.entries) {
                if (field == DetailField.Artwork) continue
                if (patch.tags.value(field) == null) continue
                if (field == DetailField.Tracks && patch.tags.track == null && actual.tags.track == null) continue
                if (field == DetailField.Discs && patch.tags.disc == null && actual.tags.disc == null) continue
                checkMp4(actual.tags.sameDetail(patch.tags, field), "${field.label} did not verify.")
            }
            patch.cover?.let { checkMp4(it.contentEquals(actual.cover), "Artwork did not verify.") }

            // Compare opaque top-level atoms too, excluding the padding consumed by the edit.
            val oldBoxes = before.boxes.filter { it != before.movie && !(plan.consumed != 0L && it.start == before.movie.end) }
            val newBoxes = after.boxes.filter { it != after.movie && !(plan.padding != 0L && it.start == after.movie.end) }
            checkMp4(oldBoxes.size == newBoxes.size)
            val buffer = ByteArray(128 * 1024)
            val other = ByteArray(buffer.size)
            for ((a, b) in oldBoxes.zip(newBoxes)) {
                checkMp4(a.type == b.type && a.size == b.size, "A top-level MP4 box changed.")
                val delta = if (a.start < before.movie.start) 0 else plan.moov.size - before.movie.size + plan.padding - plan.consumed
                checkMp4(b.start == a.start + delta, "An MP4 box moved unexpectedly.")
                val size = if (a.type == "mdat") a.header.toLong() else a.size
                source.seek(a.start)
                staged.seek(b.start)
                transfer(source, size, buffer) { _, _, count ->
                    staged.readFully(other, 0, count)
                    checkMp4((0 until count).all { buffer[it] == other[it] }, "A preserved MP4 box changed.")
                }
            }
            checkMp4(before.sampleHashes(source) == after.sampleHashes(staged), "MP4 sample data changed.")
            val chaptersMatch = try {
                readMp4BookInfo(source.channel) == readMp4BookInfo(staged.channel) &&
                    readMp4ChapterTracks(source.channel) == readMp4ChapterTracks(staged.channel)
            } catch (e: RuntimeException) {
                throw IOException("MP4 chapter tables could not be verified.", e)
            }
            checkMp4(chaptersMatch, "MP4 chapters changed.")
        }
    }
}
