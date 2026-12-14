package app.plait.listen

import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser
import java.time.Instant

class YtdlnisTest {
    private val id = "12345678901"
    private val channel = "UCabcdefghijklmnopqrstuv"
    private val day = 86_400_000L
    private val date = Instant.parse("2026-03-20T18:00:00Z").toEpochMilli()

    @Test fun parsesChannelInputsAndMetaInEitherAttributeOrder() {
        assertEquals(channel, channelReference(channel))
        assertEquals(channel, channelReference("https://www.youtube.com/channel/$channel/videos"))
        assertEquals("@WAN.Show", channelReference("https://youtube.com/@WAN.Show/videos"))
        assertEquals("@NoDumbQuestions", channelReference("@NoDumbQuestions"))
        assertEquals("@WAN.Show", channelReference("youtube.com/@WAN.Show"))
        assertEquals("user/OldName", channelReference("https://youtube.com/user/OldName"))
        assertNull(channelReference("https://youtube.com/c/../watch"))
        assertNull(channelReference("https://youtube.com.evil.test/@WAN.Show"))
        assertNull(channelReference("https://www.youtube.com/watch?v=$id"))
        assertEquals(channel, parseChannelId("""<meta content='$channel' ITEMPROP="channelId">"""))
        assertEquals(channel, parseChannelId("""<META itemprop="channelId" content="$channel"/>"""))
        assertNull(parseChannelId("""<meta itemprop="channelId" content="bogus">"""))
    }

    @Test fun youtubeChannelEntriesOnlyBecomeVideosInTheExplicitAtomMode() {
        val xml = """
            <feed xmlns="http://www.w3.org/2005/Atom" xmlns:yt="http://www.youtube.com/xml/schemas/2015">
              <title>No Dumb Questions</title>
              <entry><id>yt:video:$id</id><yt:videoId>$id</yt:videoId><title>238 - A question</title>
              <published>2026-03-20T18:00:00Z</published></entry>
              <entry><id>elsewhere</id><title>Missing id</title></entry>
            </feed>
        """.trimIndent()
        fun parse() = KXmlParser().apply {
            setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(xml.reader())
        }
        val source = "https://www.youtube.com/feeds/videos.xml?channel_id=$channel"
        val episode = readPodcastFeed(parse(), source, youtube = true).episodes.single()
        assertEquals(id, youtubeVideoId(episode.audioUrl))
        assertEquals(date, episode.published)
        assertTrue(readPodcastFeed(parse(), source).episodes.isEmpty())
    }

    @Test fun matchesNoDumbQuestionsAndRejectsWrongNumberOrPublishWindow() {
        val good = YouTubeVideo(id, "No Dumb Questions – Episode #238: A question | Full episode", date + day)
        val differentNumber = YouTubeVideo("12345678902", "237 - A question", date)
        val old = YouTubeVideo("12345678903", "238 - A question", date - 8 * day)
        val differentTitle = YouTubeVideo("12345678904", "238 - Short clip", date)
        assertEquals(listOf(good), matchYouTubeVideos("238 - A question", "No Dumb Questions", null, date,
            listOf(differentNumber, differentTitle, good, old)))
    }

    @Test fun matchesWanShowDatesAndKeepsAmbiguousJockoCandidates() {
        val dated = YouTubeVideo(id, "The WAN Show | 2026-03-20", date)
        val wrongDate = YouTubeVideo("12345678902", "WAN Show 03/19/26", date - day)
        assertEquals(listOf(dated), matchYouTubeVideos("WAN Show - 03/20/26", "WAN Show", null, date, listOf(dated, wrongDate)))
        val jocko = YouTubeVideo(id, "Jocko Podcast Episode #430 | Full episode", date)
        val alternate = YouTubeVideo("12345678902", "Jocko Podcast #430", date + day)
        val wrong = YouTubeVideo("12345678903", "Jocko Podcast #431", date)
        assertEquals(listOf(jocko, alternate), matchYouTubeVideos("Jocko Podcast #430", "Jocko Podcast", 430, date, listOf(wrong, alternate, jocko)))
    }

    @Test fun handoffLinksNewFilesByVideoIdOrExactTitleAndRejectsAmbiguity() {
        val wait = WaitingVideo(4, id, "238 - A question", date)
        val olderFile = date - day
        assertEquals(wait, matchWaitingVideo(listOf(wait), id, "Different name", date + 1_000))
        assertEquals(wait, matchWaitingVideo(listOf(wait), null, "238 - A question", date + 1_000))
        assertNull(matchWaitingVideo(listOf(wait), id, wait.title, olderFile))
        assertNull(matchWaitingVideo(listOf(wait), "12345678902", wait.title, date + 1_000))
        assertNull(matchWaitingVideo(listOf(wait, wait.copy(episode = 9)), null, wait.title, date + 1_000))
        assertNull(matchWaitingVideo(listOf(wait), null, "238 - A", date + 1_000))
    }

    @Test fun shareIntentUsesAudioAndBackgroundExtras() {
        val request = ytdlnisRequest(id)
        assertEquals(mapOf("android.intent.extra.TEXT" to "https://www.youtube.com/watch?v=$id", "TYPE" to "audio", "BACKGROUND" to true),
            request.extras)
        assertThrows(IllegalArgumentException::class.java) { ytdlnisRequest("invalid") }
    }
}
