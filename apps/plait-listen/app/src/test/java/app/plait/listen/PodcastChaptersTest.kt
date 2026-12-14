package app.plait.listen

import java.io.IOException
import java.nio.ByteBuffer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class PodcastChaptersTest {
    private val base = "https://example.test/shows/chapter-list.json"

    @Test fun feedResolvesOnlyPodcastingNamespaceChapterLinksOfTheRightType() {
        val xml = """
            <rss xmlns:podcast="https://podcastindex.org/namespace/1.0" xmlns:wrong="https://example.test">
              <channel><title>Show</title>
                <item><title>One</title><guid>1</guid>
                  <wrong:chapters type="application/json+chapters" url="/wrong.json"/>
                  <podcast:chapters type="text/html" url="/ignored.html"/>
                  <podcast:chapters type="application/json+chapters" url="chapters/one.json"/>
                  <enclosure url="/audio/one.mp3" type="audio/mpeg"/>
                </item>
                <item><title>Two</title><guid>2</guid>
                  <podcast:chapters type="application/json+chapters" url="file:///private"/>
                  <enclosure url="/audio/two.mp3"/>
                </item>
              </channel>
            </rss>
        """.trimIndent()
        val parser = KXmlParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(xml.reader())
        }
        val episodes = readPodcastFeed(parser, "https://example.test/shows/feed.rss").episodes
        assertEquals("https://example.test/shows/chapters/one.json", episodes[0].chaptersUrl)
        assertNull(episodes[1].chaptersUrl)
    }

    @Test fun jsonSortsRoundsClampsAndExcludesHiddenChaptersFromBoundaries() {
        val json = """
            {"chapters":[
              {"startTime":9.99,"endTime":12,"title":"End"},
              {"startTime":1.2345,"endTime":5.4,"title":" Opening ","img":"art/s.jpg","url":"../story"},
              {"startTime":2.5,"title":"Hidden","toc":false},
              {"startTime":7,"endTime":6,"title":"Middle","img":"javascript:bad()"},
              {"startTime":1.2345,"title":"Duplicate"},
              {"startTime":-1,"title":"Negative"},
              {"startTime":"junk"},
              true,
              {"startTime":12.0,"title":"At the end"},
              {"startTime":99,"title":"Also at the end"}
            ]}
        """.trimIndent().toByteArray()
        val chapters = parsePodcastChapters(json, base, 10_000)
        assertEquals(listOf(1_235L, 7_000L, 9_990L, 10_000L), chapters.map { it.start })
        assertEquals(listOf("Opening", "Middle", "End", "At the end"), chapters.map { it.title })
        assertEquals(5400L, chapters[0].end)
        assertNull(chapters[1].end)
        assertNull(chapters[1].image)
        assertEquals(10_000L, chapters[2].end)
        assertEquals("https://example.test/shows/art/s.jpg", chapters[0].image)
        assertEquals("https://example.test/story", chapters[0].link)
        assertEquals(ChapterWindow(1235, 5400), chapterWindow(chapters, 1_300))
        assertEquals(ChapterWindow(1235, 7000), chapterWindow(chapters, 5_600))
        assertEquals("Opening", chapterNavigation(chapters, 0, 2_500).current?.title)
    }

    @Test fun malformedAndOversizeDocumentsDoNotProvideChapters() {
        for (text in listOf("junk", "{", "[]", "{}", "{\"chapters\":[{\"title\":\"No time\"}]}")) {
            assertTrue(parsePodcastChapters(text.toByteArray(), base, null).isEmpty())
        }
        val good = """{"chapters":[{"startTime":0,"title":"Intro \"[the scene]"}]}""".toByteArray()
        assertEquals("Intro \"[the scene]", parsePodcastChapters(good, base, null).single().title)
        val deep = ("{\"chapters\":" + "[".repeat(5000) + "0" + "]".repeat(5000) + "}").toByteArray()
        assertTrue(parsePodcastChapters(deep, base, null).isEmpty())
        val oversized = good + ByteArray(MAX_CHAPTER_BYTES) { ' '.code.toByte() }
        assertTrue(parsePodcastChapters(oversized, base, null).isEmpty())
        assertThrows(IOException::class.java) { oversized.inputStream().readPodcastBytes(MAX_CHAPTER_BYTES) }
        assertEquals(MAX_CHAPTER_BYTES, ByteArray(MAX_CHAPTER_BYTES).inputStream().readPodcastBytes(MAX_CHAPTER_BYTES).size)
    }

    @Test fun v23AndV24ChapterFramesReuseEmbeddedTit2AndSortWithoutOrderedToc() {
        for (version in 3..4) {
            val input = tag(version, chapter(version, "b", 25_100, 50_000, "Second"),
                chapter(version, "a", 1234, -1, "Préface"),
                toc(version, "not-ordered", flags = 2, "b", "a"),
                frame(version, "CHAP", id("damaged") + ints(4, 9)))
            val chapters = readId3Chapters(input.inputStream(), 40_000)
            assertEquals(listOf("Préface", "Second"), chapters.map { it.title })
            assertEquals(listOf(1234L, 25_100L), chapters.map { it.start })
            assertNull(chapters[0].end)
            assertEquals(40_000L, chapters[1].end)
        }
    }

    @Test fun orderedTocCanNestAndIgnoresUnreferencedFramesAndCycles() {
        val input = tag(4, toc(4, "root", 3, "second", "group", "absent"),
            toc(4, "group", 1, "root", "first", "second"),
            chapter(4, "second", 7000, 9000, "Second"),
            chapter(4, "first", 1000, 6000, "First"),
            chapter(4, "unused", 0, 500, "Not in the table"))
        val chapters = readId3Chapters(input.inputStream(), null)
        assertEquals(listOf("Second", "First"), chapters.map { it.title })
        assertEquals("First", chapterNavigation(chapters, 0, 3000).current?.title)
        assertEquals(ChapterWindow(1000, 6000), chapterWindow(chapters, 3000))
        assertEquals(ChapterWindow(1000, 7000), chapterWindow(chapters, 6100))
    }

    @Test fun truncatedHeadersAndNestedFramesAreIgnored() {
        val good = tag(4, chapter(4, "chapter", 300, 500, "Valid"))
        assertTrue(readId3Chapters(good.copyOf(good.size - 3).inputStream(), null).isEmpty())
        val malformed = tag(3, frame(3, "CHAP", id("broken") + ints(4, 9, -1, -1) +
            "TIT2".toByteArray() + ints(10) + byteArrayOf(0, 0, 1)), chapter(3, "ok", 35, 99, "Good"))
        assertEquals(listOf("Good"), readId3Chapters(malformed.inputStream(), null).map { it.title })
    }

    @Test fun opusAndVorbisChapterCommentsPreserveYtdlnsTitlesAndExactMilliseconds() {
        val comments = listOf("TITLE=Not a chapter", "chapter002name=Hardware： Why？", "CHAPTER001=00:00:00.000",
            "CHAPTER002=00:01:34.001", "CHAPTER001NAME=Opening — NDQ", "CHAPTER003=00:03:00.123456",
            "CHAPTER003URL=https://example.test/bonus", "CHAPTER004=00:99:12", "CHAPTER005=NaN",
            "CHAPTER006NAME=Missing timestamp", "CHAPTERXYZ=00:00:10", "CHAPTER007=00:01:34.001")
        for (opus in listOf(true, false)) {
            val bytes = ogg(opus, comments)
            val chapters = readOggChapters(bytes.inputStream(), 110_000)
            assertEquals(listOf(0L, 94_001L, 110_000L), chapters.map { it.start })
            assertEquals(listOf("Opening — NDQ", "Hardware： Why？", "Chapter 3"), chapters.map { it.title })
            assertEquals("https://example.test/bonus", chapters.last().link)
        }
    }

    @Test fun sourcesAreLazyAndHigherPriorityWinsWithoutMerging() = runBlocking {
        val remote = listOf(Chapter(0, 1000, "Feed"))
        val id3 = listOf(Chapter(0, 2000, "ID3"))
        val mp4 = listOf(Chapter(0, 3000, "MP4"))
        val ogg = listOf(Chapter(0, 4000, "Opus"))
        assertEquals(remote, firstEpisodeChapters({ remote }, { error("Read a lower-priority source") }))
        assertEquals(id3, firstEpisodeChapters({ throw IOException("offline") }, { id3 }, { mp4 }, { ogg }))
        assertEquals(mp4, firstEpisodeChapters({ emptyList() }, { emptyList() }, { mp4 }, { ogg }))
        assertEquals(ogg, firstEpisodeChapters({ emptyList() }, { emptyList() }, { emptyList() }, { ogg }))
    }

    @Test fun booksAndEpisodesShareNavigationAndPrecisePauseMath() {
        val book = listOf(Chapter(0, 0, "Opening"), Chapter(0, 5_000, "Second"), Chapter(1, 0, "Next file"))
        val episode = book.take(2)
        assertEquals("Opening", chapterNavigation(book, 0, 5200).previous?.title)
        assertEquals("Second", chapterNavigation(book, 0, 8001).previous?.title)
        assertEquals("Next file", chapterNavigation(book, 0, 5200).next?.title)
        assertEquals("Next file", chapterNavigation(book, 1, 0).current?.title)
        val boundary = chapterWindow(episode, 1200)!!
        assertEquals(ChapterWindow(0, 5000), boundary)
        assertEquals(4500L, chapterStopPosition(boundary.end!!, 1200, 2f))
        assertEquals(4981L, chapterStopPosition(boundary.end, 4980, 2f))
        assertEquals(4999L, chapterPositionAfterPause(5140, boundary.end))
        assertNull(chapterPositionAfterPause(4900, boundary.end))
        assertEquals(ChapterWindow(5000, null), chapterWindow(episode, 5100))
        assertNull(chapterWindow(emptyList(), 0))
    }

    private fun ogg(opus: Boolean, comments: List<String>): ByteArray {
        val identification = if (opus) "OpusHead".toByteArray() + ByteArray(11) else byteArrayOf(1) + "vorbis".toByteArray() + ByteArray(23)
        val setup = if (opus) byteArrayOf() else byteArrayOf(5) + "vorbis".toByteArray() + ByteArray(42)
        val packet = (if (opus) "OpusTags".toByteArray() else byteArrayOf(3) + "vorbis".toByteArray()) +
            VorbisComments("fixture".toByteArray(), comments.map(String::toByteArray), if (opus) byteArrayOf() else byteArrayOf(1)).encode()
        fun laces(count: Int) = ByteArray(count / 255) { -1 } + (count % 255).toByte()
        return makeOggPage(2, 0, 82, 0, laces(identification.size), identification) +
            makeOggPage(0, 0, 82, 1, laces(packet.size) + (if (opus) byteArrayOf() else laces(setup.size)), packet + setup)
    }

    private fun chapter(version: Int, name: String, start: Int, end: Int, title: String) =
        frame(version, "CHAP", id(name) + ints(start, end, -1, -1) +
            frame(version, "TIT3", byteArrayOf(0) + "Ignored".toByteArray()) +
            frame(version, "TIT2", byteArrayOf(1) + title.toByteArray(Charsets.UTF_16)))

    private fun toc(version: Int, name: String, flags: Int, vararg children: String) =
        frame(version, "CTOC", id(name) + byteArrayOf(flags.toByte(), children.size.toByte()) +
            children.fold(byteArrayOf()) { data, child -> data + id(child) })

    private fun id(value: String) = value.toByteArray() + 0.toByte()
    private fun ints(vararg values: Int) = ByteBuffer.allocate(values.size * 4).apply { values.forEach(::putInt) }.array()
    private fun syncInt(value: Int) = ByteArray(4) { index -> ((value shr (21 - index * 7)) and 127).toByte() }
    private fun frame(version: Int, type: String, value: ByteArray) =
        type.toByteArray() + (if (version == 3) ints(value.size) else syncInt(value.size)) + byteArrayOf(0, 0) + value

    private fun tag(version: Int, vararg frames: ByteArray): ByteArray {
        val body = frames.fold(ByteArray(0)) { data, part -> data + part }
        return "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, 0) + syncInt(body.size) + body
    }
}
