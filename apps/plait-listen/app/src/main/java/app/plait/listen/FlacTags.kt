package app.plait.listen

import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

private const val STREAMINFO = 0
private const val PADDING = 1
private const val COMMENT = 4
private const val PICTURE = 6
private const val BLOCK_MAX = 0xff_ffff
private val flacMarker = "fLaC".toByteArray()

private data class FlacBlock(val type: Int, val data: ByteArray) {
    val size get() = data.size + 4L
}

internal fun readFlacTags(source: InputStream): TrackMetadata = flacMetadata(DataInputStream(source)).comments().tags()

internal fun prepareFlacCopy(original: File, candidate: File, tags: TrackMetadata, jpeg: ByteArray?) {
    require(original.canonicalFile != candidate.canonicalFile)
    try {
        original.inputStream().buffered().use { source ->
            val blocks = flacMetadata(DataInputStream(source))
            requireFlacSync(source)
            val edited = editFlac(blocks, tags, jpeg)
            candidate.outputStream().use { file ->
                val output = file.buffered()
                output.write(flacMarker)
                edited.forEachIndexed { index, block ->
                    val size = block.data.size
                    requireTag(size <= BLOCK_MAX, "A FLAC metadata block is too large.")
                    output.write(block.type or if (index == edited.lastIndex) 0x80 else 0)
                    output.write(size ushr 16)
                    output.write(size ushr 8)
                    output.write(size)
                    output.write(block.data)
                }
                source.copyTo(output)
                output.flush()
                file.fd.sync()
            }
        }
        verifyFlacCopy(original, candidate, tags, jpeg)
    } catch (e: Exception) {
        candidate.delete()
        throw e
    }
}

internal fun verifyFlacCopy(original: File, candidate: File, tags: TrackMetadata, jpeg: ByteArray?) {
    original.inputStream().buffered().use { source ->
        candidate.inputStream().buffered().use { staged ->
            val before = flacMetadata(DataInputStream(source))
            val after = flacMetadata(DataInputStream(staged))
            val expected = editFlac(before, tags, jpeg)
            requireTag(expected.size == after.size && expected.zip(after).all { (a, b) ->
                a.type == b.type && a.data.contentEquals(b.data)
            }, "FLAC metadata or preserved blocks did not verify.")
            verifyVorbisFields(tags, after.comments().tags())
            requireFlacSync(source)
            requireFlacSync(staged)
            requireTag(audioDigest(source).contentEquals(audioDigest(staged)), "FLAC audio bytes changed.")
        }
    }
}

private fun flacMetadata(input: DataInputStream): List<FlacBlock> {
    requireTag(ByteArray(4).also(input::readFully).contentEquals(flacMarker), "Expected native FLAC audio.")
    val blocks = buildList {
        var total = 0L
        do {
            val flags = input.readUnsignedByte()
            val type = flags and 0x7f
            val length = (input.readUnsignedByte() shl 16) or (input.readUnsignedByte() shl 8) or input.readUnsignedByte()
            total += 4L + length
            requireTag(type != 127 && total <= 64L * 1024 * 1024 && size < 65_536)
            requireTag(if (isEmpty()) type == STREAMINFO && length == 34 else type != STREAMINFO)
            add(FlacBlock(type, input.readMetadataBytes(length)))
        } while (flags and 0x80 == 0)
    }
    requireTag(blocks.count { it.type == COMMENT } <= 1)
    return blocks
}

private fun List<FlacBlock>.comments(): VorbisComments =
    firstOrNull { it.type == COMMENT }?.let { VorbisComments.decode(it.data).also { comments ->
        requireTag(comments.suffix.isEmpty())
    } } ?: VorbisComments.empty()

private fun editFlac(before: List<FlacBlock>, tags: TrackMetadata, jpeg: ByteArray?): List<FlacBlock> {
    val newComment = FlacBlock(COMMENT, before.comments().edited(tags).encode())
    val picture = jpeg?.let { FlacBlock(PICTURE, flacFrontPicture(it)) }
    val updated = mutableListOf<FlacBlock>()
    var wroteComment = false
    var wrotePicture = false
    var paddingAt: Int? = null
    for (block in before) when {
        block.type == PADDING -> if (paddingAt == null) { paddingAt = updated.size } else Unit
        block.type == COMMENT -> {
            updated.add(newComment)
            wroteComment = true
        }
        block.type == PICTURE && picture != null && flacPictureType(block.data) == FRONT_COVER -> {
            if (!wrotePicture) updated.add(picture)
            wrotePicture = true
        }
        else -> updated.add(block)
    }
    if (!wroteComment) updated.add(newComment)
    if (picture != null && !wrotePicture) updated.add(picture)
    val remaining = before.sumOf(FlacBlock::size) - updated.sumOf(FlacBlock::size)
    val padSize = if (remaining == 0L || remaining >= 4 && paddingAt != null) remaining else 4096L
    if (padSize > 0) {
        val padding = buildList {
            var left = padSize
            while (left > 0) {
                var size = minOf(left, BLOCK_MAX + 4L)
                if (left - size in 1..3) size -= 4 - (left - size)
                add(FlacBlock(PADDING, ByteArray((size - 4).toInt())))
                left -= size
            }
        }
        updated.addAll(paddingAt ?: updated.size, padding)
    }
    return updated
}

private fun requireFlacSync(input: InputStream) {
    input.mark(4)
    val first = input.read()
    val second = input.read()
    val blockRate = input.read()
    val channels = input.read()
    input.reset()
    requireTag(first == 0xff && second and 0xfe == 0xf8 && blockRate >= 0 && channels >= 0 &&
        blockRate ushr 4 != 0 && blockRate and 15 != 15 && channels ushr 4 <= 10 && channels and 1 == 0,
        "The first FLAC frame header is invalid.")
}

private fun audioDigest(input: InputStream): ByteArray {
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(128 * 1024)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) return digest.digest()
        digest.update(buffer, 0, count)
    }
}

internal fun readFlacYoutubeTags(source: InputStream) = vorbisYoutubeTags(flacMetadata(DataInputStream(source)).comments().entries)

internal fun readFlacChapters(source: InputStream, duration: Long?) =
    parseVorbisChapters(flacMetadata(DataInputStream(source)).comments().entries, duration)
