package app.plait.listen

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LosslessTagsTest {
    @get:Rule val files = TemporaryFolder()
    private val patch = TrackMetadata(title = "Café recording", artist = "Plait artist", album = "Test album",
        albumArtist = "Album artist", genre = "Jazz", year = 2001, track = 3, tracks = 19, disc = 2, discs = 4,
        releaseDate = "2001-08-09T07:00:00Z")
    private val vendor = "Original vendor".toByteArray()
    private val unknown = "rEPLAYGAIN_TRACK_GAIN=-6.70 dB".toByteArray()
    private val streamInfo = ByteArray(34) { (it + 9).toByte() }
    private val audio = byteArrayOf(-1, -8, 0x69, 8, 0, 4, 5) + ByteArray(599) { (it * 13).toByte() }
    private val originalPicture = flacFrontPicture(jpeg(17))
    private val backPicture = originalPicture.copyOf().apply { this[3] = 4 }

    @Test fun flacReusesPaddingAndReplacesOnlyTheFrontCover() {
        val original = flac("padded", comments = true, padding = 5000, pictures = true)
        val output = new("padded-edited.flac")
        val image = jpeg(97)
        val before = original.readBytes()
        prepareFlacCopy(original, output, patch, image)
        val (blocks, frames) = flacParts(output)
        assertEquals(before.size, output.length().toInt())
        assertArrayEquals(streamInfo, blocks.first().second)
        assertTrue(blocks.any { it.first == 2 && it.second.contentEquals("TESTapplication".toByteArray()) })
        val comments = VorbisComments.decode(blocks.single { it.first == 4 }.second)
        assertArrayEquals(vendor, comments.vendor)
        assertTrue(comments.entries.any { it.contentEquals(unknown) })
        assertEquals(patch.copy(releaseDate = "2001-04-17"), comments.tags())
        val pictures = blocks.filter { it.first == 6 }.map { it.second }
        assertEquals(2, pictures.size)
        assertArrayEquals(flacFrontPicture(image), pictures.first())
        assertArrayEquals(backPicture, pictures.last())
        assertArrayEquals(audio, frames)
        assertArrayEquals(before, original.readBytes())
    }

    @Test fun flacCreatesMissingCommentsAndFourKibOfPadding() {
        val original = flac("no-comment", comments = false, padding = 0, pictures = false)
        val output = new("new-comment.flac")
        prepareFlacCopy(original, output, patch, null)
        val (blocks, frames) = flacParts(output)
        assertArrayEquals(streamInfo, blocks.first().second)
        assertEquals(4096, blocks.single { it.first == 1 }.second.size + 4)
        assertEquals(patch.copy(releaseDate = "2001"), output.inputStream().use(::readFlacTags))
        assertArrayEquals(audio, frames)
    }

    @Test fun flacOrphanTotalsAreSkippedAndAudioMismatchFailsVerification() {
        val original = flac("verify", comments = false, padding = 0, pictures = false)
        val output = new("verify-edited.flac")
        val wanted = TrackMetadata(tracks = 9, discs = 1, title = "No number")
        val before = original.readBytes()
        prepareFlacCopy(original, output, wanted, null)
        assertEquals(TrackMetadata(title = "No number"), output.inputStream().use(::readFlacTags))
        output.writeBytes(output.readBytes().apply { this[lastIndex] = 23 })
        assertTrue(assertThrows(IOException::class.java) { verifyFlacCopy(original, output, wanted, null) }
            .message.orEmpty().contains("audio bytes"))
        assertArrayEquals(before, original.readBytes())
    }

    @Test fun invalidFlacFrameSyncIsRefusedWithoutAStagedCopy() {
        val original = flac("bad-sync", comments = false, padding = 0, pictures = false)
        val before = original.readBytes().apply { this[size - audio.size] = 0 }
        original.writeBytes(before)
        val output = new("bad-sync-edited.flac")
        assertTrue(assertThrows(IOException::class.java) { prepareFlacCopy(original, output, patch, null) }
            .message.orEmpty().contains("first FLAC frame"))
        assertFalse(output.exists())
        assertArrayEquals(before, original.readBytes())
    }

    @Test fun vorbisCommentAndSetupShareAPageAndLargeArtworkRenumbersAudioPages() {
        val original = ogg("vorbis.ogg", opus = false)
        val output = new("vorbis-edited.ogg")
        val before = pages(original)
        assertEquals(2, before[1].packets().size)
        val image = jpeg(110_000)
        prepareOggCopy(original, output, patch, image)
        val after = pages(output)
        assertTrue(after.size > before.size)
        assertArrayEquals(before[0].bytes, after[0].bytes)
        assertArrayEquals(before[1].packets().last(), headerPackets(after).last())
        val metadata = VorbisComments.decode(headerPackets(after).first().drop(7).toByteArray())
        assertArrayEquals(vendor, metadata.vendor)
        assertTrue(metadata.entries.any { it.contentEquals(unknown) })
        assertArrayEquals(flacFrontPicture(image), metadata.frontPicture())
        assertTrue(metadata.entries.any { it.contentEquals(pictureComment(backPicture)) })
        assertEquals(2, metadata.entries.count { String(it).startsWith("METADATA_BLOCK_PICTURE=") })
        assertAudioPages(before, after)
        assertEquals(patch.copy(releaseDate = "2001-04-17"), output.inputStream().use(::readOggTags))
    }

    @Test fun largeOpusTagsSpanPagesAndPreserveBinarySuffixAndContinuation() {
        val original = ogg("input.opus", opus = true, largeComment = true)
        val output = new("edited.opus")
        val before = pages(original)
        assertTrue(before[2].flags and 1 != 0)
        prepareOggCopy(original, output, patch, jpeg(145_000))
        val after = pages(output)
        assertTrue(after.size > before.size)
        assertEquals(-1L, after[1].granule)
        assertTrue(after[2].flags and 1 != 0)
        val comments = VorbisComments.decode(headerPackets(after).single().drop(8).toByteArray())
        assertArrayEquals(byteArrayOf(-128, 27, 45), comments.suffix)
        assertTrue(comments.entries.any { it.contentEquals(unknown) })
        assertAudioPages(before, after)
    }

    @Test fun rejectsChainedMultiplexedAndBadCrcOggAndKeepsOriginals() {
        val clean = ogg("valid.opus", opus = true)
        val bytes = clean.readBytes()
        val audioPage = pages(clean).last()
        val corrupt = bytes.copyOf().apply { this[lastIndex] = (last().toInt() xor 42).toByte() }
        val otherSerial = makeOggPage(audioPage.flags, audioPage.granule, 786, audioPage.sequence,
            audioPage.laces, audioPage.body)
        val fixtures = listOf(bytes + bytes, bytes.copyOf(bytes.size - audioPage.bytes.size) + otherSerial, corrupt)
        for ((index, broken) in fixtures.withIndex()) {
            val input = new("bad-$index.ogg").apply { writeBytes(broken) }
            val output = new("bad-$index-edited.ogg")
            val error = assertThrows(IOException::class.java) { prepareOggCopy(input, output, patch, null) }
            assertTrue(error.message.orEmpty().contains(if (index == 2) "CRC" else "chained or multiplexed"))
            assertFalse(output.exists())
            assertArrayEquals(broken, input.readBytes())
        }
    }

    @Test fun validCrcsDoNotMaskAlteredAudioOrGranules() {
        val original = ogg("verify.ogg", opus = false)
        val output = new("edited.ogg")
        val before = original.readBytes()
        prepareOggCopy(original, output, patch, null)
        val parts = pages(output)
        val final = parts.last()
        fun rewrite(lastPage: ByteArray) {
            output.outputStream().use { stream ->
                parts.dropLast(1).forEach { stream.write(it.bytes) }
                stream.write(lastPage)
            }
        }
        rewrite(makeOggPage(final.flags, final.granule, final.serial, final.sequence, final.laces,
            final.body.copyOf().apply { this[0] = (this[0].toInt() xor 9).toByte() }))
        assertTrue(assertThrows(IOException::class.java) { verifyOggCopy(original, output, patch, null) }
            .message.orEmpty().contains("audio packets"))
        rewrite(makeOggPage(final.flags, final.granule + 1, final.serial, final.sequence, final.laces, final.body))
        assertTrue(assertThrows(IOException::class.java) { verifyOggCopy(original, output, patch, null) }
            .message.orEmpty().contains("granules"))
        assertArrayEquals(before, original.readBytes())
    }

    @Test fun ffmpegNativeFlacTagsAndDecodedAudioRoundTrip() = ffmpegRoundTrip("flac", "flac", "flac", AudioTagFormat.Flac)
    @Test fun ffmpegVorbisTagsAndDecodedAudioRoundTrip() = ffmpegRoundTrip("ogg", "libvorbis", "vorbis", AudioTagFormat.VorbisOrOpus)
    @Test fun ffmpegOpusTagsAndDecodedAudioRoundTrip() = ffmpegRoundTrip("opus", "libopus", "opus", AudioTagFormat.VorbisOrOpus)

    private fun ffmpegRoundTrip(extension: String, encoder: String, codec: String, format: AudioTagFormat) {
        assumeTrue("ffmpeg and ffprobe are required for the integration fixture",
            hasCommand("ffmpeg") && hasCommand("ffprobe"))
        val input = new("real.$extension")
        val output = new("real-edited.$extension")
        command("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=1",
            "-metadata", "DESCRIPTION=keep this", "-c:a", encoder, input.path)
        val source = input.readBytes()
        val md5 = decodedMd5(input)
        val cover = java.io.ByteArrayOutputStream().use { buffer ->
            val image = java.awt.image.BufferedImage(600, 600, java.awt.image.BufferedImage.TYPE_INT_RGB)
            assertTrue(javax.imageio.ImageIO.write(image, "jpeg", buffer))
            buffer.toByteArray()
        }
        // The Vorbis comment fields do not include Apple advisory.
        assertEquals(patch, format.stage(input, output, patch.copy(explicit = true), cover))
        assertEquals(format, AudioTagFormat.forPath(output.path))
        assertEquals(md5, decodedMd5(output))
        val info = JSONObject(command("ffprobe", "-v", "error", "-show_streams", "-show_format", "-of", "json", output.path))
        val stream = info.getJSONArray("streams").getJSONObject(0)
        assertEquals(codec, stream.getString("codec_name"))
        val coverStream = info.getJSONArray("streams").getJSONObject(1)
        assertEquals(1, coverStream.getJSONObject("disposition").getInt("attached_pic"))
        assertEquals(600, coverStream.getInt("width"))
        assertEquals(600, coverStream.getInt("height"))
        val tags = buildMap {
            listOf(info.getJSONObject("format"), stream).mapNotNull { it.optJSONObject("tags") }.forEach { sourceTags ->
                sourceTags.keys().forEach { put(it.lowercase(), sourceTags.getString(it)) }
            }
        }
        assertEquals(patch.title, tags["title"])
        assertEquals(patch.artist, tags["artist"])
        assertEquals(patch.album, tags["album"])
        assertEquals(patch.genre, tags["genre"])
        assertEquals("2001", tags["date"])
        assertEquals("keep this", tags["description"] ?: tags["comment"])
        assertArrayEquals(source, input.readBytes())
    }

    private fun assertAudioPages(before: List<TestPage>, after: List<TestPage>) {
        assertEquals(after.indices.toList(), after.map { it.sequence })
        before.takeLast(2).zip(after.takeLast(2)).forEach { (a, b) ->
            assertEquals(a.serial, b.serial)
            assertEquals(a.flags, b.flags)
            assertEquals(a.granule, b.granule)
            assertArrayEquals(a.laces, b.laces)
            assertArrayEquals(a.body, b.body)
        }
    }

    private fun headerPackets(pages: List<TestPage>): List<ByteArray> {
        val packets = mutableListOf<ByteArray>()
        val temp = java.io.ByteArrayOutputStream()
        for (page in pages.drop(1).dropLast(2)) {
            var at = 0
            for (lace in page.laces) {
                val size = lace.toInt() and 255
                temp.write(page.body, at, size)
                at += size
                if (size < 255) {
                    packets += temp.toByteArray()
                    temp.reset()
                }
            }
        }
        return packets
    }

    @Test(timeout = 90_000) fun seededLosslessReadsAndWrites() {
        val inputs = listOf(flac("mutant.flac", true, 64, true), ogg("mutant.ogg", false), ogg("mutant.opus", true))
        for ((index, input) in inputs.withIndex()) {
            val output = new("staged-${input.name}")
            val tags = TrackMetadata(title = "New")
            seededMutations(750 + index, input.readBytes()) { bytes ->
                input.writeBytes(bytes)
                if (index == 0) {
                    refuseInvalidInput { readFlacTags(bytes.inputStream()) }
                    refuseInvalidInput { prepareFlacCopy(input, output, tags, null) }
                } else {
                    refuseInvalidInput { readOggTags(bytes.inputStream()) }
                    refuseInvalidInput { prepareOggCopy(input, output, tags, null) }
                }
                org.junit.Assert.assertArrayEquals(bytes, input.readBytes())
            }
        }
    }

    private fun ogg(name: String, opus: Boolean, largeComment: Boolean = false): File {
        val id = if (opus) "OpusHead".toByteArray() + ByteArray(11) else byteArrayOf(1) + "vorbis".toByteArray() + ByteArray(23)
        val comment = VorbisComments(vendor,
            listOf("TITLE=Old".toByteArray(), "DATE=2001-04-17".toByteArray(), unknown,
                pictureComment(originalPicture), pictureComment(backPicture)) +
                if (largeComment) listOf(("LONG=" + "a".repeat(75_000)).toByteArray()) else emptyList(),
            if (opus) byteArrayOf(-128, 27, 45) else byteArrayOf(1),
        ).encode()
        val packet = (if (opus) "OpusTags".toByteArray() else byteArrayOf(3) + "vorbis".toByteArray()) + comment
        val setup = if (opus) byteArrayOf() else byteArrayOf(5) + "vorbis".toByteArray() + ByteArray(59) { it.toByte() }
        val serial = 821
        var seq = 0
        fun page(flags: Int, granule: Long, laces: ByteArray, body: ByteArray) =
            makeOggPage(flags, granule, serial, seq++, laces, body)
        val result = java.io.ByteArrayOutputStream()
        result.write(page(2, 0, lacing(id.size), id))
        if (largeComment) {
            result.write(page(0, -1, ByteArray(255) { -1 }, packet.copyOf(65_025)))
            result.write(page(1, 0, lacing(packet.size - 65_025), packet.copyOfRange(65_025, packet.size)))
        } else result.write(page(0, 0, lacing(packet.size) + if (opus) byteArrayOf() else lacing(setup.size), packet + setup))
        result.write(page(0, -1, byteArrayOf(-1), ByteArray(255) { it.toByte() }))
        result.write(page(5, 1024, byteArrayOf(12, 3), ByteArray(15) { (it + 1).toByte() }))
        return new(name).apply { writeBytes(result.toByteArray()) }
    }

    private fun lacing(size: Int) = ByteArray(size / 255) { -1 } + (size % 255).toByte()
    private fun pictureComment(bytes: ByteArray) =
        ("METADATA_BLOCK_PICTURE=" + Base64.getEncoder().encodeToString(bytes)).toByteArray()
    private fun jpeg(size: Int) = ByteArray(size) { (it * 17).toByte() }.apply {
        this[0] = -1
        this[1] = -40
        this[lastIndex - 1] = -1
        this[lastIndex] = -39
    }

    private fun flac(name: String, comments: Boolean, padding: Int, pictures: Boolean): File {
        val blocks = buildList {
            add(0 to streamInfo)
            add(2 to "TESTapplication".toByteArray())
            if (comments) add(4 to VorbisComments(vendor,
                listOf("TITLE=Old title".toByteArray(), "DATE=2001-04-17".toByteArray(), unknown)).encode())
            if (padding > 0) add(1 to ByteArray(padding))
            if (pictures) {
                add(6 to originalPicture)
                add(6 to backPicture)
            }
        }
        val data = java.io.ByteArrayOutputStream()
        data.write("fLaC".toByteArray())
        blocks.forEachIndexed { index, (type, body) ->
            data.write(type or if (index == blocks.lastIndex) 0x80 else 0)
            data.write(body.size ushr 16)
            data.write(body.size ushr 8)
            data.write(body.size)
            data.write(body)
        }
        data.write(audio)
        return new("$name.flac").apply { writeBytes(data.toByteArray()) }
    }

    private fun flacParts(file: File): Pair<List<Pair<Int, ByteArray>>, ByteArray> {
        val bytes = ByteBuffer.wrap(file.readBytes())
        bytes.position(4)
        val blocks = buildList {
            do {
                val flags = bytes.get().toInt() and 255
                val size = (bytes.get().toInt() and 255 shl 16) or
                    (bytes.get().toInt() and 255 shl 8) or (bytes.get().toInt() and 255)
                add((flags and 127) to ByteArray(size).also(bytes::get))
            } while (flags and 128 == 0)
        }
        return blocks to ByteArray(bytes.remaining()).also(bytes::get)
    }

    private data class TestPage(val bytes: ByteArray, val laces: ByteArray, val body: ByteArray) {
        private val header get() = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val sequence get() = header.getInt(18)
        val serial get() = header.getInt(14)
        val granule get() = header.getLong(6)
        val flags get() = bytes[5].toInt() and 255
        fun packets(): List<ByteArray> = buildList {
            var start = 0
            var at = 0
            laces.forEach { lace ->
                val size = lace.toInt() and 255
                at += size
                if (size < 255) {
                    add(body.copyOfRange(start, at))
                    start = at
                }
            }
        }
    }

    private fun pages(file: File): List<TestPage> {
        val bytes = file.readBytes()
        return buildList {
            var at = 0
            while (at < bytes.size) {
                val headerEnd = at + 27
                val bodyStart = headerEnd + (bytes[at + 26].toInt() and 255)
                val laces = bytes.copyOfRange(headerEnd, bodyStart)
                val end = bodyStart + laces.sumOf { it.toInt() and 255 }
                val page = bytes.copyOfRange(at, end)
                val stored = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN).getInt(22)
                var crc = 0
                page.forEachIndexed { index, byte ->
                    if (index !in 22..25) crc = crc xor ((byte.toInt() and 255) shl 24)
                    repeat(8) { crc = (crc shl 1) xor if (crc < 0) 0x04c11db7 else 0 }
                }
                assertEquals(stored, crc)
                add(TestPage(page, laces, bytes.copyOfRange(bodyStart, end)))
                at = end
            }
        }
    }

    private fun new(name: String) = File(files.root, name)
    private fun decodedMd5(file: File) = command("ffmpeg", "-v", "error", "-i", file.path, "-map", "0:a:0", "-f", "md5", "-")
    private fun hasCommand(name: String) = runCatching { command(name, "-version") }.isSuccess
    private fun command(vararg arguments: String): String {
        val log = new("process.log")
        val process = ProcessBuilder(*arguments).redirectErrorStream(true).redirectOutput(log).start()
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            fail("Timed out: ${arguments.first()}")
        }
        return log.readText().trim().also { assertEquals(it, 0, process.exitValue()) }
    }
}
