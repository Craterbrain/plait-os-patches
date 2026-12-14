package app.plait.listen

import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class MusicServerProtocolTest {
    private fun fixture(name: String) = JSONObject(javaClass.getResource("/music-servers/$name.json")!!.readText())

    @Test fun reportsDiscardPermanentRejectionsAndKeepRetryableFailures() {
        for (status in listOf(400, 403, 404, 405, 410, 422)) assertTrue(permanentMusicReportFailure(status))
        for (status in listOf(401, 408, 425, 429, 500, 503)) assertFalse(permanentMusicReportFailure(status))
    }

    @Test fun corruptAndRejectedReportsDoNotPreventLaterSessionsFromUploading() {
        val removed = mutableListOf<String>()
        val sent = mutableListOf<String>()
        val retry = replayMusicReports(listOf("corrupt", "permanent", "transient", "same-session", "ok"), read = { id ->
            if (id == "corrupt") decodeMusicReport("[][".toByteArray()) else
                MusicReport(id, PlayReport.Start, 0, false, if (id == "same-session") "transient" else id)
        }, remove = { removed += it }, report = {
            sent += it.id
            when (it.id) {
                "permanent" -> throw AbsHttpError(422)
                "transient" -> throw AbsHttpError(503)
            }
        })
        assertTrue(retry)
        assertEquals(listOf("corrupt", "permanent", "ok"), removed)
        assertEquals(listOf("permanent", "transient", "ok"), sent)
    }

    @Test fun keptPlaylistContinuesAfterAnUnavailableTrack() = kotlinx.coroutines.runBlocking {
        val downloaded = mutableListOf<String>()
        assertTrue(syncKeptTracks(listOf("first", "missing", "last"), { true }) {
            if (it == "missing") throw java.io.IOException()
            downloaded += it
        })
        assertEquals(listOf("first", "last"), downloaded)
    }

    @Test fun aFinishingDownloadDoesNotReplaceCurrentByteStream() {
        val key = AbsKey("server", "song")
        var available: java.io.File? = null
        val source = MediaPeriodFile { _, _ -> available }
        assertNull(source.forTrack(key, 0))
        val download = java.io.File("download.audio")
        available = download
        assertNull(source.forTrack(key, 0))
        assertEquals(download, source.forTrack(key, 1))
    }

    @Test fun missingSubsonicPasswordMarksTheServerForSignIn() {
        var rejected = 0
        assertThrows(AbsHttpError::class.java) { requireSubsonicAuth({ null }, false) { rejected++ } }
        assertThrows(AbsHttpError::class.java) { requireSubsonicAuth({ null }, true) { rejected++ } }
        assertEquals(1, rejected)
        assertEquals("getSimilarSongs", subRadioAction(RadioSeed.Song))
        assertEquals("getSimilarSongs", subRadioAction(RadioSeed.Album))
        assertEquals("getSimilarSongs2", subRadioAction(RadioSeed.Artist))
    }

    @Test fun incrementalCursorUsesServerClockWithOverlap() {
        val response = AbsResponse(byteArrayOf(), mapOf("date" to listOf("Mon, 7 Dec 2026 10:00:00 GMT")))
        assertEquals(Instant.parse("2026-12-07T09:59:55Z"), serverIndexTime(response))
        assertNull(serverIndexTime(AbsResponse(byteArrayOf(), emptyMap())))
    }

    @Test fun reopenedRangesStayOnTheSameQualityAndNewItemsChooseAgain() {
        var preferred = StreamQuality.Original
        val resolver = MusicStreamQuality { preferred }
        val first = MusicKey("server", "first")
        assertEquals(StreamQuality.Original, resolver.forItem(first))
        preferred = StreamQuality.Low
        assertEquals(StreamQuality.Original, resolver.forItem(first))
        assertEquals(StreamQuality.Low, resolver.forItem(MusicKey("server", "next")))
    }

    @Test fun departingPlayUsesItsOwnPositionAndSession() {
        val first = MusicKey("server", "first")
        val next = MusicReportContext(MusicKey("server", "next"), "next-session", false)
        val departed = MusicReportContext(first, "old-session", true)
        val report = requireNotNull(playedMusicReport(first, 7000L, next, departed))
        assertEquals("first", report.id)
        assertEquals(7000L, report.position)
        assertEquals("old-session", report.session)
        assertTrue(report.paused)
    }

    @Test fun stoppingOneJobDoesNotCancelAnother() {
        val runs = JobRuns()
        val sync = kotlinx.coroutines.Job()
        val download = kotlinx.coroutines.Job()
        runs.start(1, sync)
        runs.start(2, download)
        runs.stop(1)
        assertTrue(sync.isCancelled)
        assertFalse(download.isCancelled)
        runs.stop(2)
    }

    @Test fun mixedQueueWaitsForMediaStoreWhenPermissionIsGranted() {
        assertFalse(localMusicReady(granted = true, scanComplete = false, scanFailed = false))
        assertTrue(localMusicReady(granted = true, scanComplete = true, scanFailed = false))
        assertTrue(localMusicReady(granted = false, scanComplete = false, scanFailed = false))
    }

    @Test fun realFixturesMapTrackIdentityAlbumAndFormats() {
        val jelly = jellyTrack(fixture("jellyfin-10.11.11-track"), "library")
        val navidrome = subTrack(fixture("navidrome-0.65.0-track"), "folder")
        assertEquals("Fixture 1", jelly.title)
        assertEquals(jelly.title, navidrome.title)
        assertEquals("Fixture Artist", jelly.artist)
        assertEquals(jelly.artist, navidrome.artist)
        assertEquals("Fixture Album", jelly.album)
        assertEquals(jelly.album, navidrome.album)
        assertEquals(14_000L, navidrome.duration)
        assertTrue(jelly.duration in 14_000..14_500)
        assertEquals("mp3", jelly.format)
        assertEquals("mp3", navidrome.format)
        assertEquals(jelly, MusicRow.decode(jelly.encode()))
        assertEquals(navidrome, MusicRow.decode(navidrome.encode()))
        val extensions = fixture("navidrome-0.65.0-extensions").getJSONObject("subsonic-response")
            .getJSONArray("openSubsonicExtensions").objects().map { it.getString("name") }
        assertTrue("formPost" in extensions)
        assertTrue("apiKeyAuthentication" in extensions)
    }

    @Test fun apiAuthKeepsJellyfinTokenInHeaderAndUsesTheSubsonicMd5Vector() {
        val header = jellyHeader("install-id", "Phone \"test\"", "token-value")
        assertTrue(header.startsWith("MediaBrowser Client=\"Plait Listen\""))
        assertTrue(header.contains("Device=\"Phone test\""))
        assertTrue(header.contains("DeviceId=\"install-id\""))
        assertTrue(header.endsWith("Token=\"token-value\""))
        assertEquals("26719a1196d2a940705a59634eb18eab", subToken("sesame", "c19b2d"))
        val auth = SubAuth("demo", "sesame")
        val form = subRequest("getAlbum", listOf("id" to "a&b"), auth, "c19b2d", post = true)
        assertEquals("/rest/getAlbum.view", form.path)
        assertTrue(form.form!!.contains("id=a%26b"))
        assertTrue(form.form.contains("t=26719a1196d2a940705a59634eb18eab"))
        assertFalse(form.form.contains("sesame"))
        val stream = subRequest("stream", subStreamParams("file", StreamQuality.Original), auth, "another", post = false)
        assertNull(stream.form)
        assertTrue(stream.path.contains("format=raw"))
        assertTrue(stream.path.contains("s=another"))
        assertFalse(stream.toString().contains("another"))
        assertEquals(listOf("apiKey" to "key-value"), SubAuth("ignore", null, "key-value").parameters("unused"))
    }

    @Test fun paginationAndIndexCursorKeepOffsetsAndScheduleAFullSweepForRemovals() {
        val pages = mutableListOf<Pair<Int, Int>>()
        paginate(100) { offset, limit ->
            pages.add(offset to limit)
            if (offset < 200) 100 else 23
        }
        assertEquals(listOf(0 to 100, 100 to 100, 200 to 100), pages)
        val full = Instant.parse("2026-01-01T00:00:00Z").toEpochMilli()
        val cursor = MusicCursor("marker", full)
        assertEquals("marker", cursor.incremental(full + 60_000, false))
        assertNull(cursor.incremental(full + 86_400_000, false))
        assertNull(cursor.incremental(full + 60_000, true))
    }

    @Test fun deduplicatesOnlyMatchingTitleArtistAndDurationAndChoosesTheClosestFile() {
        val close = TrackIdentity("Résumé", "The Band", 180_100)
        val far = close.copy(duration = 176_999)
        val wrongArtist = close.copy(artist = "Other")
        val remote = TrackIdentity("resume", "the band", 182_000)
        val outside = remote.copy(duration = 182_101)
        val unknown = remote.copy(duration = 0)
        val linked = linkMusicDuplicates(listOf(far, wrongArtist, close), listOf(remote, outside, unknown), { it }, { it })
        assertEquals(mapOf(remote to close), linked)
    }

    @Test fun qualityProducesRawOrBoundedTranscodeAndPlaylistReplacementKeepsPrefix() {
        val raw = jellyStreamParams("user", "device", StreamQuality.Original).toMap()
        assertFalse(raw.containsKey("MaxStreamingBitrate"))
        assertTrue(raw.getValue("Container").contains("flac"))
        val opus = jellyStreamParams("user", "device", StreamQuality.Opus).toMap()
        assertEquals("opus", opus["AudioCodec"])
        assertEquals("128000", opus["MaxStreamingBitrate"])
        assertEquals("192", subStreamParams("file", StreamQuality.Medium).toMap()["maxBitRate"])
        assertEquals("mp3", subStreamParams("file", StreamQuality.Medium).toMap()["format"])
        assertEquals(1, commonPlaylistPrefix(listOf("a", "b", "c"), listOf("a", "c", "b")))
        assertEquals(2, commonPlaylistPrefix(listOf("a", "b"), listOf("a", "b", "c")))
    }

    @Test fun serverRatingAndFavouritesSeedFiltersWithoutDoubleCountingPlays() {
        val row = jellyTrack(fixture("jellyfin-10.11.11-track"), "library").copy(plays = 10, favourite = true)
        val local = FilterStats(plays = 4)
        assertEquals(FilterStats(plays = 10, rating = 5, rated = true), mergeServerMusicStats(row, ServerType.Jellyfin, local))
        val rated = local.copy(plays = 12, rating = 3, rated = true)
        assertEquals(rated, mergeServerMusicStats(row, ServerType.Jellyfin, rated))
        assertEquals(4L, mergeServerMusicStats(row.copy(rating = 4), ServerType.Subsonic, rated).rating)
    }

    @Test fun scrobbleThresholdIgnoresSeeksAndReportsOnlyOneQualifiedPlay() {
        val listening = TrackListening()
        assertNull(listening.listen(20_000, 100_000))
        assertEquals(HistoryEvent.Play, listening.listen(30_000, 100_000))
        assertNull(listening.listen(50_000, 100_000))
        val long = TrackListening()
        assertNull(long.listen(239_999, 800_000))
        assertEquals(HistoryEvent.Play, long.listen(1, 800_000))
        val event = MusicReport("id", PlayReport.Played, 240_000, false, "session", 7)
        assertEquals(event, MusicReport.read(event.json()))
    }
}
