package app.plait.listen

import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel

internal data class ChapterMark(val start: Long, val title: String)
internal data class Mp4BookInfo(val chapters: List<ChapterMark> = emptyList(), val narrator: String? = null)

/** Seek directly to boxes and text samples. Audio data is never loaded into memory. */
internal fun readMp4BookInfo(channel: FileChannel, offset: Long = 0, length: Long = channel.size() - offset): Mp4BookInfo =
    try {
        Mp4BookReader(channel, offset, length).read()
    } catch (_: IOException) {
        Mp4BookInfo()
    } catch (_: RuntimeException) {
        Mp4BookInfo()
    }

/** Verification reads both chapter formats even when Nero chapters take precedence for playback. */
internal fun readMp4ChapterTracks(channel: FileChannel): Pair<List<ChapterMark>, List<ChapterMark>> =
    Mp4BookReader(channel, 0, channel.size()).chapterTracks()

private class Mp4BookReader(private val channel: FileChannel, private val offset: Long, private val length: Long) {
    private data class Box(val type: String, val start: Long, val end: Long)
    private data class ChunkRun(val firstChunk: Long, val samplesPerChunk: Long)
    private data class TimeRun(val samples: Long, val delta: Long)

    fun read(): Mp4BookInfo {
        val movie = boxes(0, length).firstOrNull { it.type == "moov" } ?: return Mp4BookInfo()
        val children = children(movie)
        val userData = children.firstOrNull { it.type == "udta" }?.let(::children).orEmpty()
        val nero = (userData + children).firstOrNull { it.type == "chpl" }
        val chapters = if (nero == null) quickTime(children) else readNero(nero)
        val meta = (userData + children).firstOrNull { it.type == "meta" }
        return Mp4BookInfo(chapters, meta?.let(::narrator))
    }

    fun chapterTracks(): Pair<List<ChapterMark>, List<ChapterMark>> {
        val movie = boxes(0, length).firstOrNull { it.type == "moov" } ?: return emptyList<ChapterMark>() to emptyList()
        val children = children(movie)
        val userData = children.firstOrNull { it.type == "udta" }?.let(::children).orEmpty()
        val nero = (userData + children).firstOrNull { it.type == "chpl" }?.let(::readNero).orEmpty()
        return nero to quickTime(children)
    }

    private fun readNero(box: Box): List<ChapterMark> {
        val data = payload(box, 70_000)
        val version = data.get().toInt()
        data.position(if (version == 0) 4 else 8)
        return List(data.get().toInt() and 255) {
            val ticks = data.long
            verify(ticks >= 0)
            val title = ByteArray(data.get().toInt() and 255).also(data::get)
            ChapterMark(ticks / 10_000, title.toString(Charsets.UTF_8))
        }.sortedBy { it.start }
    }

    private fun quickTime(movie: List<Box>): List<ChapterMark> {
        val tracks = movie.filter { it.type == "trak" }.map(::children)
        val chapterId = tracks.firstNotNullOfOrNull { track ->
            val header = child(track, "tkhd") ?: return@firstNotNullOfOrNull null
            if (buffer(header.start, 4).int and 1 == 0) return@firstNotNullOfOrNull null
            child(track, "tref")?.let(::children)?.let { child(it, "chap") }
                ?.takeIf { it.end - it.start >= 4 }?.let { buffer(it.start, 4).int }
        } ?: return emptyList()
        val track = tracks.firstOrNull { candidate ->
            val header = child(candidate, "tkhd") ?: return@firstOrNull false
            val idOffset = if (buffer(header.start, 1).get().toInt() == 1) 20 else 12
            header.end - header.start >= idOffset + 4 && buffer(header.start + idOffset, 4).int == chapterId
        } ?: return emptyList()
        val media = child(track, "mdia")?.let(::children) ?: return emptyList()
        val mediaScale = child(media, "mdhd")?.let(::timeScale) ?: return emptyList()
        val table = child(media, "minf")?.let(::children)?.let { child(it, "stbl") }?.let(::children)
            ?: return emptyList()
        val description = child(table, "stsd") ?: return emptyList()
        if (boxes(description.start + 8, description.end).firstOrNull()?.type !in setOf("text", "tx3g")) return emptyList()
        val sizes = child(table, "stsz")?.let(::readSizes) ?: return emptyList()
        if (sizes.isEmpty()) return emptyList()
        val offsets = child(table, "co64")?.let { entries(it, 8) { long } }
            ?: child(table, "stco")?.let { entries(it, 4) { uint() } } ?: return emptyList()
        val chunks = child(table, "stsc")?.let {
            entries(it, 12) { ChunkRun(uint(), uint()).also { uint() } }
        }.orEmpty()
        verify(chunks.firstOrNull()?.firstChunk == 1L && chunks.zipWithNext().all { (a, b) -> a.firstChunk < b.firstChunk })
        val times = child(table, "stts")?.let { entries(it, 8) { TimeRun(uint(), uint()) } }.orEmpty()
        verify(times.all { it.samples > 0 } && times.sumOf { it.samples } == sizes.size.toLong())
        val composition = child(table, "ctts")?.let { box ->
            val signed = buffer(box.start, 1).get().toInt() == 1
            entries(box, 8) { TimeRun(uint(), if (signed) int.toLong() else uint()) }
        }
        verify(composition == null || (composition.all { it.samples > 0 } && composition.sumOf { it.samples } == sizes.size.toLong()))

        val edit = child(track, "edts")?.let(::children)?.let { child(it, "elst") }
        val movieScale = child(movie, "mvhd")?.let(::timeScale)
        val timeOffset = if (edit != null && movieScale != null) editOffset(edit, movieScale, mediaScale) else 0L
        var chunkRun = 0
        var timeRun = 0
        var compositionRun = 0
        var sample = 0
        var decodeTime = 0L
        var remainingTimes = times.first().samples
        var remainingComposition = composition?.first()?.samples ?: 0
        return buildList {
            for ((chunk, firstOffset) in offsets.withIndex()) {
                if (chunks.getOrNull(chunkRun + 1)?.firstChunk == chunk + 1L) chunkRun++
                val count = chunks[chunkRun].samplesPerChunk
                verify(count in 1L..(sizes.size - sample).toLong())
                var position = firstOffset
                repeat(count.toInt()) {
                    val size = sizes[sample++]
                    verify(size in 2..65_537 && position >= 0 && position <= length - size)
                    val titleLength = buffer(position, 2).short.toInt() and 65535
                    verify(titleLength <= size - 2)
                    val text = ByteArray(titleLength).also { buffer(position + 2, titleLength).get(it) }
                    val timestamp = decodeTime + (composition?.get(compositionRun)?.delta ?: 0)
                    val start = scale(timestamp, mediaScale) + timeOffset
                    add(ChapterMark(start.coerceAtLeast(0), decodeText(text)))
                    position += size
                    decodeTime += times[timeRun].delta
                    if (--remainingTimes == 0L && sample < sizes.size) remainingTimes = times[++timeRun].samples
                    if (composition != null && --remainingComposition == 0L && sample < sizes.size) {
                        remainingComposition = composition[++compositionRun].samples
                    }
                }
            }
            verify(sample == sizes.size)
        }.sortedBy { it.start }.distinctBy { it.start }
    }

    private fun editOffset(box: Box, movieScale: Long, mediaScale: Long): Long {
        val wide = buffer(box.start, 1).get().toInt() == 1
        val edits = entries(box, if (wide) 20 else 12) {
            val duration = if (wide) long else uint()
            val time = if (wide) long else int.toLong()
            int // Media rate. Chapter tracks use normal playback rate.
            duration to time
        }
        val emptyDuration = edits.takeWhile { it.second == -1L }.sumOf { it.first }
        val mediaStart = edits.firstOrNull { it.second >= 0 }?.second ?: 0
        return scale(emptyDuration, movieScale) - scale(mediaStart, mediaScale)
    }

    private fun readSizes(box: Box): List<Long> {
        verify(box.end - box.start >= 12)
        val header = buffer(box.start + 4, 8)
        val fixed = header.uint()
        val count = header.uint()
        verify(count <= MAX_ENTRIES)
        if (fixed != 0L) return List(count.toInt()) { fixed }
        verify(count * 4 <= box.end - box.start - 12)
        val data = buffer(box.start + 12, count.toInt() * 4)
        return List(count.toInt()) { data.uint() }
    }

    private fun narrator(meta: Box): String? {
        val items = boxes(meta.start + 4, meta.end).firstOrNull { it.type == "ilst" } ?: return null
        return children(items).firstNotNullOfOrNull { item ->
            if (item.type != "----" && item.type != "©nrt") return@firstNotNullOfOrNull null
            val tags = children(item)
            if (item.type == "----") {
                val name = child(tags, "name")?.let { text(it, 4) }
                if (!name.equals("narrator", ignoreCase = true)) return@firstNotNullOfOrNull null
            }
            child(tags, "data")?.let { text(it, 8) }?.takeIf(String::isNotBlank)
        }
    }

    private fun text(box: Box, prefix: Int): String? {
        val size = box.end - box.start - prefix
        if (size !in 1..8192) return null
        return decodeText(ByteArray(size.toInt()).also { buffer(box.start + prefix, it.size).get(it) })
    }

    private fun decodeText(bytes: ByteArray): String =
        if (bytes.size >= 2 && (bytes[0].toInt() and 255) in listOf(254, 255)) bytes.toString(Charsets.UTF_16)
        else bytes.toString(Charsets.UTF_8)

    private fun timeScale(box: Box): Long {
        val start = box.start + if (buffer(box.start, 1).get().toInt() == 1) 20 else 12
        verify(start + 4 <= box.end)
        return buffer(start, 4).uint().also { verify(it > 0) }
    }

    private fun scale(time: Long, ticksPerSecond: Long): Long =
        time / ticksPerSecond * 1_000 + time % ticksPerSecond * 1_000 / ticksPerSecond

    private fun <T> entries(box: Box, width: Int, decode: ByteBuffer.() -> T): List<T> {
        verify(box.end - box.start >= 8)
        val count = buffer(box.start + 4, 4).uint()
        verify(count <= MAX_ENTRIES && count * width <= box.end - box.start - 8)
        val data = buffer(box.start + 8, count.toInt() * width)
        return List(count.toInt()) { data.decode() }
    }

    private fun payload(box: Box, max: Int): ByteBuffer {
        verify(box.end - box.start <= max)
        return buffer(box.start, (box.end - box.start).toInt())
    }

    private fun children(box: Box) = boxes(box.start, box.end).toList()
    private fun child(boxes: List<Box>, type: String) = boxes.firstOrNull { it.type == type }

    private fun boxes(start: Long, end: Long) = sequence {
        var cursor = start
        var count = 0
        while (cursor <= end - 8) {
            verify(++count <= MAX_ENTRIES)
            val header = buffer(cursor, 8)
            val size = header.uint()
            val type = ByteArray(4).also(header::get).toString(Charsets.ISO_8859_1)
            val headerSize = if (size == 1L) 16 else 8
            verify(end - cursor >= headerSize)
            val length = when (size) {
                0L -> end - cursor
                1L -> buffer(cursor + 8, 8).long
                else -> size
            }
            verify(length >= headerSize && length <= end - cursor)
            yield(Box(type, cursor + headerSize, cursor + length))
            cursor += length
        }
    }

    private fun buffer(position: Long, size: Int): ByteBuffer {
        verify(position >= 0 && size >= 0 && position <= length - size && offset >= 0 && offset <= Long.MAX_VALUE - position)
        val data = ByteBuffer.allocate(size)
        while (data.hasRemaining()) {
            if (channel.read(data, offset + position + data.position()) <= 0) throw EOFException()
        }
        data.flip()
        return data
    }

    private fun ByteBuffer.uint() = int.toLong() and 0xFFFF_FFFFL

    private fun verify(valid: Boolean) {
        if (!valid) throw IOException("Invalid MP4 chapter data")
    }

    private companion object {
        const val MAX_ENTRIES = 20_000
    }
}
