package app.plait.shares

import java.io.File
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PendingSaveTest {
    @get:Rule val folder = TemporaryFolder()
    private val bytes = byteArrayOf(0, 1, -1, 7)

    @Test fun closeFailurePersistsExactBytesAndRetrySuccessClearsThem() {
        val store = PendingSaveStore(folder.root)
        val file = WholeFileUpload(0, truncate = true, StreamingReader { error("unexpected read") },
            download = { error("unexpected download") }, upload = { throw IOException("offline") })
        file.retainFailedSave = { store.retain(it, "share-id", "My share", "dir/file", "file", "destination") }
        file.write(0, bytes, 0, bytes.size)
        assertThrows(IOException::class.java) { file.flush() }
        assertTrue(store.all().isEmpty())
        assertThrows(IOException::class.java) { file.close() }

        val restarted = PendingSaveStore(folder.root)
        val save = restarted.all().single()
        assertEquals("share-id", save.shareId)
        assertEquals("dir/file", save.path)
        assertEquals("file", save.name)
        assertTrue(save.time > 0)
        assertEquals(PendingSaveStore.Retry.Saved, restarted.retry(save.id) { _, copy ->
            assertArrayEquals(bytes, copy.readBytes())
        })
        assertTrue(restarted.all().isEmpty())
    }

    @Test fun retryFailureKeepsTheCopyAndDiscardDeletesIt() {
        val scratch = folder.newFile().apply { writeBytes(bytes) }
        val store = PendingSaveStore(folder.root)
        val save = store.retain(scratch, "share-id", "My share", "file", "file", "destination")
        val failed = store.retry(save.id) { _, copy ->
            assertArrayEquals(bytes, copy.readBytes())
            throw IOException("still offline")
        }
        assertTrue(failed is PendingSaveStore.Retry.Failed)
        assertEquals(listOf(save.copy(retryFailed = true)), PendingSaveStore(folder.root).all())
        store.discard(save.id)
        assertTrue(store.all().isEmpty())
        assertTrue(folder.root.listFiles().orEmpty().isEmpty())
    }

    @Test fun successfulCloseDoesNotRetainScratch() {
        lateinit var scratch: File
        val file = WholeFileUpload(0, truncate = true, StreamingReader { error("unexpected read") },
            download = { error("unexpected download") }, upload = {
                scratch = it
                assertArrayEquals(bytes, it.readBytes())
            })
        file.retainFailedSave = { error("unexpected pending save") }
        file.write(0, bytes, 0, bytes.size)
        file.close()
        assertTrue(!scratch.exists())
    }
}
