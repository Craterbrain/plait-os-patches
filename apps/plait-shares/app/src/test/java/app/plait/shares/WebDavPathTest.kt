package app.plait.shares

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebDavPathTest {
    @Test fun pathEncodingRoundTripsUnicodeAndReservedCharacters() {
        val path = "/café/文 📁/a+b?c#d%2F/"
        val encoded = "/caf%C3%A9/%E6%96%87%20%F0%9F%93%81/a%2Bb%3Fc%23d%252F/"
        assertEquals(encoded, Dav.encodePath(path))
        assertEquals(path, davHrefPath(encoded))
        assertEquals(path, davHrefPath("https://nas$encoded?ignored=yes#fragment"))
    }

    @Test fun keepsEmptyPathSegmentsAndRejectsNonPathHrefs() {
        assertEquals("", Dav.encodePath(""))
        assertEquals("/a//b/", Dav.encodePath("/a//b/"))
        assertEquals("/", davHrefPath("/"))
        assertEquals("relative/child", davHrefPath("relative/child"))
        assertNull(davHrefPath("mailto:someone@example.com"))
        assertNull(davHrefPath("/file%2fchild"))
    }

    @Test fun requestUsesExplicitOriginAndEncodesRootAndNestedNames() {
        val server = Server("::1", 8080, protocol = Protocol.WEBDAV, tls = false)
        assertEquals("http://[::1]:8080/", Dav.request(server, "").build().url.toString())
        assertEquals("http://[::1]:8080/dir/x%2By%23z",
            Dav.request(server, "/dir/x+y#z").build().url.toString())
    }
}
