package app.plait.listen

import org.junit.Assert.*
import org.junit.Test
import org.kxml2.io.KXmlParser

class LocalPodcastsTest {
    private val added = 1_801_000_000_000L
    private val downloader = PodcastFolders(setOf(PodcastFolder("Download/ytdlns")))

    @Test fun extractsShowAndEpisodeFromTagsThenFullWidthFilename() {
        val source = audio("No Dumb Questions - Science： Why？.opus")
        assertEquals("No Dumb Questions", source.episode.show)
        assertEquals("Science: Why?", source.episode.title)
        assertEquals(added, source.episode.added)
        val tagged = source.copy(tags = TrackMetadata(title = "Tagged title", artist = "Artist", albumArtist = "Album artist"))
        assertEquals("Album artist", tagged.episode.show)
        assertEquals("Tagged title", tagged.episode.title)
        val synthesized = source.copy(tags = TrackMetadata(title = source.name.substringBeforeLast('.'),
            artist = "Artist", albumArtist = "<unknown>"))
        assertEquals("Artist", synthesized.episode.show)
        assertEquals("Science: Why?", synthesized.episode.title)
        assertEquals(podcastName("Science： Why？"), podcastName("science: why?"))
    }

    @Test fun wholeFoldersSingleFilesAndBookPrecedenceRouteMediaExactlyOnce() {
        val first = audio("WAN Show - An episode.opus")
        val second = audio("No Dumb Questions - Another.opus", folder = "Download/ytdlns/deeper")
        val sibling = audio("A song.opus", folder = "Download/ytdlns-other")
        val book = audio("Book.m4b", audiobook = true)
        val folderBook = audio("Another book.m4a")
        val configured = downloader.copy(files = mapOf(sibling.key to sibling.name))
        val items = listOf(first, second, sibling, book, folderBook, first.copy(uri = "duplicate"))
        val routed = classifyLocalPodcasts(items, configured, book = { it.path == folderBook.path })
        assertEquals(listOf(first, second, sibling), routed)
        assertFalse(inPodcastFolder("Download/ytdlns", sibling.folder))
        assertTrue(inPodcastFolder("DOWNLOAD/YTDLNS", second.folder))
        assertNull(relativePodcastPath("Download/../Music"))
        assertNull(relativePodcastPath("/storage/emulated/0"))
        assertEquals("Download/ytdlns", relativePodcastPath(" Download/ytdlns/ "))

        val saf = audio("SAF - Episode.opus", folder = null).copy(path = null, tree = "tree-uri")
        val tree = PodcastFolders(setOf(PodcastFolder("tree-uri", tree = true)))
        assertEquals(listOf(saf), classifyLocalPodcasts(listOf(saf), tree, book = { false }))
        assertTrue(classifyLocalPodcasts(listOf(saf), tree, book = { true }).isEmpty())
    }

    @Test fun suggestsKnownDownloaderOrMajorityOfLongSubscribedAudioAndHonorsDismissal() {
        val songs = listOf(
            audio("WAN Show - A.opus"), audio("Jocko Podcast - B.opus"), audio("No Dumb Questions - C.opus"),
            audio("One.opus", "Download/Other", tags = TrackMetadata(artist = "NO DUMB QUESTIONS")),
            audio("Two.opus", "Download/Other", tags = TrackMetadata(artist = "No Dumb Questions")),
            audio("Short.opus", "Download/Other", duration = 90_000, tags = TrackMetadata(artist = "No Dumb Questions")),
            audio("Not long enough.opus", "Music/Albums", duration = 15 * 60_000, tags = TrackMetadata(artist = "No Dumb Questions")),
        )
        val subscriptions = listOf(show(1, "No Dumb Questions"))
        val suggestions = podcastFolderSuggestions(songs, emptyList(), PodcastFolders(), subscriptions) { false }
        assertEquals(setOf("Download/ytdlns", "Download/Other"), suggestions.map { it.folder }.toSet())
        val known = suggestions.single { it.folder == "Download/ytdlns" }
        assertEquals(3, known.count)
        assertEquals(listOf("Jocko Podcast", "No Dumb Questions", "WAN Show"), known.shows)
        val dismissed = PodcastFolders(dismissed = setOf("DOWNLOAD/YTDLNS"))
        assertEquals(listOf("Download/Other"),
            podcastFolderSuggestions(songs, emptyList(), dismissed, subscriptions) { false }.map { it.folder })
        assertTrue(podcastFolderSuggestions(songs.take(3), songs.take(3), downloader, subscriptions) { false }.isEmpty())
    }

    @Test fun fixtureFeedMatchesExactThenContainmentThenNumberWithinFivePercent() {
        val feedSource = """
            <rss version="2.0" xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd">
              <channel><title>No Dumb Questions</title>
                <item><title>238 - Why Is It So Loud?</title><guid>238</guid><itunes:duration>01:00:00</itunes:duration>
                  <enclosure url="https://example.test/238.mp3" type="audio/mpeg"/></item>
                <item><title>239 - Other Topic</title><guid>239</guid><itunes:duration>00:55:00</itunes:duration>
                  <enclosure url="https://example.test/239.mp3" type="audio/mpeg"/></item>
                <item><title>240 - Why Is It So Loud? Live</title><guid>240</guid><itunes:duration>01:00:00</itunes:duration>
                  <enclosure url="https://example.test/240.mp3" type="audio/mpeg"/></item>
              </channel>
            </rss>
        """.trimIndent()
        val parser = KXmlParser().apply {
            setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
            setInput(feedSource.reader())
        }
        val feed = readPodcastFeed(parser, "https://example.test/feed")
        val episodes = feed.episodes.mapIndexed { i, item ->
            episode(238L + i, 1L, item.title, item.duration).copy(audioUrl = item.audioUrl)
        }
        val file = audio("No Dumb Questions - 238 - Why Is It So Loud？.opus", duration = 3_600_000).episode
        assertEquals(238L, matchLocalEpisode(file, episodes)?.id)
        assertEquals(238L, matchLocalEpisode(file.copy(title = "Why Is It So Loud? (video)"), episodes)?.id)
        assertEquals(238L, matchLocalEpisode(file.copy(title = "238 - different video title"), episodes)?.id)
        assertEquals(238L, matchLocalEpisode(file.copy(duration = 3_780_000), episodes)?.id)
        assertNull(matchLocalEpisode(file.copy(duration = 3_780_001), episodes))
        assertEquals(238L, matchLocalEpisode(file.copy(duration = null), episodes)?.id)
        assertNull(matchLocalEpisode(file, episodes + episodes.first().copy(id = 950)))
    }

    @Test fun overlaySharesFeedIdentityStateSpeedAndLocalSourceAndListsUnmatchedEpisodes() {
        val subscribed = show(4, "No Dumb Questions").copy(settings = ShowSettings(speedStep = 15))
        val feed = episode(82, 4, "238 - Why Is It Loud?", 3_600_000).copy(position = 31_000, state = EpisodeState.InProgress)
        val linked = audio("No Dumb Questions - Why Is It Loud？.opus", duration = 3_610_000).episode
        val extra = audio("No Dumb Questions - Live bonus.opus").episode
        val local = audio("WAN Show - Hardware.opus").episode
        val result = mergeLocalPodcasts(PodcastCatalog(listOf(subscribed), listOf(feed)), listOf(linked, extra, local),
            mapOf(local.id to LocalEpisodeProgress(9000, EpisodeState.Played)))
        assertEquals(mapOf(linked.id to feed.id), result.links)
        assertEquals(3, result.catalog.episodes.size)
        val resolved = requireNotNull(result.catalog.episode(feed.id))
        assertEquals(linked.uri, resolved.localUri)
        assertEquals(linked.path, resolved.sourcePath)
        assertEquals(31_000L, resolved.position)
        assertEquals(EpisodeState.InProgress, resolved.state)
        assertEquals(15, result.catalog.show(resolved.showId)?.settings?.speedStep)
        assertTrue(resolved.filterItem(subscribed).downloaded)
        assertEquals(subscribed.id, result.catalog.episode(extra.id)?.showId)
        assertTrue(result.catalog.shows.single { it.title == "WAN Show" }.localOnly)
        assertEquals(EpisodeState.Played, result.catalog.episode(local.id)?.state)
    }

    @Test fun anExplicitYtdlnisLinkUsesTheNewCutAndKeepsFeedProgress() {
        val show = show(1, "No Dumb Questions")
        val episode = episode(82, show.id, "238 - Why Is It Loud?", 3_600_000)
            .copy(position = 31_000, state = EpisodeState.InProgress)
        val older = audio("No Dumb Questions - 238 - Why Is It Loud？.opus").episode
        val cut = audio("YouTube channel - Different title.opus", duration = 3_000_000).episode
        val result = mergeLocalPodcasts(PodcastCatalog(listOf(show), listOf(episode)), listOf(older, cut), emptyMap(),
            forcedLinks = mapOf(cut.id to episode.id))
        val linked = requireNotNull(result.catalog.episode(episode.id))
        assertEquals(cut.uri, linked.localUri)
        assertEquals(3_000_000L, linked.duration)
        assertEquals(episode.position, linked.position)
        assertEquals(episode.state, linked.state)
        assertEquals(listOf(show), result.catalog.shows)
        assertEquals(1, result.catalog.episodes.size)
    }

    @Test fun aSubscriptionChosenForALocalShowLinksEvenWhenItsNameDiffers() {
        val local = audio("WAN Show - Hardware.opus").episode
        val subscribed = show(5, "The WAN Show")
        val item = episode(99, subscribed.id, "Hardware", local.duration)
        val base = PodcastCatalog(listOf(subscribed), listOf(item))
        val result = mergeLocalPodcasts(base, listOf(local), emptyMap(), mapOf("wan show" to subscribed.id))
        assertEquals(listOf(subscribed), result.catalog.shows)
        assertEquals(1, result.catalog.episodes.size)
        assertEquals(99L, result.catalog.episode(local.id)?.id)
        assertEquals(5L, result.catalog.localShowLinks[podcastId("show", "wan show")])
        assertEquals(local.uri, result.catalog.episode(item.id)?.localUri)
    }

    @Test fun musicAndGenresRouteOnlyMusicAndSmartTypeExcludesLocalDownloads() {
        val file = audio("WAN Show - A.opus", tags = TrackMetadata(genre = "People & Blogs"))
        val song = audio("Song.opus", "Music/Rock", tags = TrackMetadata(genre = "Rock"))
        val books = audio("Book.m4b", audiobook = true)
        val tracks = listOf(file, song, books).filter { !it.audiobook && !downloader.selects(it.uri, it.path, it.folder) { false } }
        assertEquals(listOf(song), tracks)
        assertEquals(listOf("Rock"), tracks.mapNotNull { it.tags.genre }.distinct())
        val external = mergeLocalPodcasts(PodcastCatalog(), listOf(file.episode), emptyMap()).catalog
        val entries = tracks.map { FilterItem(FilterText(mapOf(TextField.Title to it.name, TextField.Genre to it.tags.genre)), MediaKind.Music) } +
            external.episodes.map { it.filterItem(external.show(it.showId)) }
        val smart = SmartPlaylist(FilterRuleSet(listOf(FilterRule.Type(setOf(MediaKind.Music)))), SmartSort())
        val result = evaluateSmartPlaylist(smart, entries, added,
            { it.text[TextField.Title].orEmpty() }, { it }, { EMPTY_STATS })
        assertEquals(1, result.size)
        assertEquals("rock", result.single().text[TextField.Genre])
    }

    private fun audio(name: String, folder: String? = "Download/ytdlns", duration: Long = 3_600_000,
        tags: TrackMetadata = TrackMetadata(), audiobook: Boolean = false,
    ) = LocalAudio("content://test/$name", folder?.let { "/storage/emulated/0/$it/$name" }, folder, name,
        tags, duration, added, audiobook)

    private fun show(id: Long, name: String) = PodcastShow(id, "https://example.test/$id", name, null, null, null, ShowSettings())
    private fun episode(id: Long, show: Long, title: String, duration: Long?) = PodcastEpisode(
        id, show, title, "https://example.test/episode", "", added, duration, null, null, null, null, EpisodeState.New, 0, null, null, false,
    )
}
