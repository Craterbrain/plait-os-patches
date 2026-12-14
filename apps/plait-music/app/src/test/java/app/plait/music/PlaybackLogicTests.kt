package app.plait.music

internal object PlaybackLogicTests {
    fun run(): Int {
        val tests = listOf(
            ::restoresLegacyAndMalformedPreferences,
            ::keepsValidStoredPositionAndIndex,
            ::handlesEmptyAndFullyFilteredQueues,
            ::restoresLastDuplicateInLargeQueue,
            ::clampsPlaylistRestoreIndex,
            ::insertsTracksAfterCurrentInShuffleOrder,
            ::appendsTracksInShuffleOrder,
        )
        tests.forEach { it() }
        return tests.size
    }

    private fun restoresLegacyAndMalformedPreferences() {
        val queue = listOf("other", "song", "song")
        val legacy = ResumePoint.fromPreferences("song", emptyMap<String, Any>(), queue)
        check(legacy == ResumePoint("song", 0, queue))
        check(legacy.restoreQueue { it } == (queue to 1))
        check(ResumePoint.fromPreferences("song", mapOf("position" to "120", "queueIndex" to 2L), queue) == legacy)
        check(ResumePoint.fromPreferences("song", mapOf("position" to Long.MIN_VALUE), queue) == legacy)
    }

    private fun keepsValidStoredPositionAndIndex() {
        val queue = listOf("song", "song")
        val point = ResumePoint.fromPreferences("song", mapOf<String, Any>("position" to Long.MAX_VALUE, "queueIndex" to 1), queue)
        check(point.position == Long.MAX_VALUE)
        check(point.restoreQueue { it } == (queue to 1))
    }

    private fun handlesEmptyAndFullyFilteredQueues() {
        check(ResumePoint("song", 0).restoreQueue { it } == null)
        check(ResumePoint("song", 0, listOf("song")).restoreQueue<String> { null } == null)
    }

    private fun restoresLastDuplicateInLargeQueue() {
        val queue = List(100_000) { if (it % 2 == 0) "song" else "missing" }
        val point = ResumePoint("song", 0, queue, queueIndex = 99_998)
        val result = checkNotNull(point.restoreQueue { it.takeIf { id -> id == "song" } })
        check(result.first.size == 50_000)
        check(result.second == 49_999)
        check(point.copy(queueIndex = Int.MAX_VALUE).restoreQueue { it }?.second == 0)
    }

    private fun clampsPlaylistRestoreIndex() {
        val existing = Playlist(1, "Existing", listOf("song"))
        val restored = Playlist(2, "Restored", emptyList())
        val playlists = listOf(existing)
        check(playlists.restorePlaylist(restored, Int.MIN_VALUE) == listOf(restored, existing))
        check(playlists.restorePlaylist(restored, Int.MAX_VALUE) == listOf(existing, restored))
        check(emptyList<Playlist>().restorePlaylist(restored, Int.MAX_VALUE) == listOf(restored))
    }

    private fun insertsTracksAfterCurrentInShuffleOrder() {
        val order = listOf(3, 1, 0, 2)
        val result = shuffledOrderAfterInsert(order, at = 2, count = 2, after = 1)
        check(result.contentEquals(intArrayOf(5, 1, 2, 3, 0, 4)))
    }

    private fun appendsTracksInShuffleOrder() {
        val order = listOf(2, 0, 1)
        check(shuffledOrderAfterInsert(order, at = 3, count = 2, after = null)
            .contentEquals(intArrayOf(2, 0, 1, 3, 4)))
        check(shuffledOrderAfterInsert(order, at = 3, count = 0, after = null)
            .contentEquals(order.toIntArray()))
        check(shuffledOrderAfterInsert(emptyList(), at = 0, count = 1, after = null)
            .contentEquals(intArrayOf(0)))
    }
}
