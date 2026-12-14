package app.plait.listen

import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.KeyGenerator
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AbsIntegrationTest {
    @get:Rule val temp = TemporaryFolder()

    private fun http(): AbsHttp {
        val url = System.getenv("ABS_TEST_URL")
        assumeTrue("Set ABS_TEST_URL to a throwaway Audiobookshelf instance.", !url.isNullOrBlank())
        return AbsHttp(requireNotNull(absBase(url.orEmpty())))
    }

    private val username get() = System.getenv("ABS_TEST_USERNAME") ?: "root"
    private val password get() = System.getenv("ABS_TEST_PASSWORD") ?: "fixture-only-test"
    private val device get() = "plait-test-${UUID.randomUUID()}"
    private fun libraries(client: AbsClient) = client.libraries().map(::AbsLibrary)
    private fun fixture(client: AbsClient, title: String): AbsItem {
        val rows = libraries(client).flatMap { client.items(it.id, 0) }
        val wanted = rows.first { it.getJSONObject("media").getJSONObject("metadata").getString("title") == title }
        return absCatalog("test", listOf(client.item(wanted.getString("id")))).books.single()
    }

    @Test fun loginListDirectPlaySyncCloseRotateAndLogoutAgainstServer() {
        val http = http()
        val client = AbsClient(http)
        assertEquals("2.38.0", client.discover().getString("serverVersion"))
        val login = client.login(username, password)
        try {
            val libraries = libraries(client)
            assertTrue(libraries.any(AbsLibrary::podcast))
            val book = fixture(client, "Chapter Fixture")
            val multi = fixture(client, "Multipart Fixture")
            assertEquals(2, multi.tracks.size)
            val podcast = libraries.first { it.podcast }
            val podcastItems = client.items(podcast.id, 0).map { client.item(it.getString("id")) }
            val episodes = absCatalog("test", podcastItems).episodes
            assertEquals(2, episodes.size)
            assertTrue(client.get("/api/libraries/${podcast.id}/recent-episodes").has("episodes"))
            val sample = client.play(book.key.item, null, device)
            val tracks = absTracks(sample.getJSONArray("audioTracks"))
            assertEquals(book.tracks, tracks)
            assertEquals(0, sample.getInt("playMethod"))
            val stream = client.openMedia(absEndpoint(http.base, tracks.single().path), "bytes=0-31")
            try {
                assertEquals(206, stream.responseCode)
                assertEquals(32, stream.inputStream.use { it.readBytes() }.size)
            } finally {
                stream.disconnect()
            }
            client.sync(sample.getString("id"), 3_000, book.duration, 1_000, close = false)
            val progress = client.progress().single { it.getString("libraryItemId") == book.key.item }
            assertEquals(3.0, progress.getDouble("currentTime"), 0.0)
            client.sync(sample.getString("id"), 3_500, book.duration, 500, close = true)

            val episode = episodes.first()
            val episodeSession = client.play(episode.key.item, episode.key.episode, device)
            assertEquals(1, episodeSession.getJSONArray("audioTracks").length())
            client.sync(episodeSession.getString("id"), 2_000, episode.duration, 500, close = true)

            client.credentials.change(login.tokens.copy(access = "forced-expiry"))
            assertTrue(client.libraries().isNotEmpty())
            val rotated = requireNotNull(client.credentials.current())
            assertNotEquals(login.tokens.refresh, rotated.refresh)
            client.logout()
            assertThrows(AbsHttpError::class.java) {
                http.request("POST", "/auth/refresh", headers = mapOf("x-refresh-token" to rotated.refresh))
            }.also { assertEquals(401, it.status) }
        } finally {
            client.logout()
        }
    }

    @Test fun uploadsAnOfflineSessionAndKeepsNewerRemoteProgress() {
        val client = AbsClient(http())
        client.login(username, password)
        try {
            val book = fixture(client, "Multipart Fixture")
            val now = System.currentTimeMillis()
            val id = UUID.randomUUID().toString()
            val recent = AbsOfflineSession(id, book, now - 10_000, AbsProgress(5_000, now, false), 3_000)
            client.localSession(recent.payload(device))
            val remote = client.progress().single { it.getString("libraryItemId") == book.key.item }
            assertEquals(5.0, remote.getDouble("currentTime"), 0.0)
            val stale = recent.copy(id = UUID.randomUUID().toString(), progress = AbsProgress(1_000, now - 20_000, false))
            client.localSession(stale.payload(device))
            assertEquals(5.0, client.progress().single { it.getString("libraryItemId") == book.key.item }.getDouble("currentTime"), 0.0)
        } finally {
            client.logout()
        }
    }

    @Test fun expiredRefreshFallsBackToStoredPasswordAndPlaybackSyncRecovers() {
        val http = http()
        val seconds = System.getenv("ABS_TEST_REFRESH_EXPIRY_SECONDS")?.toLongOrNull()
        assumeTrue("Set ABS_TEST_REFRESH_EXPIRY_SECONDS to the container's REFRESH_TOKEN_EXPIRY.", seconds != null && seconds in 1..30)
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val vault = AbsSecretFiles(temp.newFolder(), AbsKeySource { key }, File::readBytes, File::writeBytes, { it.delete() })
        vault.write("fixture", "password", http.base.toString(), password)
        val retries = AtomicInteger()
        val client = AbsClient(http, password = {
            retries.incrementAndGet()
            vault.read("fixture", "password", http.base.toString())?.let { username to it }
        })
        val login = client.login(username, password)
        try {
            val book = fixture(client, "Chapter Fixture")
            val session = client.play(book.key.item, null, device).getString("id")
            Thread.sleep((requireNotNull(seconds) + 2) * 1000)
            client.credentials.change(login.tokens.copy(access = "forced-expiry"))
            client.sync(session, 4_000, book.duration, 2_000, close = false)
            assertEquals(1, retries.get())
            val progress = client.progress().single { it.getString("libraryItemId") == book.key.item }
            assertEquals(4.0, progress.getDouble("currentTime"), 0.0)
            client.sync(session, 4_000, book.duration, 0, close = true)
        } finally {
            client.logout()
            vault.wipe("fixture", http.base.toString())
        }
    }
}
