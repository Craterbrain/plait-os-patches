package app.plait.listen

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class SponsorSegmentsTest {
    private val id = "dQw4w9WgXcQ"
    private val url = "https://www.youtube.com/watch?v=$id"
    private val sponsor = SponsorCategory.Sponsor

    @Test fun categoryNamesAreExactCaseInsensitiveAndAcceptBrackets() {
        for (category in SponsorCategory.entries) {
            assertEquals(category, SponsorCategory.chapter(category.title))
            assertEquals(category, SponsorCategory.chapter(" [${category.title.lowercase()}] "))
            assertNull(SponsorCategory.chapter("Talking about ${category.title}"))
        }
        listOf("Sponsors", "[Sponsor", "[[Sponsor]]", "Sponsor · Acme", "Intro").forEach {
            assertNull(SponsorCategory.chapter(it))
        }
        assertEquals(setOf(sponsor, SponsorCategory.SelfPromotion, SponsorCategory.Interaction),
            SponsorCategory.entries.filter { it.default }.toSet())
    }

    @Test fun usesChapterEndNextChapterOrFileEndAndMergesOverlaps() {
        val chapters = listOf(Chapter(0, 20_000, "[Sponsor]"), Chapter(0, 30_000, "Back"),
            Chapter(0, 0, "Interaction Reminder", 3_000), Chapter(0, 50_000, "Sponsor"))
        val marked = markedSponsors(chapters, 60_000, setOf(sponsor, SponsorCategory.Interaction))
        assertEquals(listOf(3_000L, 30_000L, 60_000L), marked.map { it.end })
        val online = SponsorSegment(28_000, 35_000, SponsorCategory.Credits)
        assertEquals(listOf(marked.first(), SponsorSegment(20_000, 35_000, sponsor), marked.last()), mergeSponsors(marked + online))
    }

    @Test fun extractsYoutubeIdFromSupportedAddressesAndFilename() {
        assertEquals(id, youtubeVideoId("Source: $url&list=abc"))
        assertEquals(id, youtubeVideoId("https://youtu.be/$id?t=12"))
        assertEquals(id, youtubeVideoId("https://youtube.com/shorts/$id"))
        assertNull(youtubeVideoId("https://youtube.com.example.test/watch?v=$id"))
        assertNull(youtubeVideoId("https://example.test/watch?v=$id"))
        assertEquals(id, youtubeSourceId(emptyList(), "Title [$id].opus"))
        assertEquals(id, youtubeSourceId(listOf(url), "Wrong [12345678901].opus"))
        assertNull(youtubeSourceId(emptyList(), "Title [not-an-id].opus"))
    }

    @Test fun readsCommentAndUserUrlFromBothId3Versions() {
        val comment = byteArrayOf(0) + "engdescription\u0000$url".toByteArray()
        val userUrl = byteArrayOf(0) + "source\u0000https://youtu.be/$id".toByteArray()
        for (version in 3..4) {
            val frames = id3Frame("COMM", comment) + id3Frame("WXXX", userUrl)
            val tag = "ID3".toByteArray() + byteArrayOf(version.toByte(), 0, 0, 0, 0, 0, frames.size.toByte()) + frames
            val result = readId3YoutubeTags(tag.inputStream())
            assertEquals(listOf(url, "https://youtu.be/$id"), result)
            assertEquals(id, youtubeSourceId(result, null))
        }
    }

    @Test fun readsVorbisCommentAndPurlFromFlacAndOpus() {
        val comment = "Comment=$url".toByteArray()
        val purl = "PURL=https://youtu.be/$id".toByteArray()
        val tags = VorbisComments("vendor".toByteArray(), listOf(comment, purl, "TITLE=$url".toByteArray())).encode()
        val flac = "fLaC".toByteArray() + byteArrayOf(0, 0, 0, 34) + ByteArray(34) +
            byteArrayOf(0x84.toByte(), 0, (tags.size shr 8).toByte(), tags.size.toByte()) + tags
        assertEquals(listOf(url, "https://youtu.be/$id"), readFlacYoutubeTags(flac.inputStream()))
        val head = "OpusHead".toByteArray() + byteArrayOf(1, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        val packet = "OpusTags".toByteArray() + tags
        val ogg = makeOggPage(2, 0, 1, 0, byteArrayOf(head.size.toByte()), head) +
            makeOggPage(0, 0, 1, 1, byteArrayOf(packet.size.toByte()), packet)
        assertEquals(listOf(url, "https://youtu.be/$id"), readOggYoutubeTags(ogg.inputStream()))
    }

    @Test fun readsMp4CommentAndPurlAtoms() {
        val tags = atom("©cmt", atom("data", int(1) + int(0) + url.toByteArray())) +
            atom("purl", atom("data", int(1) + int(0) + "https://youtu.be/$id".toByteArray()))
        val movie = atom("moov", atom("udta", atom("meta", int(0) + atom("ilst", tags))))
        val file = File.createTempFile("youtube-atoms", ".m4a")
        try {
            file.writeBytes(movie)
            RandomAccessFile(file, "r").use {
                assertEquals(listOf(url, "https://youtu.be/$id"), readMp4YoutubeTags(it.channel))
            }
        } finally {
            file.delete()
        }
    }

    @Test fun hashesPrefixAndFiltersWrongVideoWrongDurationAndOtherActions() {
        val prefix = sponsorPrefix(id)
        val request = sponsorRequest(id)
        assertEquals("5f6b", prefix)
        assertTrue(request.startsWith("https://sponsor.ajay.app/api/skipSegments/$prefix?"))
        assertFalse(request.contains(id))
        assertTrue(request.contains("actionTypes=%5B%22skip%22%5D"))
        val result = parseSponsorResponse("""
            [
              {"videoID":"other","segments":[{"actionType":"skip","category":"sponsor","segment":[1,8],"videoDuration":60}]},
              {"videoID":"$id","segments":[
                {"actionType":"skip","category":"sponsor","segment":[2.12,8],"videoDuration":62},
                {"actionType":"skip","category":"sponsor","segment":[9,15],"videoDuration":62.01},
                {"actionType":"skip","category":"sponsor","segment":[16,18]},
                {"actionType":"mute","category":"sponsor","segment":[22,29],"videoDuration":60}
              ]}
            ]
        """.trimIndent().toByteArray(), id, 60_000)
        assertEquals(listOf(SponsorSegment(2_120, 8_000, sponsor)), result.segments)
        assertTrue(result.differentDuration)
        assertEquals(SponsorLookup(), parseSponsorResponse(ByteArray(MAX_CHAPTER_BYTES + 1), id, 60_000))
    }

    @Test fun scheduledStartRearmsAfterEarlyAlarmAndUnskipExemptsOnlyThatSegmentForThisPlay() {
        val first = SponsorSegment(42_000, 52_000, sponsor)
        val second = SponsorSegment(70_000, 75_000, sponsor)
        val session = SponsorSkipSession()
        val segments = listOf(first, second)
        assertEquals(first, session.next(segments, 10_000))
        assertEquals(19_700L, chapterAlarmDelay(first.start, 2_000, 2f))
        assertEquals(ChapterAlarmAction.Rearm(700), chapterAlarmAction(true, first.start, 40_000, 2f))
        assertEquals(ChapterAlarmAction.PauseAfter(300), chapterAlarmAction(true, first.start, 41_400, 2f))
        assertEquals(ChapterAlarmAction.Ignore, chapterAlarmAction(false, first.start, 41_400, 2f))
        assertEquals(first, session.next(segments, 45_000))
        assertEquals(second, session.next(segments, 52_000))
        session.unskip(first)
        assertEquals(second, session.next(segments, first.start))
        assertEquals(first, SponsorSkipSession().next(segments, first.start))
    }

    private fun int(n: Int) = ByteBuffer.allocate(4).putInt(n).array()
    private fun id3Frame(id: String, body: ByteArray) = id.toByteArray() + int(body.size) + ByteArray(2) + body
    private fun atom(name: String, bytes: ByteArray) = int(8 + bytes.size) + name.toByteArray(Charsets.ISO_8859_1) + bytes
}
