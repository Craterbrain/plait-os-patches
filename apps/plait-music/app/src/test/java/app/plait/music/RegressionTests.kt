package app.plait.music

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException

/** Local regression tests with no additional test framework dependency. */
internal object RegressionTests {
    @JvmStatic
    fun main(args: Array<String>) {
        restoresTheCorrectOccurrenceAfterFiltering()
        fallsBackForLegacyOrMismatchedQueueIndexes()
        rejectsPrivateAndSiblingPaths()
        preservesLiteralPercentEscapesInPaths()
        limitsPlaylistInput()
        propagatesPlaylistReadCancellation()
        keepsExportMetadataOnOneLine()
        playlistUndoPreservesOtherEdits()
        countsOnlyKnownAlbums()
        val added = PlaylistFormatTests.run() + PlaybackLogicTests.run() + MusicFormattingTests.run()
        println("${9 + added} JVM regression tests passed (9 existing, $added new)")
    }

    private fun restoresTheCorrectOccurrenceAfterFiltering() {
        val saved = ResumePoint("a", 12, listOf("missing", "a", "b", "a"), queueIndex = 3)
        check(saved.restoreQueue { it.takeUnless { id -> id == "missing" } } == (listOf("a", "b", "a") to 2))
    }

    private fun fallsBackForLegacyOrMismatchedQueueIndexes() {
        val saved = ResumePoint("a", 12, listOf("b", "a", "a"))
        check(saved.restoreQueue { it } == (listOf("b", "a", "a") to 1))
        check(saved.copy(queueIndex = 0).restoreQueue { it } == saved.restoreQueue { it })
        check(saved.restoreQueue { it.takeUnless { id -> id == "a" } } == null)
    }

    private fun rejectsPrivateAndSiblingPaths() {
        val root = File("/storage/shared")
        check(isSharedPlaylistPath(root.resolve("Music/list.m3u"), root))
        check(isSharedPlaylistPath(root.resolve("Android/media/app/list.m3u"), root))
        check(!isSharedPlaylistPath(root.resolve("Android/data/app/list.m3u"), root))
        check(!isSharedPlaylistPath(root.resolve("Android/obb/app/list.m3u"), root))
        check(!isSharedPlaylistPath(root.resolve("android/DATA/app/list.m3u"), root))
        check(!isSharedPlaylistPath(root.resolve("Android/sandbox/app/list.m3u"), root))
        check(!isSharedPlaylistPath(File("/storage/shared-backup/list.m3u"), root))
        check(!isSharedPlaylistPath(File("/data/user/0/app/list.m3u"), root))
    }

    private fun preservesLiteralPercentEscapesInPaths() {
        check(playlistPathParts("C:\\Music\\Song%20Title.mp3") == listOf("music", "song%20title.mp3"))
        check(playlistPathParts("/Music/Song Title.mp3") == listOf("music", "song title.mp3"))
    }

    private fun limitsPlaylistInput() {
        check(readPlaylistText(ByteArrayInputStream("\uFEFF#EXTM3U\n".toByteArray())) {} == "#EXTM3U\n")
        val limit = 8 * 1024 * 1024
        check(readPlaylistText(ByteArrayInputStream(ByteArray(limit))) {}.length == limit)
        check(runCatching { readPlaylistText(ByteArrayInputStream(ByteArray(limit + 1))) {} }.exceptionOrNull() is IOException)
    }

    private fun propagatesPlaylistReadCancellation() {
        val cancellation = CancellationException()
        val failure = runCatching {
            readPlaylistText(ByteArrayInputStream(byteArrayOf())) { throw cancellation }
        }.exceptionOrNull()
        check(failure === cancellation)
    }

    private fun keepsExportMetadataOnOneLine() {
        check(m3uLine("Artist\r\nTitle\nLive") == "Artist  Title Live")
    }
    private fun playlistUndoPreservesOtherEdits() {
        val removed = Playlist(1, "Removed", emptyList())
        val renamed = Playlist(2, "New name", listOf("track"))
        val added = Playlist(3, "Added", emptyList())
        val latest = listOf(renamed, added)
        val restored = latest.restorePlaylist(removed, index = 1)
        check(restored == listOf(renamed, removed, added))
        check(restored.restorePlaylist(removed, index = 1) === restored)
    }

    private fun countsOnlyKnownAlbums() {
        check(countAlbums(sequenceOf(-1, 7, 7, 9, -1)) == 2)
        check(countAlbums(sequenceOf(-1, -1)) == 0)
    }

}
