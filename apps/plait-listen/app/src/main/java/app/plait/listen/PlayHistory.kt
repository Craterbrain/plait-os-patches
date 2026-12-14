package app.plait.listen

internal enum class HistoryEvent { Play, Skip }

/** Listening time for one visit to a queue entry. The caller supplies uninterrupted playback deltas. */
internal class TrackListening {
    private var listened = 0L
    private var counted = false

    fun listen(delta: Long, duration: Long): HistoryEvent? {
        listened += delta.coerceAtLeast(0)
        val threshold = if (duration > 0) minOf(duration / 2 + duration % 2, 240_000) else 240_000
        if (counted || listened < threshold) return null
        counted = true
        return HistoryEvent.Play
    }

    fun leave(position: Long, manually: Boolean): HistoryEvent? =
        HistoryEvent.Skip.takeIf { manually && !counted && listened > 0 && position in 0L until 30_000L }
}
