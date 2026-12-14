package app.plait.listen

import org.junit.Assert.*
import org.junit.Test

class BookCoversTest {
    @Test fun parsesAudiobooksAndEbooksAndRequestsSixHundredPixelArt() {
        val data = """
            {"results":[
              {"wrapperType":"audiobook","collectionId":95,"collectionName":"The book","artistName":"The author",
               "artworkUrl100":"https://example.test/a/100x100bb.jpg"},
              {"wrapperType":"track","kind":"ebook","trackId":96,"trackName":"The ebook","artistName":"Another author",
               "artworkUrl100":"https://example.test/b/100x100bb.jpg"},
              {"kind":"ebook","trackId":97,"trackName":"Ebook with large art","artworkUrl600":"https://example.test/large.jpg"},
              {"kind":"song","trackId":98,"trackName":"Unrelated","artworkUrl100":"https://example.test/song.jpg"},
              {"kind":"ebook","trackId":99,"trackName":"No image","artworkUrl100":"file:///etc/example.jpg"}
            ]}
        """.trimIndent().toByteArray()
        val audio = parseAppleCandidates(data, AppleEntity.Book).single()
        assertEquals(95L, audio.id)
        assertEquals("The book", audio.metadata.title)
        assertEquals("The author", audio.metadata.artist)
        assertEquals("https://example.test/a/600x600bb.jpg", audio.image)
        val ebooks = parseAppleCandidates(data, AppleEntity.Ebook)
        assertEquals(listOf(96L, 97L, 99L), ebooks.map { it.id })
        assertEquals("Another author", ebooks[0].metadata.artist)
        assertEquals("https://example.test/b/600x600bb.jpg", ebooks[0].image)
        assertEquals("https://example.test/large.jpg", ebooks[1].image)
        assertNull(ebooks[2].image)
    }

    @Test fun coverPrecedenceIsCustomThenAppleThenEmbeddedThenFolder() {
        assertEquals("custom", preferredBookCover("custom", "apple", "embedded", "folder", "placeholder"))
        assertEquals("apple", preferredBookCover(null, "apple", "embedded", "folder", "placeholder"))
        assertEquals("embedded", preferredBookCover(null, null, "embedded", "folder", "placeholder"))
        assertEquals("folder", preferredBookCover(null, null, null, "folder", "placeholder"))
        assertEquals("placeholder", preferredBookCover(null, null, null, null, "placeholder"))
        assertNull(preferredBookCover<String>(null, null, null, null))
    }

    @Test fun squareCropCentersBothOrientationsAndCapsTheDecodedImage() {
        assertEquals(SquareCrop(2000, 1000, 500, 0, 1000), squareCrop(4800, 2400))
        assertEquals(SquareCrop(1000, 2000, 0, 500, 1000), squareCrop(2400, 4800))
        assertEquals(SquareCrop(815, 600, 107, 0, 600), squareCrop(815, 600))
        assertEquals(SquareCrop(600, 600, 0, 0, 600), squareCrop(600, 600))
        val panorama = squareCrop(100_000, 2_000)
        assertEquals(4000, panorama.width)
        assertEquals(panorama.height, panorama.side)
        assertEquals((panorama.width - panorama.side) / 2, panorama.left)
        assertThrows(IllegalArgumentException::class.java) { squareCrop(0, 100) }
    }
}
