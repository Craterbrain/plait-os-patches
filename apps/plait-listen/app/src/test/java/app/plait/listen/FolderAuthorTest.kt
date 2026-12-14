package app.plait.listen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FolderAuthorTest {
    @Test fun authorFolderUnderAudiobooks() {
        assertEquals("J.K. Rowling", folderAuthor("/storage/emulated/0/Audiobooks/J.K. Rowling/Harry Potter and the Chamber of Secrets, Book 2/Harry Potter and the Chamber of Secrets, Book 2.m4b"))
        assertEquals("Eric Nylund", folderAuthor("/storage/emulated/0/Books/Eric Nylund/Halo/First Strike/01.mp3"))
    }

    @Test fun noGuessWithoutTheLayout() {
        assertNull(folderAuthor("/storage/emulated/0/Audiobooks/Some Book/file.m4b"))
        assertNull(folderAuthor("/storage/emulated/0/Audiobooks/file.m4b"))
        assertNull(folderAuthor("/storage/emulated/0/Download/Author/Title/file.m4b"))
        assertNull(folderAuthor(null))
    }
}
