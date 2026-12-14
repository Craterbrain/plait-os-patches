package app.plait.listen

import java.io.IOException
import java.security.cert.CertificateException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class AuditInputTest {
    @Test fun spoofedDownloadIdCannotReconcileUnrelatedEpisodes() {
        val episode = PodcastEpisode(1, 1, "Episode", "https://example.test/episode", "", null, null, null, null,
            null, null, EpisodeState.New, 0, 42, null, false)
        val episodes = listOf(episode, episode.copy(id = 2, downloadId = 43), episode.copy(id = 3, downloadId = null))
        assertEquals(emptyList<PodcastEpisode>(), downloadReconciliationItems(episodes, 99))
        assertEquals(emptyList<PodcastEpisode>(), downloadReconciliationItems(episodes, -1))
        assertEquals(listOf(episode), downloadReconciliationItems(episodes, 42))
    }

    @Test fun wrongCertificateIsRejectedEvenIfPlatformWouldTrustIt() {
        val roots = trustManager(null).acceptedIssuers.filter { it.publicKey.algorithm == "RSA" }
        val actual = roots.first()
        val different = roots.first { it != actual }
        val platform = trustManager(null)
        platform.checkServerTrusted(arrayOf(actual), "RSA")
        val pin = absFingerprint(different.encoded)
        assertThrows(CertificateException::class.java) {
            checkAbsCertificate(pin, actual.encoded) { platform.checkServerTrusted(arrayOf(actual), "RSA") }
        }
        checkAbsCertificate(absFingerprint(actual.encoded), actual.encoded) {
            error("Pin should stand in for platform trust")
        }
    }

    @Test fun invalidUnpinnedCertificateIsRejectedByPlatform() {
        val roots = trustManager(null).acceptedIssuers.filter { it.publicKey.algorithm == "RSA" }
        val actual = roots.first()
        val other = roots.first { it != actual && it.subjectX500Principal != actual.issuerX500Principal }
        val store = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("other-root", other)
        }
        val platform = trustManager(store)
        assertThrows(CertificateException::class.java) {
            checkAbsCertificate(null, actual.encoded) { platform.checkServerTrusted(arrayOf(actual), "RSA") }
        }
    }

    private fun trustManager(store: java.security.KeyStore?): javax.net.ssl.X509TrustManager =
        javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(store)
        }.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().single()

    @Test fun oauthAcceptsOnlyOnePendingCallback() {
        var now = 1000L
        val gate = OAuthReturn { now }
        gate.begin("expected")
        assertNull(gate.accept("plaitlisten://oauth?state=other&code=result"))
        assertNull(gate.accept("plaitlisten://oauth?state=expected&code=result#extra"))
        assertEquals("result", gate.accept("plaitlisten://oauth?state=expected&code=result"))
        assertNull(gate.accept("plaitlisten://oauth?state=expected&code=result"))
        gate.begin("next")
        now += 301_000
        assertNull(gate.accept("plaitlisten://oauth?state=next&code=result"))
    }

    @Test fun playlistSniffsContentsAndCapsInput() {
        assertEquals(listOf(Entry("Music/song.mp3", null)), parsePlaylist("Music/song.mp3".toByteArray(), "a.m3u").second)
        assertEquals(listOf(Entry("x.opus", "Episode")),
            parsePlaylist("[playlist]\nFile1=x.opus\nTitle1=Episode".toByteArray(), null).second)
        assertThrows(IOException::class.java) { parsePlaylist("<html>no playlist</html>".toByteArray(), "a.m3u") }
        assertThrows(IOException::class.java) { parsePlaylist(ByteArray(2 * 1024 * 1024 + 1), "a.m3u") }
    }

    @Test(timeout = 60_000) fun seededXmlAndPlaylistInputs() {
        val inputs = listOf("odd-rss.xml", "atom.xml", "subscriptions.opml")
        for ((i, name) in inputs.withIndex()) {
            seededMutations(520 + i, resource("/podcasts/$name")) { bytes ->
                refuseInvalidInput {
                    val parser = org.kxml2.io.KXmlParser().apply {
                        setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, true)
                        setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_DOCDECL, false)
                        setInput(bytes.inputStream(), null)
                    }
                    if (i == 2) readOpml(parser) else readPodcastFeed(parser, "https://example.test/feed")
                }
            }
        }
        val playlists = listOf("#EXTM3U\n#EXTINF:91,Song\nMusic/song.mp3", "[playlist]\nFile1=x.opus\nTitle1=Episode")
        for ((i, source) in playlists.withIndex()) {
            seededMutations(530 + i, source.toByteArray()) { refuseInvalidInput { parsePlaylist(it, "list.m3u") } }
        }
    }

    @Test(timeout = 60_000) fun seededJsonInputs() {
        val chapters = """{"chapters":[{"startTime":1.25,"title":"First"},{"startTime":42,"toc":false}]}"""
        val sponsors = """[{"videoID":"A1234567890","segments":[{"segment":[1,2],"category":"sponsor","actionType":"skip","videoDuration":120}]}]"""
        val apple = """{"results":[{"wrapperType":"track","kind":"song","trackId":55,"trackName":"A","artistName":"B"}]}"""
        seededMutations(540, chapters.toByteArray()) { parsePodcastChapters(it, "https://example.test/ch", 120_000) }
        seededMutations(541, sponsors.toByteArray()) { parseSponsorResponse(it, "A1234567890", 120_000) }
        seededMutations(542, apple.toByteArray()) { refuseInvalidInput { parseAppleCandidates(it, AppleEntity.Song) } }
        seededMutations(543, resource("/abs-2.38.0/multipart-fixture.json")) {
            refuseInvalidInput { absCatalog("server", listOf(AbsResponse(it, emptyMap()).json())) }
        }
        seededMutations(544, resource("/music-servers/jellyfin-10.11.11-track.json")) {
            refuseInvalidInput { jellyTrack(AbsResponse(it, emptyMap()).json(), "library") }
        }
        seededMutations(545, resource("/music-servers/navidrome-0.65.0-track.json")) {
            refuseInvalidInput { subTrack(AbsResponse(it, emptyMap()).json(), "folder") }
        }
    }

    @Test(timeout = 60_000) fun seededNotesFilterChapterAndFilenameInputs() {
        val html = """<head>hidden</head><p>Notes <img src="https://example.test/a"></p><a href="/notes">Link</a>"""
        assertEquals("""<p>Notes </p><a href="/notes">Link</a>""", podcastNotesHtml(html))
        seededMutations(550, html.toByteArray()) { podcastNotesHtml(it.toString(Charsets.UTF_8)) }
        seededMutations(551, """artist:"one two" -downloaded added:>2mo genre:rock""".toByteArray()) {
            parseFilter(it.toString(Charsets.UTF_8))
        }
        seededMutations(552, "Show - 238 - Why？ Then what： [A1234567890].opus".toByteArray()) {
            val text = it.toString(Charsets.UTF_8)
            youtubeVideoId(text)
            videoTitle(text, "Show")
            matchYouTubeVideos(text, "Show", null, 1_000_000, listOf(YouTubeVideo("A1234567890", text, 1_000_000)))
            LocalAudio("content://media/1", null, null, text, TrackMetadata(), null, null).episode
            relativePodcastPath(text)
            SponsorCategory.chapter(text)
        }
    }

    @Test fun wrappedSecretsAreRedactedAndCredentialQueryKeysAreDecoded() {
        val response = AbsResponse("fixture-secret".toByteArray(), mapOf("Set-Cookie" to listOf("fixture-secret")))
        org.junit.Assert.assertFalse(response.toString().contains("fixture-secret"))
        val base = java.net.URI("https://example.test")
        assertThrows(IOException::class.java) { absEndpoint(base, "/cover?%74oken=fixture-secret") }
        org.junit.Assert.assertTrue(java.net.URI("/audio?%61pi_key=fixture-secret").hasQueryName(setOf("api_key")))
    }

    @Test fun deeplyNestedPlaylistAndServerJsonAreRefused() {
        val nested = ("[".repeat(64) + "]".repeat(64))
        assertThrows(org.json.JSONException::class.java) { PlaylistJson.decode(nested) }
        assertThrows(IOException::class.java) { AbsResponse(nested.toByteArray(), emptyMap()).json() }
    }

    @Test fun relativeMonthsUseTheCurrentZoneAcrossDst() {
        val instant = java.time.Instant.parse("2024-03-31T17:00:00Z").toEpochMilli()
        val month = DatePeriod(1, AgeUnit.Months)
        assertEquals(java.time.Instant.parse("2024-02-29T18:00:00Z").toEpochMilli(),
            month.cutoff(instant, java.time.ZoneId.of("America/New_York")))
        assertEquals(java.time.Instant.parse("2024-02-29T17:00:00Z").toEpochMilli(),
            month.cutoff(instant, java.time.ZoneOffset.UTC))
    }

    private fun resource(path: String): ByteArray = javaClass.getResourceAsStream(path)!!.use { it.readBytes() }
}
