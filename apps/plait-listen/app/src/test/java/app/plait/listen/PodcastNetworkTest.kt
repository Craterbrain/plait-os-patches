package app.plait.listen

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class PodcastNetworkTest {
    @Test fun requestsUseGenericAgentAndSendValidatorsOnlyToTheFeedThatIssuedThem() = runBlocking {
        data class Request(val path: String, val agent: String?, val etag: String?, val modified: String?,
            val authorization: String? = null, val cookie: String? = null, val refreshToken: String? = null)
        val requests = ConcurrentLinkedQueue<Request>()
        val updated = "Tue, 2 Jan 2024 09:10:11 GMT"
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val headers = it.requestHeaders
                val request = Request(it.requestURI.path, headers.getFirst("User-Agent"),
                    headers.getFirst("If-None-Match"), headers.getFirst("If-Modified-Since"),
                    headers.getFirst("Authorization"), headers.getFirst("Cookie"), headers.getFirst("x-refresh-token"))
                requests.add(request)
                when {
                    request.path == "/subscribe" -> {
                        it.responseHeaders.set("Location", "/feed")
                        it.sendResponseHeaders(302, -1)
                    }
                    request.etag == "\"example\"" -> it.sendResponseHeaders(304, -1)
                    else -> {
                        val bytes = "<rss version=\"2.0\"><channel><title>Test</title></channel></rss>".toByteArray()
                        it.responseHeaders.set("ETag", "\"example\"")
                        it.responseHeaders.set("Last-Modified", updated)
                        it.sendResponseHeaders(200, bytes.size.toLong())
                        it.responseBody.write(bytes)
                    }
                }
            }
        }
        server.start()
        try {
            val base = "http://127.0.0.1:${server.address.port}"
            val rejected = runCatching { PodcastNetwork.fetch("$base/subscribe", httpsOnly = true) }
            org.junit.Assert.assertTrue(rejected.exceptionOrNull() is java.io.IOException)
            org.junit.Assert.assertTrue(requests.isEmpty())
            val first = PodcastNetwork.fetch("$base/subscribe")
            assertNotNull(first.bytes)
            assertEquals(FeedValidators("$base/feed", "\"example\"", updated), first.validators)
            val second = PodcastNetwork.fetch("$base/subscribe", first.validators)
            assertNull(second.bytes)
            assertEquals(first.validators, second.validators)
            assertEquals(listOf(
                Request("/subscribe", listenUserAgent, null, null),
                Request("/feed", listenUserAgent, null, null),
                Request("/subscribe", listenUserAgent, null, null),
                Request("/feed", listenUserAgent, "\"example\"", updated),
            ), requests.toList())
        } finally {
            server.stop(0)
        }
    }
}
