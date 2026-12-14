package app.plait.listen

import android.os.Bundle
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player

private const val BATCH = "app.plait.listen.queue.batch"
private const val START = "app.plait.listen.queue.start"
private const val SPEED = "app.plait.listen.queue.speed"
private const val SILENCE = "app.plait.listen.queue.silence"

internal val MediaItem.queueOwner: QueueOwner get() = when {
    bookId != null -> QueueOwner(MediaKind.Book, requireNotNull(bookId))
    episodeId != null -> QueueOwner(MediaKind.Podcast, episodeId.toString())
    else -> QueueOwner(MediaKind.Music, mediaId)
}

internal val MediaItem.queueBatch get() = mediaMetadata.extras?.getString(BATCH)
internal val MediaItem.queuedStart get() = mediaMetadata.extras?.getLong(START) ?: 0L
internal val MediaItem.queuedSpeed get() = mediaMetadata.extras?.getInt(SPEED, 10) ?: 10
internal val MediaItem.queuedSilence get() = mediaMetadata.extras?.getBoolean(SILENCE) == true

internal fun MediaItem.forQueue(batch: String, start: Long, speed: Int, silence: Boolean): MediaItem {
    val extras = Bundle(mediaMetadata.extras ?: Bundle.EMPTY).apply {
        putString(BATCH, batch)
        putLong(START, start)
        putInt(SPEED, speed)
        putBoolean(SILENCE, silence)
    }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

internal fun Player.queueItems() = List(mediaItemCount, ::getMediaItemAt)

internal fun Player.shuffleOrder(): List<Int> {
    val timeline = currentTimeline
    return buildList {
        var index = timeline.getFirstWindowIndex(true)
        while (index != C.INDEX_UNSET && size < timeline.windowCount) {
            add(index)
            index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true)
        }
    }
}

internal fun MediaItem.queueRef() = QueueItemRef(queueOwner, mediaId, queuedStart)

internal fun Player.isMixedQueue(): Boolean {
    val current = currentMediaItem ?: return false
    val book = current.bookId
    val episode = current.episodeId
    return (0 until mediaItemCount).any { index ->
        val item = getMediaItemAt(index)
        item.queueBatch != null || item.bookId != book || item.episodeId != episode
    }
}

internal fun Player.indexOfBookPart(book: Audiobook, part: Int): Int? {
    val mediaId = book.parts.getOrNull(part)?.id ?: return null
    return (0 until mediaItemCount).firstOrNull {
        val item = getMediaItemAt(it)
        item.bookId == book.id && item.mediaId == mediaId
    }
}
