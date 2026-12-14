package app.plait.listen

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Mp4TagsTest {
    @get:Rule val files = TemporaryFolder()

    private val audio = byteArrayOf(3, 9, 13, 7)
    private val cover = byteArrayOf(-1, -40, 4, 2, -1, -39)
    private val opening = "Préface"
    private val finalChapter = "Fin"
    private val tags = Mp4FileDetails(TrackMetadata(
        title = "The replacement title", artist = "New author", album = "Book series", albumArtist = "Publisher",
        genre = "Fiction", year = 2001, releaseDate = "2001-03-08", track = 2, tracks = 10,
        disc = 1, discs = 3, explicit = true,
    ), cover)

    @Test fun moovFirstReusesPaddingInEachSupportedPosition() {
        for (where in listOf("meta", "udta", "moov", "top")) {
            val source = fixture("$where.m4b", first = true, padding = where, nero = true, quickTime = true)
            val staged = files.newFile("$where-edited.m4b")
            val before = source.readBytes()
            prepareMp4Copy(source, staged, tags)
            val after = staged.readBytes()
            assertEquals(where, before.size, after.size)
            assertEquals(where, find(before, "mdat"), find(after, "mdat"))
            assertEquals(where, find(before, "stco").let { ByteBuffer.wrap(before).getInt(it + 12) },
                find(after, "stco").let { ByteBuffer.wrap(after).getInt(it + 12) })
            assertTags(staged)
            assertTrue(find(after, "gnre") < 0)
            preserved(before, after)
            assertEquals(chapters(source), chapters(staged))
            assertEquals(listOf(ChapterMark(0, opening), ChapterMark(1500, finalChapter)), chapters(staged).first)
            assertEquals(listOf(ChapterMark(0, opening), ChapterMark(1250, finalChapter)), chapters(staged).second)
            assertArrayEquals(before, source.readBytes())
        }
    }

    @Test fun moovFirstRebuildMovesEveryTracksOffsetsAndKeepsOldCo64() {
        for (wide in listOf(false, true)) {
            val source = fixture("head-$wide.m4b", first = true, wide = wide, quickTime = true)
            val staged = files.newFile("head-$wide-edited.m4b")
            val before = source.readBytes()
            prepareMp4Copy(source, staged, tags)
            val after = staged.readBytes()
            val delta = find(after, "mdat") - find(before, "mdat")
            assertTrue(delta > 4096)
            val key = if (wide) "co64" else "stco"
            var oldAt = -1
            var newAt = -1
            repeat(2) {
                oldAt = find(before, key, oldAt + 1)
                newAt = find(after, key, newAt + 1)
                fun getOffset(bytes: ByteArray, at: Int) = ByteBuffer.wrap(bytes).let { offset ->
                    if (wide) offset.getLong(at + 12) else offset.getInt(at + 12).toLong()
                }
                assertEquals(getOffset(before, oldAt) + delta, getOffset(after, newAt))
            }
            assertEquals(4096, ByteBuffer.wrap(after).getInt(find(after, "free") - 4))
            assertEquals(chapters(source), chapters(staged))
            assertTags(staged)
            preserved(before, after)
        }
    }

    @Test fun moovLastRebuildPreservesTheEntirePrefixAndNeroChapters() {
        val source = fixture("tail.m4b", first = false, nero = true)
        val staged = files.newFile("tail-edited.m4b")
        val before = source.readBytes()
        prepareMp4Copy(source, staged, tags)
        val after = staged.readBytes()
        val movie = find(before, "moov") - 4
        assertArrayEquals(before.copyOf(movie), after.copyOf(movie))
        assertEquals(ByteBuffer.wrap(before).getInt(find(before, "stco") + 12),
            ByteBuffer.wrap(after).getInt(find(after, "stco") + 12))
        assertEquals(chapters(source), chapters(staged))
        assertEquals(2, chapters(staged).first.size)
        assertTrue(chapters(staged).second.isEmpty())
        assertTags(staged)
    }

    @Test fun aSmallerIlstGrowsAnAdjacentSkipBoxWithoutMovingAudio() {
        val source = fixture("shrink.m4b", first = true, padding = "meta")
        val staged = files.newFile("short.m4b")
        val before = source.readBytes()
        prepareMp4Copy(source, staged, Mp4FileDetails(TrackMetadata(title = "X"), null))
        val after = staged.readBytes()
        assertEquals(before.size, after.size)
        assertEquals(find(before, "mdat"), find(after, "mdat"))
        val oldSkip = ByteBuffer.wrap(before).getInt(find(before, "skip") - 4)
        val newSkip = ByteBuffer.wrap(after).getInt(find(after, "skip") - 4)
        assertTrue(newSkip > oldSkip)
        assertEquals("X", readMp4FileDetails(staged).tags.title)
    }

    @Test fun createsAnItunesContainerAndLeavesASeparateMdtaContainerAlone() {
        val metadata = box("udta", box("meta", ints(0),
            handler("mdta"), box("keys", ints(0, 0)), box("ilst", box("zzzz", byteArrayOf(5, 6)))))
        val source = fixture("new-meta.m4a", first = false, userData = metadata)
        val staged = files.newFile("new-meta-edited.m4a")
        prepareMp4Copy(source, staged, tags)
        assertTags(staged)
        val saved = staged.readBytes()
        val mdta = find(saved, "mdta")
        val old = find(metadata, "mdta")
        assertArrayEquals(metadata.copyOfRange(old, metadata.size),
            saved.copyOfRange(mdta, mdta + metadata.size - old))
    }

    @Test fun largeDeltaPromotesStcoAndUsesTheDeltaIncludingTheWiderTable() {
        val nearLimit = 0xffff_ffffL - 2
        val source = files.newFile("sparse-original.m4a")
        val verified = files.newFile("sparse-candidate.m4a")
        val patch = Mp4FileDetails(TrackMetadata(title = "Expanded title"), null)
        val oldMovie = movie(nearLimit, false, userData = box("udta", box("meta", ints(0),
            box("ilst", text("©nam", "Old")))))
        fun newMovie(offset: Long) = movie(offset, true, userData = box("udta", box("meta", ints(0),
            box("ilst", text("©nam", "Expanded title")), box("free", ByteArray(4088)))))
        val delta = newMovie(0).size - oldMovie.size
        val relocated = nearLimit + delta
        assertTrue(relocated > 0xffff_ffffL)
        fun writeSparse(file: File, movie: ByteArray, offset: Long) {
            RandomAccessFile(file, "rw").use { output ->
                output.write(movie)
                output.writeInt(1)
                output.writeBytes("mdat")
                output.writeLong(nearLimit + audio.size - oldMovie.size)
                output.seek(offset)
                output.write(audio)
            }
        }
        writeSparse(source, oldMovie, nearLimit)
        writeSparse(verified, newMovie(relocated), relocated)
        verifyMp4Copy(source, verified, patch)
        assertEquals("Expanded title", readMp4FileDetails(verified).tags.title)
    }

    @Test fun truncatedAndFragmentedFilesAreRefusedBeforeCopyBack() {
        val source = fixture("working.m4a", first = false)
        val good = source.readBytes()
        for ((index, broken) in listOf(
            good.copyOf(good.size - 10),
            good + box("moof"),
            box("moov", box("mvex")) + box("mdat", audio),
        ).withIndex()) {
            val input = files.newFile("bad-$index.m4a").apply { writeBytes(broken) }
            val staged = File(files.root, "bad-$index-candidate.m4a")
            val failure = assertThrows(IOException::class.java) { prepareMp4Copy(input, staged, tags) }
            if (index > 0) assertTrue(failure.message.orEmpty().contains("fragmented"))
            assertFalse(staged.exists())
            assertArrayEquals(broken, input.readBytes())
        }
    }

    @Test fun changedSampleAndChangedUnknownAtomFailVerificationWithoutTouchingOriginal() {
        val source = fixture("original.m4b", first = true, quickTime = true)
        val staged = files.newFile("candidate.m4b")
        val original = source.readBytes()
        prepareMp4Copy(source, staged, tags)
        val verified = staged.readBytes()
        val damagedSample = verified.copyOf().apply { this[find(this, "mdat") + 4] = 42 }
        staged.writeBytes(damagedSample)
        val failure = assertThrows(IOException::class.java) { verifyMp4Copy(source, staged, tags) }
        assertTrue(failure.message.orEmpty().contains("sample data"))
        val damagedAtom = verified.copyOf().apply { this[find(this, "©wrt") + 20] = 42 }
        staged.writeBytes(damagedAtom)
        assertThrows(IOException::class.java) { verifyMp4Copy(source, staged, tags) }
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun failedStagingVerificationDeletesCandidateAndLeavesOriginalAlone() {
        val source = fixture("broken-sample.m4b", first = false)
        val original = source.readBytes().apply {
            ByteBuffer.wrap(this).putInt(find(this, "stco") + 12, size + 30)
        }
        source.writeBytes(original)
        val staged = File(files.root, "broken-verified.m4b")
        assertThrows(IOException::class.java) { prepareMp4Copy(source, staged, tags) }
        assertFalse(staged.exists())
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun ffmpegAudiobookKeepsFfprobeChaptersAndDecodedAudioMd5() {
        assumeTrue("ffmpeg and ffprobe are required for this integration fixture",
            hasCommand("ffmpeg") && hasCommand("ffprobe"))
        val chapters = files.newFile("chapters.ffmeta")
        chapters.writeText("""
            ;FFMETADATA1
            [CHAPTER]
            TIMEBASE=1/1000
            START=0
            END=800
            title=Opening
            [CHAPTER]
            TIMEBASE=1/1000
            START=800
            END=2000
            title=Second chapter
        """.trimIndent())
        val source = File(files.root, "ffmpeg.m4b")
        val staged = File(files.root, "ffmpeg-edited.m4b")
        command("ffmpeg", "-v", "error", "-f", "lavfi", "-i", "sine=frequency=440:duration=2",
            "-f", "ffmetadata", "-i", chapters.path, "-map_chapters", "1", "-c:a", "aac",
            "-movflags", "+faststart", source.path)
        val originalChapters = command("ffprobe", "-v", "error", "-show_chapters", "-of", "json", source.path)
        val originalMd5 = decodedMd5(source)
        assertTrue(originalChapters.contains("Second chapter"))
        assertTrue(originalMd5.startsWith("MD5="))
        assertEquals(2, chapters(source).first.size)
        assertEquals(2, chapters(source).second.size)
        prepareMp4Copy(source, staged, Mp4FileDetails(tags.tags, null))
        assertEquals(originalChapters, command("ffprobe", "-v", "error", "-show_chapters", "-of", "json", staged.path))
        assertEquals(originalMd5, decodedMd5(staged))
        assertEquals(chapters(source), chapters(staged))
        assertEquals(tags.tags.copy(releaseDate = "2001"), readMp4FileDetails(staged).tags)
    }

    @Test fun mapsAllAdvisoryCodesSkipsOrphanTotalsAndPreservesSameYearDate() {
        val original = fixture("advisory.m4b", first = false, userData = box("udta", box("meta", ints(0),
            box("ilst", text("©day", "1997-05-21T07:00:00Z"), box("rtng", box("data", ints(21, 0), byteArrayOf(2)))))))
        for (code in 0..2) {
            val edited = files.newFile("advisory-$code.m4b")
            prepareMp4Copy(original, edited, Mp4FileDetails(TrackMetadata(explicit = code == 1, advisory = code,
                tracks = 1, discs = 1, year = 1997, releaseDate = "1997-01-01"), null))
            val actual = readMp4FileDetails(edited).tags
            val raw = edited.readBytes()
            assertEquals(code, raw[find(raw, "rtng") + 20].toInt())
            assertEquals(code, actual.itunesAdvisory)
            assertEquals("1997-05-21T07:00:00Z", actual.releaseDate)
            assertEquals(-1, find(raw, "trkn"))
            assertEquals(-1, find(raw, "disk"))
        }
    }

    private fun assertTags(file: File) {
        val actual = readMp4FileDetails(file)
        assertEquals(tags.tags.copy(releaseDate = "2001"), actual.tags)
        assertArrayEquals(cover, actual.cover)
    }

    private fun preserved(before: ByteArray, after: ByteArray) {
        for (name in listOf("----", "©wrt", "desc", "pgap", "uuid")) {
            fun atom(bytes: ByteArray): ByteArray {
                val at = find(bytes, name) - 4
                assertTrue(name, at >= 0)
                return bytes.copyOfRange(at, at + ByteBuffer.wrap(bytes).getInt(at))
            }
            assertArrayEquals(name, atom(before), atom(after))
        }
    }

    private fun chapters(file: File) = RandomAccessFile(file, "r").use { readMp4ChapterTracks(it.channel) }
    private fun decodedMd5(file: File) = command("ffmpeg", "-v", "error", "-i", file.path, "-map", "0:a:0", "-f", "md5", "-")
    private fun hasCommand(name: String) = runCatching { command(name, "-version") }.isSuccess
    private fun command(vararg arguments: String): String {
        val log = File(files.root, "command.log")
        val process = ProcessBuilder(*arguments).redirectErrorStream(true).redirectOutput(log).start()
        if (!process.waitFor(30, TimeUnit.SECONDS)) {
            process.destroyForcibly()
            fail("Timed out: ${arguments.first()}")
        }
        return log.readText().trim().also { assertEquals(it, 0, process.exitValue()) }
    }

    @Test(timeout = 60_000) fun seededMp4ChaptersAndWriter() {
        val input = fixture("mutant.m4b", first = true, nero = true, quickTime = true)
        val output = File(input.parentFile, "staged.m4b")
        seededMutations(840, input.readBytes()) { bytes ->
            input.writeBytes(bytes)
            RandomAccessFile(input, "r").use { readMp4BookInfo(it.channel) }
            refuseInvalidInput { readMp4FileDetails(input) }
            refuseInvalidInput { prepareMp4Copy(input, output, Mp4FileDetails(TrackMetadata(title = "New"), null)) }
            org.junit.Assert.assertArrayEquals(bytes, input.readBytes())
        }
    }

    private fun fixture(
        name: String, first: Boolean, padding: String? = null, wide: Boolean = false,
        nero: Boolean = false, quickTime: Boolean = false, userData: ByteArray? = null,
    ): File {
        val ftyp = box("ftyp", "M4A ".toByteArray(), ints(0), "isom".toByteArray())
        val pad = box("skip", ByteArray(600))
        val topPad = if (padding == "top") pad else byteArrayOf()
        val mp4Data = userData ?: box("udta",
            if (nero) box("chpl", ints(0), bytes {
                writeByte(2)
                listOf(0L to opening, 15_000_000L to finalChapter).forEach { (start, title) ->
                    writeLong(start)
                    val text = title.toByteArray()
                    writeByte(text.size)
                    write(text)
                }
            }) else byteArrayOf(),
            box("meta", ints(0), handler("mdir"), box("ilst",
                text("©nam", "Old title"), box("gnre", box("data", ints(0, 0), byteArrayOf(0, 18))),
                box("covr", box("data", ints(13, 0), byteArrayOf(-1, -40, 8, -1, -39))),
                box("----", box("mean", ints(0), "com.apple.iTunes".toByteArray()),
                    box("name", ints(0), "NARRATOR".toByteArray()), box("data", ints(1, 0), "A narrator".toByteArray())),
                text("©wrt", "Original composer"), text("desc", "Description"), box("pgap", box("data", ints(21, 0), byteArrayOf(1))),
            ), if (padding == "meta") pad else byteArrayOf()), if (padding == "udta") pad else byteArrayOf())
        val moovPad = if (padding == "moov") pad else byteArrayOf()
        fun moov(offset: Long) = movie(offset, wide, quickTime, mp4Data, moovPad)
        val sampleOffset = ftyp.size + (if (first) moov(0).size + topPad.size else 0) + 8L
        val mdat = box("mdat", audio, if (quickTime) sample(opening) + sample(finalChapter) else byteArrayOf())
        val contents = if (first) ftyp + moov(sampleOffset) + topPad + mdat else ftyp + mdat + moov(sampleOffset) + topPad
        return files.newFile(name).apply { writeBytes(contents) }
    }

    private fun movie(
        offset: Long, wide: Boolean, quickTime: Boolean = false, userData: ByteArray, padding: ByteArray = byteArrayOf(),
    ) = box("moov",
        box("mvhd", ints(0, 0, 0, 1000)),
        track(1, "soun", offset, wide, listOf(audio.size), quickTime),
        if (quickTime) track(7, "text", offset + audio.size, wide, listOf(sample(opening).size, sample(finalChapter).size))
        else byteArrayOf(),
        userData, padding, uuid,
    )

    private val uuid get() = box("uuid", ByteArray(16) { it.toByte() }, byteArrayOf(42))

    private fun track(id: Int, type: String, offset: Long, wide: Boolean, sizes: List<Int>, reference: Boolean = false) =
        box("trak", box("tkhd", ints(if (type == "soun") 1 else 0, 0, 0, id)),
            if (reference) box("tref", box("chap", ints(7))) else byteArrayOf(),
            box("mdia", box("mdhd", ints(0, 0, 0, 1000)), handler(type), box("minf", box("stbl",
                box("stsd", ints(0, 1), box(if (type == "soun") "mp4a" else "text")),
                box("stts", ints(0, 1, sizes.size, 1250)),
                box("stsc", ints(0, 1, 1, sizes.size, 1)),
                box("stsz", ints(0, 0, sizes.size, *sizes.toIntArray())),
                if (wide) box("co64", ints(0, 1), bytes { writeLong(offset) }) else box("stco", ints(0, 1, offset.toInt())),
            ))),
        )

    private fun handler(type: String) = box("hdlr", ints(0, 0), type.toByteArray(), ByteArray(13))
    private fun sample(value: String) = bytes { val text = value.toByteArray(); writeShort(text.size); write(text) }
    private fun text(key: String, value: String) = box(key, box("data", ints(1, 0), value.toByteArray()))
    private fun box(type: String, vararg payload: ByteArray) = bytes {
        writeInt(8 + payload.sumOf { it.size })
        write(type.toByteArray(Charsets.ISO_8859_1))
        payload.forEach { write(it) }
    }
    private fun ints(vararg values: Int) = bytes { values.forEach(::writeInt) }
    private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).use(write) }.toByteArray()
    private fun find(bytes: ByteArray, text: String, from: Int = 0): Int {
        val target = text.toByteArray(Charsets.ISO_8859_1)
        return (from..bytes.size - target.size).firstOrNull { offset -> target.indices.all { bytes[offset + it] == target[it] } } ?: -1
    }
}
