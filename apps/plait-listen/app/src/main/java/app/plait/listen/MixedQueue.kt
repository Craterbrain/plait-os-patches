package app.plait.listen

import org.json.JSONArray
import org.json.JSONObject

internal data class QueueOwner(val kind: MediaKind, val id: String)

internal val QueueOwner.spoken get() = kind != MediaKind.Music

internal data class QueueItemRef(
    val owner: QueueOwner,
    val mediaId: String,
    val start: Long = 0,
)

internal data class MixedQueue(
    val items: List<QueueItemRef>,
    val current: Int,
    val position: Long,
    val shuffle: List<Int>? = null,
    val repeat: Int = 0,
) {
    fun encode(): String = JSONObject().apply {
        put("version", 1)
        put("current", current)
        put("position", position)
        put("repeat", repeat)
        if (shuffle != null) put("shuffle", JSONArray(shuffle))
        put("items", JSONArray(items.map { item ->
            JSONObject().put("kind", item.owner.kind.name).put("owner", item.owner.id)
                .put("id", item.mediaId).put("start", item.start)
        }))
    }.toString()

    companion object {
        fun decode(text: String): MixedQueue? = runCatching {
            val root = JSONObject(text)
            if (root.getInt("version") != 1) return null
            val array = root.getJSONArray("items")
            val items = List(array.length()) { index ->
                val item = array.getJSONObject(index)
                QueueItemRef(
                    QueueOwner(MediaKind.valueOf(item.getString("kind")), item.getString("owner")),
                    item.getString("id"), item.optLong("start").coerceAtLeast(0),
                )
            }
            val current = root.getInt("current")
            if (current !in items.indices) return null
            val shuffle = root.optJSONArray("shuffle")?.let { ranks ->
                List(ranks.length(), ranks::getInt).takeIf { it.sorted() == items.indices.toList() }
            }
            MixedQueue(items, current, root.getLong("position").coerceAtLeast(0), shuffle, root.optInt("repeat"))
        }.getOrNull()
    }
}

internal fun alreadyQueued(existing: List<QueueOwner>, requested: QueueOwner): Boolean = requested in existing

internal fun queueUndoIndices(batches: List<String?>, undoBatch: String): List<Int> =
    batches.indices.reversed().filter { batches[it] == undoBatch }

internal fun showsPlaybackPause(target: QueueOwner, current: QueueOwner?, playRequested: Boolean): Boolean =
    target == current && playRequested

/** Move the selected indices together, preserving their order, after the current item or to the end. */
internal fun placeQueueItems(order: List<Int>, selected: List<Int>, after: Int?): List<Int> {
    val selectedSet = selected.toHashSet()
    val remainder = order.filterNot(selectedSet::contains).toMutableList()
    val position = if (after == null) remainder.size else remainder.indexOf(after) + 1
    remainder.addAll(position, selected)
    return remainder
}

internal fun queueInsertionOrder(order: List<Int>, at: Int, size: Int, after: Int?): List<Int> {
    val existing = order.map { if (it >= at) it + size else it }
    return placeQueueItems(existing + (at until at + size), (at until at + size).toList(), after)
}

internal fun QueueItemRef.playlistId(): String = when (owner.kind) {
    MediaKind.Music -> mediaId
    MediaKind.Podcast -> "podcast:${owner.id}"
    MediaKind.Book -> "book-part:" + JSONArray(listOf(owner.id, mediaId)).toString()
}

internal fun spokenPlaylistRef(id: String): QueueItemRef? = when {
    id.startsWith("podcast:") -> id.substringAfter(':').toLongOrNull()?.let {
        QueueItemRef(QueueOwner(MediaKind.Podcast, it.toString()), id)
    }
    id.startsWith("book-part:") -> runCatching {
        val parts = JSONArray(id.substringAfter(':'))
        QueueItemRef(QueueOwner(MediaKind.Book, parts.getString(0)), parts.getString(1))
    }.getOrNull()
    else -> null
}

internal fun isSpokenPlaylistId(id: String): Boolean = id.startsWith("podcast:") || id.startsWith("book-part:")

/** Reach a target order without moving the current item or any other unselected item. */
internal fun queueMoves(target: List<Int>, selected: Set<Int>): List<Pair<Int, Int>> {
    val order = target.indices.toMutableList()
    var anchor: Int? = null
    return buildList {
        for (item in target.asReversed()) {
            if (item in selected) {
                val from = order.indexOf(item)
                val before = anchor?.let(order::indexOf) ?: order.size
                val to = if (from < before) before - 1 else before
                if (from != to) {
                    add(from to to)
                    order.add(to, order.removeAt(from))
                }
            }
            anchor = item
        }
    }
}
