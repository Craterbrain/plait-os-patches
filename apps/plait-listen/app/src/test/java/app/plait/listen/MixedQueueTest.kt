package app.plait.listen

import org.junit.Assert.*
import org.junit.Test

class MixedQueueTest {
    private val music = QueueOwner(MediaKind.Music, "song")
    private val book = QueueOwner(MediaKind.Book, "book")
    private val episode = QueueOwner(MediaKind.Podcast, "-23")
    private val partOne = QueueItemRef(book, "part one")
    private val partTwo = QueueItemRef(book, "part two", 28_000)
    private val podcast = QueueItemRef(episode, "podcast:-23", 94_000)
    private val song = QueueItemRef(music, "song")

    private fun insert(
        existing: List<QueueItemRef>, added: List<QueueItemRef>, current: Int, next: Boolean,
        shuffle: List<Int> = existing.indices.toList(),
    ): List<QueueItemRef> {
        val at = if (next) current + 1 else existing.size
        val all = existing.toMutableList().apply { addAll(at, added) }
        return queueInsertionOrder(shuffle, at, added.size, current.takeIf { next }).map(all::get)
    }

    @Test fun appendEpisodeAfterMusicAndAfterBookParts() {
        assertEquals(listOf(song, song.copy(mediaId = "other"), podcast),
            insert(listOf(song, song.copy(mediaId = "other")), listOf(podcast), current = 0, next = false))
        assertEquals(listOf(partOne, partTwo, podcast),
            insert(listOf(partOne, partTwo), listOf(podcast), current = 0, next = false))
    }

    @Test fun appendRemainingBookPartsFromBookmark() {
        val remaining = listOf(partTwo, QueueItemRef(book, "part three"))
        val queue = insert(listOf(song, podcast), remaining, current = 0, next = false)
        assertEquals(listOf(song, podcast) + remaining, queue)
        assertEquals(28_000L, queue[2].start)
    }

    @Test fun playEpisodeAndBookNextWithAndWithoutShuffle() {
        val second = song.copy(mediaId = "second")
        val third = song.copy(mediaId = "third")
        val musicQueue = listOf(song, second, third)
        for (added in listOf(listOf(podcast), listOf(partOne, partTwo))) {
            assertEquals(listOf(song) + added + listOf(second, third),
                insert(musicQueue, added, current = 0, next = true))
            assertEquals(listOf(third, song) + added + listOf(second),
                insert(musicQueue, added, current = 0, next = true, shuffle = listOf(2, 0, 1)))
        }
        assertEquals(listOf(partOne, podcast, partTwo),
            insert(listOf(partOne, partTwo), listOf(podcast), current = 0, next = true))
    }

    @Test fun duplicatesAndMoveExistingBookOrEpisodeNext() {
        assertTrue(alreadyQueued(listOf(song.owner, partOne.owner), partTwo.owner))
        assertTrue(alreadyQueued(listOf(podcast.owner), episode))
        assertFalse(alreadyQueued(listOf(QueueOwner(MediaKind.Music, "-23")), episode))
        assertEquals(listOf(0, 2, 3, 1, 4), placeQueueItems(listOf(0, 1, 2, 3, 4), listOf(2, 3), after = 0))
        assertEquals(listOf(4, 0, 2, 3, 1), placeQueueItems(listOf(4, 3, 0, 1, 2), listOf(2, 3), after = 0))
        assertEquals(listOf(2, 0, 3, 1), placeQueueItems(listOf(2, 0, 1, 3), listOf(3), after = 0))
    }

    @Test fun moveAndUndoTouchOnlyTheSelectedBookParts() {
        val original = listOf(partOne, song, podcast, partTwo)
        val selected = listOf(0, 3)
        val order = placeQueueItems(original.indices.toList(), selected, after = 2)
        val queue = original.toMutableList()
        val moves = queueMoves(order, selected.toSet())
        assertTrue(moves.size <= selected.size)
        moves.forEach { (from, to) -> queue.add(to, queue.removeAt(from)) }
        assertEquals(listOf(song, podcast, partOne, partTwo), queue)

        val reverse = original.indices.map(order::indexOf)
        queueMoves(reverse, selected.mapTo(hashSetOf(), order::indexOf)).forEach { (from, to) ->
            queue.add(to, queue.removeAt(from))
        }
        assertEquals(original, queue)
    }

    @Test fun undoRemovesOnlyItsBatchEvenAfterQueueReorder() {
        val tokens = listOf(null, "book", "episode", null, "book")
        assertEquals(listOf(4, 1), queueUndoIndices(tokens, "book"))
        assertEquals(listOf(2), queueUndoIndices(tokens, "episode"))
        assertTrue(queueUndoIndices(tokens, "old operation").isEmpty())
    }

    @Test fun mixedSnapshotRoundTripsOrderCurrentPositionAndShuffle() {
        val snapshot = MixedQueue(listOf(song, partTwo, podcast, song), 1, 40_000, listOf(3, 1, 2, 0), repeat = 2)
        assertEquals(snapshot, MixedQueue.decode(snapshot.encode()))
        assertNull(MixedQueue.decode("content://media/audio/1\ncontent://media/audio/2"))
        assertNull(MixedQueue.decode(snapshot.copy(current = 4).encode()))
    }

    @Test fun normalPlaylistReferencesKeepEveryBookPartAndLocalEpisodeId() {
        for (ref in listOf(partOne, partTwo.copy(start = 0), podcast.copy(start = 0))) {
            assertEquals(ref, spokenPlaylistRef(ref.playlistId()))
        }
        assertNull(spokenPlaylistRef("content://media/external/audio/media/32"))
    }

    @Test fun fabOnlyShowsPauseForTheActiveItemThatWantsToPlay() {
        assertTrue(showsPlaybackPause(episode, episode, playRequested = true))
        assertFalse(showsPlaybackPause(episode, episode, playRequested = false))
        assertFalse(showsPlaybackPause(episode, music, playRequested = true))
        assertFalse(showsPlaybackPause(episode, null, playRequested = false))
        assertTrue(showsPlaybackPause(book, partTwo.owner, playRequested = true))
    }
}
