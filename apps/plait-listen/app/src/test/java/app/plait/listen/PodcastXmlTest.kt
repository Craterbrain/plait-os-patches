package app.plait.listen

import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser
import org.xmlpull.v1.XmlPullParser

class PodcastXmlTest {
    @Test fun rssHandlesMissingGuidDurationsRelativeEnclosuresItunesFieldsAndHtml() {
        val feed = fixture("odd-rss.xml") { readPodcastFeed(it, "https://other.example.test/rss.xml") }
        assertEquals("Stories & sound", feed.title)
        assertEquals("Alex Lee", feed.author)
        assertEquals("https://audio.example.test/art/show.jpg", feed.image)
        assertEquals(2, feed.episodes.size)
        val (first, second) = feed.episodes
        assertEquals("https://audio.example.test/episodes/one.mp3?chapter=1&source=rss", first.audioUrl)
        assertEquals("url:${first.audioUrl}", first.key)
        assertEquals(89_000L, first.duration)
        assertEquals(4, first.number)
        assertEquals(2, first.season)
        assertEquals(true, first.explicit)
        assertEquals("https://audio.example.test/episodes/art.jpg", first.image)
        assertEquals(Instant.parse("2024-01-02T09:10:11Z").toEpochMilli(), first.published)
        assertTrue(first.notes.contains("<a href=\"https://example.test/notes\">the notes</a>"))
        assertEquals("guid:example:second", second.key)
        assertEquals(3_723_000L, second.duration)
        assertEquals(false, second.explicit)
        assertEquals("<p>An encoded <a href=\"/credits\">link</a>.</p>", second.notes)
    }

    @Test fun atomFindsAudioEnclosuresPreservesRelativeXhtmlLinksAndFallsBackToUpdated() {
        val feed = fixture("atom.xml") { readPodcastFeed(it, "https://shows.example.test/atom.xml") }
        assertEquals("Atom show", feed.title)
        assertEquals("Morgan Park", feed.author)
        assertEquals("https://shows.example.test/show.png", feed.image)
        val (first, second) = feed.episodes
        assertEquals("guid:urn:episode:1", first.key)
        assertEquals("https://shows.example.test/episodes/one.mp3", first.audioUrl)
        assertEquals(511_000L, first.duration)
        assertTrue(first.notes.contains("<a href=\"https://shows.example.test/notes\">credits</a>"))
        assertEquals(Instant.parse("2024-01-02T10:00:00Z").toEpochMilli(), first.published)
        assertEquals(Instant.parse("2024-01-03T09:00:00Z").toEpochMilli(), second.published)
        assertEquals("<b>Summary</b>", second.notes)
    }

    @Test fun opmlFindsNestedSubscriptionsAndDeduplicatesFeedUrls() {
        val imported = fixture("subscriptions.opml", ::readOpml)
        assertEquals(listOf(
            OpmlSubscription("https://example.test/feed?first=1&second=2", "First & second"),
            OpmlSubscription("http://other.example.test/rss.xml", "Other title"),
        ), imported)
    }

    @Test fun rejectsInvalidDurationsAndUnsafeOrCredentialedUrls() {
        for (duration in listOf("-1", "NaN", "01:60:00", "1:2:3:4", "2.5:30")) {
            assertNull(parsePodcastDuration(duration))
        }
        for (url in listOf("javascript:alert(1)", "file:///podcast", "https://user:secret@example.test/feed", "content://media/audio")) {
            assertNull(httpUrl(url, "https://example.test/feed"))
        }
        assertEquals("https://example.test/my%20file.mp3", httpUrl("my file.mp3", "https://example.test/feed"))
    }

    private fun <T> fixture(name: String, read: (XmlPullParser) -> T): T {
        return requireNotNull(javaClass.getResourceAsStream("/podcasts/$name")).use { stream ->
            read(KXmlParser().apply {
                setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                setInput(stream, null)
            })
        }
    }
}
