package app.plait.listen

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class Mp4ChaptersTest {
    @get:Rule val files = TemporaryFolder()

    @Test fun neroTakesPriorityOverReferencedTextAndReadsNarrator() {
        val nero = box("chpl", bytes {
            writeInt(1 shl 24)
            writeInt(0)
            writeByte(2)
            val chapters = listOf(0L to "Préface", 142_500_000L to "In the woods")
            for ((ticks, title) in chapters) {
                val text = title.toByteArray()
                writeLong(ticks)
                writeByte(text.size)
                write(text)
            }
        })
        val narrator = box("----",
            box("name", ints(0), "NARRATOR".toByteArray()),
            box("data", ints(1, 0), "Alex Lee".toByteArray()),
        )
        val userData = box("udta", nero, box("meta", ints(0), box("ilst", narrator)))
        val result = read("nero.m4b", quickTime(userData = userData))
        assertEquals(listOf(ChapterMark(0, "Préface"), ChapterMark(14_250, "In the woods")), result.chapters)
        assertEquals("Alex Lee", result.narrator)
    }

    @Test fun quickTimeUsesReferencedTextSamplesWithChunkRunsAndTracksTimescale() {
        val result = read("quicktime.m4a", quickTime())
        assertEquals(listOf(ChapterMark(0, "Opening"), ChapterMark(8_200, "Chapter two"), ChapterMark(19_200, "Fin")), result.chapters)
    }

    @Test fun quickTimeCo64OffsetsAndLeadingEditAreRespected() {
        val result = read("edited.m4b", quickTime(wideOffsets = true, edit = true), leadingBytes = 37)
        assertEquals(listOf(ChapterMark(1_000, "Opening"), ChapterMark(9_200, "Chapter two"), ChapterMark(20_200, "Fin")), result.chapters)
    }

    @Test fun unreferencedTextTrackIsNotAChapterList() {
        assertEquals(emptyList<ChapterMark>(), read("captions.m4b", quickTime(referenced = false)).chapters)
    }

    @Test fun truncatedNeroAndOutOfBoundsQuickTimeSamplesReturnNoChapters() {
        val truncated = box("moov", box("udta", box("chpl", bytes {
            writeInt(0)
            writeByte(1)
            writeLong(0)
            writeByte(20)
            writeByte(1)
        })))
        assertEquals(emptyList<ChapterMark>(), read("truncated.m4b", truncated).chapters)
        assertEquals(emptyList<ChapterMark>(), read("bad-offset.m4b", quickTime(invalidOffset = true)).chapters)
    }

    @Test fun malformedChapterBoxesReturnEmptyBookInfo() {
        val random = Random(20)
        repeat(100) { index ->
            val damaged = if (index % 2 == 0) {
                val fixture = quickTime()
                fixture.copyOf(random.nextInt(fixture.size))
            } else {
                // A version 1 header and nonzero chapter count with an incomplete entry.
                val payload = ints(1 shl 24, 0) + byteArrayOf(1) + random.nextBytes(random.nextInt(8))
                box("moov", box("udta", box("chpl", payload)))
            }
            assertEquals(Mp4BookInfo(), read("damaged-$index.m4b", damaged))
        }
    }

    private fun read(name: String, content: ByteArray, leadingBytes: Int = 0): Mp4BookInfo {
        val file: File = files.newFile(name)
        file.writeBytes(ByteArray(leadingBytes) + content)
        return FileChannel.open(file.toPath(), StandardOpenOption.READ).use { channel ->
            readMp4BookInfo(channel, leadingBytes.toLong(), content.size.toLong())
        }
    }

    private fun quickTime(
        userData: ByteArray = ByteArray(0),
        wideOffsets: Boolean = false,
        edit: Boolean = false,
        referenced: Boolean = true,
        invalidOffset: Boolean = false,
    ): ByteArray {
        val one = sample("Opening".toByteArray())
        val two = sample("Chapter two".toByteArray(Charsets.UTF_16))
        val three = sample("Fin".toByteArray())
        // Two samples in the first chunk, one in the next, with a gap between them.
        val pad = ByteArray(19)
        val mdat = box("mdat", one, two, pad, three)
        val secondOffset = if (invalidOffset) 999_999 else 8 + one.size + two.size + pad.size
        val offsets = if (wideOffsets) {
            box("co64", bytes { writeInt(0); writeInt(2); writeLong(8); writeLong(secondOffset.toLong()) })
        } else box("stco", ints(0, 2, 8, secondOffset))
        val tables = box("stbl",
            box("stsd", ints(0, 1), box("text")),
            box("stsz", ints(0, 0, 3, one.size, two.size, three.size)),
            box("stsc", ints(0, 2, 1, 2, 1, 2, 1, 1)),
            box("stts", ints(0, 2, 1, 82, 2, 110)),
            offsets,
        )
        val source = box("trak", box("tkhd", ints(1, 0, 0, 1)),
            if (referenced) box("tref", box("chap", ints(7))) else ByteArray(0),
        )
        val text = box("trak", box("tkhd", ints(0, 0, 0, 7)),
            if (edit) box("edts", box("elst", ints(0, 2, 1_000, -1, 65536, 70_000, 0, 65536))) else ByteArray(0),
            box("mdia", box("mdhd", ints(0, 0, 0, 10)), box("minf", tables)),
        )
        return mdat + box("moov", box("mvhd", ints(0, 0, 0, 1_000)), source, text, userData)
    }

    private fun sample(text: ByteArray) = bytes { writeShort(text.size); write(text) }

    private fun ints(vararg values: Int) = bytes { values.forEach(::writeInt) }

    private fun box(type: String, vararg content: ByteArray) = bytes {
        writeInt(8 + content.sumOf { it.size })
        write(type.toByteArray(Charsets.ISO_8859_1))
        content.forEach { write(it) }
    }

    private fun bytes(write: DataOutputStream.() -> Unit): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use(write)
        return output.toByteArray()
    }
}
