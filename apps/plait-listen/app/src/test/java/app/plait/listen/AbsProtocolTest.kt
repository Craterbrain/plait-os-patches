package app.plait.listen

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class AbsProtocolTest {
    private fun fixture(name: String) = JSONObject(javaClass.getResource("/abs-2.38.0/$name.json")!!.readText())
    private val old = AbsTokens("expired", "first")
    private val next = AbsTokens("access", "rotated")

    @Test fun serverTrackTimesCannotOverflowMediaOffsets() {
        val excessive = org.json.JSONArray("""[{"contentUrl":"/audio","startOffset":8.0e12,"duration":8.0e12}]""")
        assertTrue(absTracks(excessive).isEmpty())
        val tracks = listOf(AbsTrack("/1", 0, 1000, "audio/mpeg"), AbsTrack("/2", 1000, 2000, "audio/mpeg"))
        val chapters = org.json.JSONArray("""[{"start":1.5,"end":2.5,"title":"Second"}]""")
        assertEquals(listOf(AbsChapter("Second", 1, 500L, 1500L)), absChapters(chapters, tracks))
    }

    @Test fun realServerFixturesMapBooksPodcastEpisodesAndPartRelativeChapters() {
        val catalog = absCatalog("fixture-server", listOf(fixture("chapter-fixture"), fixture("multipart-fixture"), fixture("fixture")))
        val book = catalog.books.first { it.title == "Chapter Fixture" }
        assertEquals(8_000L, book.duration)
        assertEquals(listOf(0L, 4_000L), book.chapters.map { it.start })
        assertEquals(listOf("First", "Second"), book.chapters.map { it.title })
        val multi = catalog.books.first { it.title == "Multipart Fixture" }
        assertEquals(listOf(0L, 8_000L), multi.tracks.map { it.offset })
        assertEquals(1 to 1_000L, multi.part(9_000))
        assertEquals(listOf(0 to 0L, 1 to 0L), multi.chapters.map { it.part to it.start })
        assertEquals(2, catalog.episodes.size)
        assertTrue(catalog.episodes.all { it.key.showId == catalog.shows.single().key.showId && it.tracks.size == 1 })
        assertEquals(multi.key to "1", AbsKey.source(multi.key.uri("1")))
        assertTrue(catalog.books.flatMap { it.tracks }.all { it.mime in absMimeTypes })
        assertTrue(catalog.episodes.flatMap { it.tracks }.all { it.mime in absMimeTypes })
    }

    @Test fun refusesOtherOriginsTokenUrlsAndDifferentCertificatePins() {
        val base = URI("https://abs.example:1443/shelf")
        assertEquals("https://abs.example:1443/shelf/api/token-free", absEndpoint(base, "/shelf/api/token-free").toString())
        for (address in listOf("http://abs.example:1443/a", "https://abs.example/a", "https://evil.example:1443/a", "/a?token=secret")) {
            assertThrows(java.io.IOException::class.java) { absEndpoint(base, address) }
        }
        val pin = absFingerprint("first".toByteArray())
        assertTrue(acceptAbsPin(pin, pin))
        assertFalse(acceptAbsPin(pin, absFingerprint("second".toByteArray())))
        assertFalse(acceptAbsPin(null, pin))
    }

    @Test fun refreshIsSingleFlightAndPersistsTheRotationBeforeRetrying() {
        val sends = CountDownLatch(6)
        val calls = AtomicInteger()
        var stored: AbsTokens? = null
        val client = AbsCredentialSession(old, { stored = it }, exchange = {
            assertEquals(old.refresh, it)
            calls.incrementAndGet()
            next
        })
        val pool = Executors.newFixedThreadPool(6)
        try {
            val futures = List(6) {
                pool.submit<String> {
                    client.authorized { access ->
                        if (access == old.access) {
                            sends.countDown()
                            check(sends.await(5, TimeUnit.SECONDS))
                            throw AbsHttpError(401)
                        }
                        assertEquals(next, stored)
                        access
                    }
                }
            }
            futures.forEach { assertEquals(next.access, it.get(5, TimeUnit.SECONDS)) }
            assertEquals(1, calls.get())
            assertEquals(next.refresh, client.current()?.refresh)
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun ordersRefreshThenPasswordThenPromptAndOnlyRetriesOnce() {
        val steps = mutableListOf<String>()
        val client = AbsCredentialSession(old, { steps.add("persist") },
            exchange = { steps.add("refresh"); throw AbsHttpError(401) },
            relogin = { steps.add("password"); next }, rejected = { steps.add("prompt") })
        assertEquals(next.access, client.authorized {
            steps.add("request")
            if (it == old.access) throw AbsHttpError(401)
            it
        })
        assertEquals(listOf("request", "refresh", "password", "persist", "request"), steps)

        steps.clear()
        val rejected = AbsCredentialSession(old, { steps.add("wipe") },
            exchange = { steps.add("refresh"); throw AbsHttpError(401) },
            relogin = { steps.add("password"); throw AbsHttpError(401) }, rejected = { steps.add("prompt") })
        assertThrows(AbsHttpError::class.java) { rejected.authorized { throw AbsHttpError(401) } }
        assertEquals(listOf("refresh", "password", "wipe", "prompt"), steps)
        assertNull(rejected.current())
    }

    @Test fun proactiveRefreshUsesJwtExpiryAndKeysNeverRefresh() {
        fun jwt(expiry: Long) = "header.${Base64.getUrlEncoder().encodeToString("""{"exp":$expiry}""".toByteArray())}.signature"
        val soon = AbsTokens(jwt(150), "refresh")
        val calls = AtomicInteger()
        val client = AbsCredentialSession(soon, {}, exchange = { calls.incrementAndGet(); next })
        client.maintain(1)
        assertEquals(0, calls.get())
        client.maintain(31_000)
        assertEquals(1, calls.get())
        val api = AbsCredentialSession(null, {}, exchange = { error("refresh called") },
            relogin = { error("login called") }, apiKey = { "key" }, rejected = { calls.incrementAndGet() })
        api.maintain()
        assertThrows(AbsHttpError::class.java) { api.authorized { assertEquals("key", it); throw AbsHttpError(401) } }
        assertEquals(2, calls.get())
    }

    @Test fun progressUsesNewestTimestampAndOfflinePayloadHasAbsoluteTimes() {
        val old = AbsProgress(9_000, 4, false)
        val new = AbsProgress(15_000, 8, true)
        assertEquals(new, absNewest(old, new))
        assertEquals(new, absNewest(new, old))
        val book = absCatalog("fixture-server", listOf(fixture("multipart-fixture"))).books.single()
        val data = AbsOfflineSession("session", book, 3, new, 6_000).payload("device")
        assertEquals(book.key.item, data.getString("libraryItemId"))
        assertEquals(8, data.getLong("updatedAt"))
        assertEquals(15.0, data.getDouble("currentTime"), 0.0)
        assertEquals(6, data.getLong("timeListening"))
        assertEquals(3, data.getInt("playMethod"))
    }
}
