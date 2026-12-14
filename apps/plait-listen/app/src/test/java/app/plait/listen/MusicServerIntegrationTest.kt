package app.plait.listen

import java.util.UUID
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class MusicServerIntegrationTest {
    private fun http(variable: String): AbsHttp {
        val address = System.getenv(variable)
        assumeTrue("Set $variable for the throwaway server.", !address.isNullOrBlank())
        return AbsHttp(requireNotNull(absBase(address.orEmpty())))
    }
    private fun user(prefix: String) = System.getenv("${prefix}_TEST_USERNAME") ?: "root"
    private fun password(prefix: String) = System.getenv("${prefix}_TEST_PASSWORD") ?: "fixture-only-music"
    private val device = "plait-test-${UUID.randomUUID()}"

    private fun scan(client: MusicProtocol): List<MusicRow> = buildList {
        for (library in client.libraries()) {
            val marker = client.index(library.id, null) { addAll(it) }
            assertNotNull(marker)
        }
    }

    private fun verify(client: MusicProtocol, tracks: List<MusicRow>) {
        assertTrue(tracks.size >= 3)
        val first = tracks.first()
        val second = tracks.first { it.id != first.id }
        client.stream(first.id, StreamQuality.Original, "bytes=0-63").let { connection ->
            try {
                val bytes = connection.inputStream.use { it.readNBytes(64) }
                assertEquals(64, bytes.size)
                assertTrue(connection.contentType.startsWith("audio/") || connection.contentType == "application/octet-stream")
            } finally { connection.disconnect() }
        }
        client.stream(first.id, StreamQuality.Low, null).let { connection ->
            try { assertEquals(64, connection.inputStream.use { it.readNBytes(64) }.size) }
            finally { connection.disconnect() }
        }
        val session = UUID.randomUUID().toString().replace("-", "")
        client.report(MusicReport(first.id, PlayReport.Start, 0, false, session))
        client.report(MusicReport(first.id, PlayReport.Progress, 5_000, true, session))
        client.report(MusicReport(first.id, PlayReport.Played, 7_000, false, session))
        client.report(MusicReport(first.id, PlayReport.Stop, 8_000, true, session))
        client.favourite(first.id, true)
        try {
            val marked = scan(client).first { it.id == first.id }
            assertTrue(marked.favourite)
            assertTrue(marked.plays > first.plays)
        } finally { client.favourite(first.id, false) }
        val name = "Listen fixture ${UUID.randomUUID()}"
        val id = client.createPlaylist(name, listOf(first.id, second.id))
        try {
            assertEquals(listOf(first.id, second.id), client.playlist(id).songs)
            client.replacePlaylist(id, listOf(first.id, second.id), listOf(second.id, first.id))
            assertEquals(listOf(second.id, first.id), client.playlist(id).songs)
            client.replacePlaylist(id, listOf(second.id, first.id), listOf(second.id))
            assertEquals(listOf(second.id), client.playlist(id).songs)
            client.replacePlaylist(id, listOf(second.id), listOf(second.id, first.id))
            assertEquals(listOf(second.id, first.id), client.playlist(id).songs)
            client.renamePlaylist(id, "$name renamed")
            assertEquals("$name renamed", client.playlist(id).name)
            assertTrue(client.playlists().any { it.id == id })
        } finally { client.deletePlaylist(id) }
    }

    @Test fun jellyfinLoginStreamReportingFavouritePlaylistAndLogout() {
        val transport = http("JELLYFIN_TEST_URL")
        var persisted: String? = null
        val client = JellyfinProtocol(transport, device, persist = { persisted = it })
        val login = client.login(user("JELLYFIN"), password("JELLYFIN"))
        assertEquals("10.11.11", login.version)
        assertNotNull(persisted)
        try {
            verify(client, scan(client))
            val changed = mutableListOf<MusicRow>()
            val library = client.libraries().first().id
            client.index(library, java.time.Instant.now().plusSeconds(60).toString()) { changed.addAll(it) }
            assertTrue(changed.isEmpty())
            assertTrue(client.search("Fixture", library).isNotEmpty())
            if (client.quickEnabled()) {
                val quickDevice = "$device-quick"
                val quick = JellyfinProtocol(transport, quickDevice)
                val code = quick.quickStart()
                try {
                    assertNull(quick.quickCheck(code))
                    transport.request("POST", "/QuickConnect/Authorize?code=${absEncode(code.code)}",
                        headers = mapOf("Authorization" to jellyHeader(device, "Android", login.token)))
                    assertEquals(login.userId, quick.quickCheck(code)?.userId)
                    assertTrue(quick.libraries().isNotEmpty())
                } finally { quick.logout() }
            }
        } finally { client.logout() }
        assertNull(persisted)
        assertThrows(AbsHttpError::class.java) {
            transport.request("GET", "/UserViews", headers = mapOf("Authorization" to jellyHeader(device, "Android", login.token)))
        }.also { assertEquals(401, it.status) }
    }

    @Test fun jellyfinCountsOnePlayAndKeepsTheRangeRepresentation() {
        val transport = http("JELLYFIN_TEST_URL")
        val client = JellyfinProtocol(transport, device)
        client.login(user("JELLYFIN"), password("JELLYFIN"))
        try {
            val first = scan(client).first()
            val session = UUID.randomUUID().toString().replace("-", "")
            client.report(MusicReport(first.id, PlayReport.Start, 0, false, session))
            client.report(MusicReport(first.id, PlayReport.Played, 7_000, false, session))
            client.report(MusicReport(first.id, PlayReport.Stop, 14_000, false, session))
            assertEquals(first.plays + 1, scan(client).first { it.id == first.id }.plays)
            var policy = StreamQuality.Original
            val quality = MusicStreamQuality { policy }
            val key = MusicKey("jelly", first.id)
            fun read(range: String): Pair<String, ByteArray> {
                val connection = client.stream(first.id, quality.forItem(key), range)
                return try {
                    assertEquals(206, connection.responseCode)
                    connection.contentType to connection.inputStream.use { it.readNBytes(64) }
                } finally { connection.disconnect() }
            }
            val firstRange = read("bytes=0-63")
            policy = StreamQuality.Low
            val reopened = read("bytes=64-127")
            assertEquals(firstRange.first, reopened.first)
            assertEquals(64, reopened.second.size)
            assertFalse(firstRange.second.contentEquals(reopened.second))
            assertEquals(StreamQuality.Low, MusicStreamQuality { policy }.forItem(key))
        } finally { client.logout() }
    }

    @Test fun navidromeFormPostStreamScrobbleFavouriteRatingAndPlaylist() {
        val transport = http("SUBSONIC_TEST_URL")
        val client = SubsonicProtocol(transport, { SubAuth(user("SUBSONIC"), password("SUBSONIC")) })
        val login = client.login()
        assertTrue(login.version.startsWith("0.65.0"))
        assertTrue("formPost" in login.extensions)
        val tracks = scan(client)
        verify(client, tracks)
        val library = client.libraries().first().id
        val first = client.index(library, null) {}
        val changed = mutableListOf<MusicRow>()
        assertEquals(first, client.index(library, first) { changed.addAll(it) })
        assertTrue(changed.isEmpty())
        assertTrue(client.search("Fixture", library).isNotEmpty())
        val song = tracks.first()
        client.radio(song.id, RadioSeed.Song)
        song.albumId?.let { client.radio(it, RadioSeed.Album) }
        song.artistId?.let { client.radio(it, RadioSeed.Artist) }
        val id = song.id
        client.rating(id, 4)
        try { assertEquals(4, scan(client).first { it.id == id }.rating) }
        finally { client.rating(id, 0); client.logout() }
        assertThrows(AbsHttpError::class.java) { client.libraries() }.also { assertEquals(401, it.status) }
    }
}
