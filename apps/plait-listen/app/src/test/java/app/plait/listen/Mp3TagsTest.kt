package app.plait.listen

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.zip.CRC32
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Mp3TagsTest {
    @get:Rule val temp = TemporaryFolder()

    // MPEG-1 Layer III, 128 kbps at 44.1 kHz, no padding: 417 bytes per frame.
    private val audio = ByteArray(417 * 5) { (it * 31 + 7).toByte() }.apply {
        repeat(5) { byteArrayOf(0xFF.toByte(), 0xFB.toByte(), 0x90.toByte(), 0x00).copyInto(this, it * 417) }
    }

    @Test(timeout = 60_000) fun seededId3ReadsAndWrites() {
        val original = File(temp.root, "mutant.mp3")
        val output = File(temp.root, "staged.mp3")
        val id3v1 = "TAG".toByteArray() + ByteArray(125)
        for (version in 3..4) {
            val fixture = tag(version, frame(version, "TIT2", text("Old")) + ByteArray(120)) + audio + id3v1
            seededMutations(930 + version, fixture) { bytes ->
                original.writeBytes(bytes)
                refuseInvalidInput { readMp3Details(original) }
                refuseInvalidInput { readMp3Details(bytes.inputStream()) }
                refuseInvalidInput { readId3Chapters(bytes.inputStream(), null) }
                refuseInvalidInput { prepareMp3Copy(original, output, Mp3Details(TrackMetadata(title = "New"), null)) }
                assertArrayEquals(bytes, original.readBytes())
            }
        }
    }

    @Test fun bothVersionsReusePaddingAndRetainUnknownFrames() {
        for (version in listOf(3, 4)) {
            val unknown = frame(version, "XZZZ", byteArrayOf(7, 11, 37, 42), flags = if (version == 3) 0x8000 else 0x4000)
            val header = tag(version, frame(version, "TIT2", text("Old")) + unknown + ByteArray(180))
            val result = write("fits-v$version", header + audio, TrackMetadata(title = "Café"))
            assertEquals(version, result.second.version)
            assertEquals(header.size.toLong(), result.second.audioOffset)
            assertEquals("Café", readMp3Details(result.first).tags.title)
            assertTrue(result.first.readBytes().containsBytes(unknown))
            assertAudio(result)
        }
    }

    @Test fun growsBothVersionsByWritingTwoKilobytesOfPadding() {
        for (version in listOf(3, 4)) {
            val old = tag(version, frame(version, "TIT2", text("Old")) + ByteArray(3))
            val title = "A title with more room"
            val result = write("grow-v$version", old + audio, TrackMetadata(title = title))
            val payload = 1 + title.length
            val encodedSize = if (version == 4) payload else 1 + title.toByteArray(Charsets.UTF_16).size
            assertEquals(10L + 10 + encodedSize + 2_048, result.second.audioOffset)
            assertEquals(title, readMp3Details(result.first).tags.title)
            assertAudio(result)
        }
    }

    @Test fun handlesGlobalV23AndFrameLevelV24Unsynchronisation() {
        val binary = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0xFF.toByte(), 0, 9)
        val v3 = tag(3, stuff(frame(3, "PRIV", binary) + frame(3, "TIT2", text("Before")) + ByteArray(120)), flags = 0x80)
        val rawFrame = frame(4, "PRIV", stuff(binary), flags = 0x02)
        val v4 = tag(4, rawFrame + frame(4, "TIT2", text("Before")) + ByteArray(120))
        for ((version, prefix) in listOf(3 to v3, 4 to v4)) {
            val result = write("unsync-v$version", prefix + audio, TrackMetadata(title = "After"))
            assertEquals(prefix.size.toLong(), result.second.audioOffset)
            assertEquals("After", readMp3Details(result.first).tags.title)
            assertTrue(result.first.readBytes().containsBytes(if (version == 3) stuff(binary) else rawFrame))
            assertAudio(result)
        }
    }

    @Test fun v24WholeTagUnsyncKeepsUnknownFrameDataAndNewArtworkReadable() {
        val binary = byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 3, 4)
        val preserved = frame(4, "PRIV", stuff(binary))
        val prefix = tag(4, preserved + ByteArray(128), flags = 0x80)
        val image = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2)
        val result = write("v24-unsync-art", prefix + audio, TrackMetadata(title = "New"), image)
        assertTrue(result.first.readBytes().containsBytes(preserved))
        assertArrayEquals(image, readMp3Details(result.first).cover)
        assertAudio(result)
    }

    @Test fun recalculatesExtendedHeaderChecksumsInBothVersions() {
        val pad = ByteArray(96)
        for (version in listOf(3, 4)) {
            val frames = frame(version, "TIT2", text("Old")) + frame(version, "PRIV", byteArrayOf(0x12, 0x34))
            val checksum = CRC32().apply { update(if (version == 3) frames else frames + pad) }.value
            val extended = if (version == 3) int(10) + byteArrayOf(0x80.toByte(), 0) + int(pad.size) + int(checksum.toInt())
            else sync(12, 4) + byteArrayOf(1, 0x20, 5) + sync(checksum, 5)
            val prefix = tag(version, extended + frames + pad, flags = 0x40)
            val result = write("extended-v$version", prefix + audio, TrackMetadata(title = "Changed title"))
            assertEquals(prefix.size.toLong(), result.second.audioOffset)
            assertEquals(0x40, result.first.readBytes()[5].toInt() and 0x40)
            assertEquals("Changed title", readMp3Details(result.first).tags.title)
            assertAudio(result)
        }
    }

    @Test fun leadingV24FooterIsValidatedAndGrowthUsesLegalPadding() {
        val prefix = tag(4, frame(4, "TIT2", text("Old")), flags = 0x10)
        val fits = write("footer-fits", prefix + audio, TrackMetadata(title = "New"))
        assertEquals(prefix.size.toLong(), fits.second.audioOffset)
        assertEquals("3DI", String(fits.first.readBytes(), prefix.size - 10, 3))
        val grows = write("footer-grows", prefix + audio, TrackMetadata(title = "Something longer"))
        assertEquals(0, grows.first.readBytes()[5].toInt() and 0x10)
        assertAudio(fits)
        assertAudio(grows)
    }

    @Test fun replacesOnlyFrontCoverAndRoundTripsOtherSelectedFields() {
        val oldCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val pictureBytes = java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB)
        val newCover = java.io.ByteArrayOutputStream().use {
            assertTrue(javax.imageio.ImageIO.write(pictureBytes, "jpeg", it))
            it.toByteArray()
        }
        fun picture(type: Int, image: ByteArray) = frame(4, "APIC", byteArrayOf(0) +
            "image/jpeg\u0000".toByteArray() + byteArrayOf(type.toByte(), 0) + image)
        val back = picture(4, oldCover)
        val prefix = tag(4, picture(3, oldCover) + back + frame(4, "TRCK", text("4/12")) +
            frame(4, "TXXX", text("OTHER_TOOL\u0000keep me")) + ByteArray(256))
        val result = write("art", prefix + audio, TrackMetadata(title = "Song", artist = "Artist", album = "Album",
            albumArtist = "Band", genre = "Alternative", year = 1994, tracks = 16, disc = 2, discs = 3, explicit = true), newCover)
        val read = readMp3Details(result.first)
        assertArrayEquals(newCover, read.cover)
        assertTrue(result.first.readBytes().containsBytes(back))
        assertTrue(result.first.readBytes().containsBytes("OTHER_TOOL\u0000keep me".toByteArray()))
        assertEquals(4, read.tags.track)
        assertEquals(16, read.tags.tracks)
        assertEquals(2, read.tags.disc)
        assertEquals(3, read.tags.discs)
        assertEquals(true, read.tags.explicit)
        assertEquals("Band", read.tags.albumArtist)
        assertAudio(result)
    }

    @Test fun createsAValidV23TagForAnUntaggedMp3() {
        val result = write("untagged", audio, TrackMetadata(title = "First tag"))
        assertEquals(3, result.second.version)
        assertEquals("First tag", readMp3Details(result.first).tags.title)
        assertFalse(result.first.readBytes().takeLast(128).toByteArray().takesTag())
        assertAudio(result)
    }

    @Test fun existingId3v1IsUpdatedWithinItsLimitsAndCommentIsPreserved() {
        val v1 = ByteArray(128).apply {
            "TAG".toByteArray().copyInto(this)
            "A comment".toByteArray().copyInto(this, 97)
            this[126] = 2
            this[127] = 17
        }
        val longTitle = "123456789012345678901234567890 extra"
        val result = write("legacy", audio + v1, TrackMetadata(title = longTitle, artist = "Artiste", album = "LP",
            year = 2001, track = 10, genre = "Jazz"))
        val tail = result.first.readBytes().takeLast(128).toByteArray()
        assertTrue(tail.takesTag())
        assertEquals(longTitle.take(30), String(tail, 3, 30))
        assertEquals("A comment", String(tail, 97, 9))
        assertEquals(10, tail[126].toInt())
        assertEquals(8, tail[127].toInt())
        assertAudio(result, trailing = 128)
    }

    @Test fun truncatedCorruptAndInvalidMpegFilesAreRefused() {
        val valid = frame(4, "TIT2", text("Old"))
        val cases = listOf(
            tag(4, valid).copyOf(12),
            tag(4, valid.copyOf().apply { this[4] = 0x80.toByte() }) + audio,
            tag(3, byteArrayOf(1, 2, 3, 4), flags = 0x40) + audio,
            tag(4, valid, flags = 0x10).apply { this[lastIndex] = 0 } + audio,
            tag(3, valid) + ByteArray(500),
        )
        for ((index, bytes) in cases.withIndex()) {
            val original = temp.newFile("bad-$index.mp3").apply { writeBytes(bytes) }
            val stage = temp.newFile("bad-$index-stage.mp3")
            assertThrows(IOException::class.java) { prepareMp3Copy(original, stage, Mp3Details(TrackMetadata(title = "New"))) }
            assertArrayEquals(bytes, original.readBytes())
            assertEquals(0L, stage.length())
        }
    }

    @Test fun failedReadBackOrChangedAudioLeavesTheOriginalUntouched() {
        val bytes = tag(4, frame(4, "TIT2", text("Old")) + ByteArray(128)) + audio
        val original = temp.newFile("original.mp3").apply { writeBytes(bytes) }
        val staged = temp.newFile("verified.mp3")
        val patch = Mp3Details(TrackMetadata(title = "New"))
        val written = prepareMp3Copy(original, staged, patch)
        assertThrows(IOException::class.java) { verifyMp3Copy(original, staged, Mp3Details(TrackMetadata(title = "Wrong"))) }
        java.io.RandomAccessFile(staged, "rw").use {
            it.seek(written.audioOffset + 10)
            it.write(0)
        }
        assertThrows(IOException::class.java) { verifyMp3Copy(original, staged, patch) }
        assertArrayEquals(bytes, original.readBytes())
    }

    @Test fun advisoryCodesAndOrphanNumbersRoundTrip() {
        val values = listOf("explicit" to 1, "cleaned" to 2, "notExplicit" to 0)
        for ((label, code) in values) {
            assertEquals(code, appleAdvisory(label))
            val old = tag(4, frame(4, "TXXX", text("ITUNESADVISORY\u00002")) + ByteArray(256))
            val output = write("advisory-$code", old + audio, TrackMetadata(explicit = code == 1, advisory = code,
                tracks = 7, discs = 1))
            val parsed = readMp3Details(output.first).tags
            assertEquals(code, parsed.itunesAdvisory)
            assertNull(parsed.track)
            assertNull(parsed.tracks)
            assertNull(parsed.disc)
            assertNull(parsed.discs)
            assertFalse(output.first.readBytes().containsBytes("TRCK".toByteArray()))
            assertFalse(output.first.readBytes().containsBytes("TPOS".toByteArray()))
        }
    }

    @Test fun fileDateSurvivesOnlyWhenItsYearMatchesInBothId3Versions() {
        for (version in listOf(3, 4)) {
            val full = if (version == 3) frame(3, "TYER", text("1997")) + frame(3, "TDAT", text("2105")) +
                frame(3, "TIME", text("0715"))
            else frame(4, "TDRC", text("1997-05-21T07:15:00"))
            val original = tag(version, full + ByteArray(100)) + audio
            val kept = write("same-year-$version", original, TrackMetadata(year = 1997, releaseDate = "1997-01-01"))
            assertTrue(kept.first.readBytes().containsBytes(full))
            val changed = write("change-year-$version", original, TrackMetadata(year = 2001, releaseDate = "2001-02-02"))
            val actual = readMp3Details(changed.first).tags
            assertEquals(2001, actual.year)
            assertNull(actual.releaseDate)
            assertFalse(changed.first.readBytes().containsBytes("TDAT".toByteArray()))
            assertFalse(changed.first.readBytes().containsBytes("TIME".toByteArray()))
            assertAudio(changed)
        }
    }

    private fun write(name: String, input: ByteArray, tags: TrackMetadata, art: ByteArray? = null): Pair<File, Mp3WriteResult> {
        val original = temp.newFile("$name.mp3").apply { writeBytes(input) }
        val edited = temp.newFile("$name-stage.mp3")
        val result = prepareMp3Copy(original, edited, Mp3Details(tags, art))
        assertArrayEquals(input, original.readBytes())
        return edited to result
    }

    private fun assertAudio(result: Pair<File, Mp3WriteResult>, trailing: Int = 0) {
        val (file, report) = result
        val bytes = file.readBytes()
        assertArrayEquals(audio, bytes.copyOfRange(report.audioOffset.toInt(), bytes.size - trailing))
        assertEquals(MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) }, report.audioHash)
    }

    private fun text(value: String) = byteArrayOf(0) + value.toByteArray(Charsets.ISO_8859_1)
    private fun ByteArray.takesTag() = String(this, 0, 3) == "TAG"
    private fun ByteArray.containsBytes(probe: ByteArray) = (0..size - probe.size).any { offset ->
        probe.indices.all { this[offset + it] == probe[it] }
    }
    private fun frame(version: Int, id: String, data: ByteArray, flags: Int = 0) = id.toByteArray() +
        (if (version == 3) int(data.size) else sync(data.size.toLong(), 4)) +
        byteArrayOf((flags ushr 8).toByte(), flags.toByte()) + data
    private fun tag(version: Int, data: ByteArray, flags: Int = 0): ByteArray {
        val header = "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, flags.toByte()) + sync(data.size.toLong(), 4)
        return header + data + if (flags and 0x10 != 0) "3DI".toByteArray() + header.copyOfRange(3, 10) else ByteArray(0)
    }
    private fun int(value: Int) = ByteBuffer.allocate(4).putInt(value).array()
    private fun sync(value: Long, width: Int) = ByteArray(width) { i -> ((value shr (7 * (width - i - 1))) and 0x7F).toByte() }
    private fun stuff(bytes: ByteArray) = buildList<Byte> {
        bytes.forEachIndexed { i, byte ->
            add(byte)
            val next = bytes.getOrNull(i + 1)?.toInt()?.and(255)
            if (byte.toInt() and 255 == 255 && (next == null || next == 0 || next >= 224)) add(0)
        }
    }.toByteArray()
}
