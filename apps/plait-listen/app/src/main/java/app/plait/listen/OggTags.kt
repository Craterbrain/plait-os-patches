package app.plait.listen

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

private const val CONTINUED = 1
private const val BOS = 2
private const val EOS = 4
private val capture = "OggS".toByteArray()

private enum class OggCodec(val id: ByteArray, val comments: ByteArray, val headers: Int) {
    Vorbis(byteArrayOf(1) + "vorbis".toByteArray(), byteArrayOf(3) + "vorbis".toByteArray(), 3),
    Opus("OpusHead".toByteArray(), "OpusTags".toByteArray(), 2),
}

private fun ByteArray.startsWith(prefix: ByteArray) = size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

private class OggPage(val bytes: ByteArray) {
    private val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    val flags = bytes[5].toInt() and 255
    val granule = header.getLong(6)
    val serial = header.getInt(14)
    val sequence = header.getInt(18)
    val segmentCount = bytes[26].toInt() and 255
    val bodyStart = 27 + segmentCount
    val endsContinued = segmentCount != 0 && lace(segmentCount - 1) == 255

    fun lace(index: Int) = bytes[27 + index].toInt() and 255
    fun crcValid() = header.getInt(22) == oggCrc(bytes)

    fun write(output: OutputStream, shift: Int) {
        if (shift != 0) {
            header.putInt(18, sequence + shift)
            header.putInt(22, oggCrc(bytes))
        }
        output.write(bytes)
    }
}

private class OggReader(source: InputStream) {
    private val input = DataInputStream(source)
    private var serial: Int? = null
    private var nextSequence = 0
    private var continued = false
    private var ended = false

    fun page(): OggPage? {
        val next = input.read()
        if (next < 0) {
            requireTag(ended, "The Ogg stream is missing its final page.")
            return null
        }
        requireTag(!ended, "Saving chained or multiplexed Ogg streams is unsupported.")
        val header = ByteArray(27).apply {
            this[0] = next.toByte()
            input.readFully(this, 1, 26)
        }
        requireTag(header.startsWith(capture) && header[4] == 0.toByte(), "Invalid Ogg page header.")
        val laces = ByteArray(header[26].toInt() and 255).also(input::readFully)
        val size = laces.sumOf { it.toInt() and 255 }
        val body = ByteArray(size).also(input::readFully)
        val page = OggPage(header + laces + body)
        requireTag(page.crcValid(), "An Ogg page CRC is invalid.")
        requireTag(page.flags and 0xf8 == 0 && page.granule >= -1)
        val priorSerial = serial
        if (priorSerial == null) {
            requireTag(page.flags == BOS && page.sequence == 0)
            serial = page.serial
        } else {
            requireTag(page.serial == priorSerial && page.flags and BOS == 0,
                "Saving chained or multiplexed Ogg streams is unsupported.")
        }
        requireTag(page.sequence == nextSequence && (page.flags and CONTINUED != 0) == continued,
            "Ogg page sequence or packet continuation is invalid.")
        nextSequence++
        // Empty pages carry no new packet continuation information.
        if (page.segmentCount != 0) continued = page.endsContinued
        ended = page.flags and EOS != 0
        requireTag(!ended || !continued, "The last Ogg packet is truncated.")
        return page
    }
}

private data class OggHeaders(
    val codec: OggCodec,
    val first: OggPage,
    val comments: VorbisComments,
    val setup: ByteArray?,
    val followingSequence: Int,
)

private fun OggReader.headers(): OggHeaders {
    val first = page() ?: throw java.io.IOException("Missing Ogg identification header.")
    requireTag(first.granule == 0L && first.segmentCount > 0 && !first.endsContinued &&
        (0 until first.segmentCount - 1).all { first.lace(it) == 255 })
    val id = first.bytes.copyOfRange(first.bodyStart, first.bytes.size)
    val codec = OggCodec.entries.firstOrNull { id.startsWith(it.id) }
        ?: throw java.io.IOException("Save to file supports Ogg Vorbis and Opus.")
    val packets = mutableListOf<ByteArray>()
    val packet = ByteArrayOutputStream()
    var consumed: OggPage
    var pages = 0
    do {
        requireTag(++pages <= 4096, "Too many Ogg header pages.")
        consumed = page() ?: throw java.io.IOException("Missing Ogg comment or setup header.")
        requireTag(consumed.flags and EOS == 0 && consumed.granule in -1L..0L)
        var at = consumed.bodyStart
        for (index in 0 until consumed.segmentCount) {
            requireTag(packets.size < codec.headers - 1, "Ogg headers must finish before the first audio page.")
            val size = consumed.lace(index)
            requireTag(packet.size() + size <= MAX_COMMENT_PACKET, "An Ogg header packet is too large.")
            packet.write(consumed.bytes, at, size)
            at += size
            if (size < 255) {
                packets.add(packet.toByteArray())
                packet.reset()
            }
        }
    } while (packets.size < codec.headers - 1)
    requireTag(consumed.granule == 0L)
    val comment = packets.first()
    requireTag(comment.startsWith(codec.comments), "Invalid Ogg comment header.")
    val comments = VorbisComments.decode(comment.copyOfRange(codec.comments.size, comment.size))
    val setup = packets.getOrNull(1)
    if (codec == OggCodec.Vorbis) {
        requireTag(comments.suffix.firstOrNull()?.toInt()?.and(1) == 1, "Vorbis comment framing is invalid.")
        requireTag(setup?.startsWith(byteArrayOf(5) + "vorbis".toByteArray()) == true, "Missing Vorbis setup packet.")
    }
    return OggHeaders(codec, first, comments, setup, consumed.sequence + 1)
}

internal fun readOggTags(source: InputStream): TrackMetadata = OggReader(source).headers().comments.tags()

internal fun readOggChapters(source: InputStream, duration: Long?): List<Chapter> =
    parseVorbisChapters(OggReader(source).headers().comments.entries, duration)

internal fun prepareOggCopy(original: File, candidate: File, tags: TrackMetadata, jpeg: ByteArray?) {
    require(original.canonicalFile != candidate.canonicalFile)
    try {
        original.inputStream().buffered().use { input ->
            val reader = OggReader(input)
            val headers = reader.headers()
            val comments = headers.comments.edited(tags, jpeg?.let(::flacFrontPicture))
            candidate.outputStream().use { file ->
                val output = file.buffered()
                headers.first.write(output, 0)
                val packets = listOfNotNull(headers.codec.comments + comments.encode(), headers.setup)
                val sequence = writeOggHeaders(output, headers.codec, headers.first.serial, packets)
                val shift = sequence - headers.followingSequence
                while (true) {
                    val page = reader.page() ?: break
                    page.write(output, shift)
                }
                output.flush()
                file.fd.sync()
            }
        }
        verifyOggCopy(original, candidate, tags, jpeg)
    } catch (e: Exception) {
        candidate.delete()
        throw e
    }
}

/** Pack only the metadata/header packets. The identification and audio pages keep their original lacing. */
private fun writeOggHeaders(output: OutputStream, codec: OggCodec, serial: Int, packets: List<ByteArray>): Int {
    var sequence = 1
    var flags = 0
    var count = 0
    val laces = ByteArray(255)
    val body = ByteArrayOutputStream(65_025)
    fun flush(completed: Boolean) {
        val granule = if (codec == OggCodec.Opus && !completed) -1L else 0L
        output.write(makeOggPage(flags, granule, serial, sequence++, laces.copyOf(count), body.toByteArray()))
        flags = if (completed) 0 else CONTINUED
        count = 0
        body.reset()
    }
    for (packet in packets) {
        var at = 0
        do {
            val size = minOf(255, packet.size - at)
            laces[count++] = size.toByte()
            body.write(packet, at, size)
            at += size
            if (count == laces.size) flush(size < 255)
        } while (size == 255) // Whole multiples of 255 need a terminating zero-length lace.
    }
    if (count != 0) flush(true)
    return sequence
}

internal fun verifyOggCopy(original: File, candidate: File, tags: TrackMetadata, jpeg: ByteArray?) {
    original.inputStream().buffered().use { input ->
        candidate.inputStream().buffered().use { output ->
            val source = OggReader(input)
            val staged = OggReader(output)
            val before = source.headers()
            val after = staged.headers()
            requireTag(before.codec == after.codec && before.first.bytes.contentEquals(after.first.bytes) &&
                before.setup.contentEquals(after.setup), "Preserved Ogg headers did not verify.")
            val picture = jpeg?.let(::flacFrontPicture)
            val expected = before.comments.edited(tags, picture)
            requireTag(expected.encode().contentEquals(after.comments.encode()), "Ogg comments did not verify.")
            verifyVorbisFields(tags, after.comments.tags())
            if (picture != null) requireTag(picture.contentEquals(after.comments.frontPicture()), "Ogg artwork did not verify.")
            val old = source.audioSignature()
            val new = staged.audioSignature()
            requireTag(old.packets.contentEquals(new.packets), "Ogg audio packets changed.")
            requireTag(old.pages.contentEquals(new.pages), "Ogg audio page granules or lacing changed.")
        }
    }
}

private data class AudioSignature(val packets: ByteArray, val pages: ByteArray)

private fun OggReader.audioSignature(): AudioSignature {
    val packets = MessageDigest.getInstance("SHA-256")
    val pages = MessageDigest.getInstance("SHA-256")
    val length = ByteBuffer.allocate(8)
    var packetSize = 0L
    var count = 0L
    while (true) {
        val page = page() ?: break
        // Flags, granule position, lacing. Exclude page sequence and CRC from the comparison.
        pages.update(page.bytes, 5, 9)
        pages.update(page.bytes, 26, 1 + page.segmentCount)
        var offset = page.bodyStart
        for (segment in 0 until page.segmentCount) {
            val size = page.lace(segment)
            packets.update(page.bytes, offset, size)
            offset += size
            packetSize += size
            if (size < 255) {
                length.putLong(0, packetSize)
                packets.update(length.array())
                packetSize = 0
                count++
            }
        }
    }
    requireTag(count > 0, "The Ogg stream has no audio packets.")
    return AudioSignature(packets.digest(), pages.digest())
}

internal fun makeOggPage(flags: Int, granule: Long, serial: Int, sequence: Int, laces: ByteArray, body: ByteArray): ByteArray {
    requireTag(laces.size <= 255 && laces.sumOf { it.toInt() and 255 } == body.size)
    val data = ByteBuffer.allocate(27 + laces.size + body.size).order(ByteOrder.LITTLE_ENDIAN)
        .put(capture).put(0).put(flags.toByte()).putLong(granule).putInt(serial).putInt(sequence)
        .putInt(0).put(laces.size.toByte()).put(laces).put(body)
    data.putInt(22, oggCrc(data.array()))
    return data.array()
}

private val crcTable = IntArray(256) { byte ->
    var crc = byte shl 24
    repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x04c11db7 else 0 }
    crc
}

private fun oggCrc(bytes: ByteArray): Int {
    var crc = 0
    for (index in bytes.indices) {
        val byte = if (index in 22..25) 0 else bytes[index].toInt() and 255
        crc = (crc shl 8) xor crcTable[(crc ushr 24) xor byte]
    }
    return crc
}

internal fun readOggYoutubeTags(source: InputStream) = vorbisYoutubeTags(OggReader(source).headers().comments.entries)
