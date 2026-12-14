package app.plait.listen

import android.content.Context
import android.util.AtomicFile
import androidx.media3.common.Player
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Where playback stopped: the song, the position in it and the queue around it, for resuming after a restart.
 * [spoken] is the book or episode played on its own last (its position lives in the book and podcast stores,
 * local or Audiobookshelf); when set it wins over the music and mixed queues, which were played before it.
 */
internal data class ResumePoint(val trackId: String, val position: Long, val queue: List<String> = emptyList(), val mixed: MixedQueue? = null,
    val spoken: QueueOwner? = null) {
    fun positionFor(track: Track): Long =
        if (track.duration > 0 && position >= track.duration) 0 else position

    companion object {
        /** Queue writes go one at a time off the main thread; a long queue is a few hundred kilobytes. */
        private val writer = Executors.newSingleThreadExecutor()

        private fun queueFile(context: Context) = File(context.filesDir, "queue.txt")

        fun read(context: Context): ResumePoint? {
            val preferences = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
            val trackId = preferences.getString("track", null)
            val text = try {
                AtomicFile(queueFile(context)).openRead().bufferedReader().use { it.readText() }
            } catch (_: IOException) {
                ""
            }
            val mixed = MixedQueue.decode(text)?.let { snapshot ->
                val active = snapshot.items[snapshot.current]
                if (preferences.getString("mixedItem", null) == active.cursorKey(snapshot.current)) {
                    snapshot.copy(position = preferences.getLong("mixedPosition", snapshot.position).coerceAtLeast(0))
                } else snapshot
            }
            val spoken = if (preferences.getString("last", null) == "spoken") {
                val kind = MediaKind.entries.firstOrNull { it.name == preferences.getString("spokenKind", null) }
                val id = preferences.getString("spokenId", null)
                if (kind != null && kind != MediaKind.Music && id != null) QueueOwner(kind, id) else null
            } else null
            if (trackId == null && mixed == null && spoken == null) return null
            val legacy = if (text.startsWith("{")) emptyList() else text.lineSequence().filter(String::isNotBlank).toList()
            return ResumePoint(trackId.orEmpty(), preferences.getLong("position", 0).coerceAtLeast(0), legacy,
                mixed.takeIf { spoken == null }, spoken)
        }

        private fun QueueItemRef.cursorKey(index: Int) = "$index:${owner.kind}:${owner.id}:$mediaId"

        fun save(context: Context, player: Player) {
            val item = player.currentMediaItem ?: return
            val position = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition.coerceAtLeast(0)
            val preferences = context.getSharedPreferences("playback", Context.MODE_PRIVATE)
            val mixed = player.isMixedQueue()
            val owner = item.queueOwner.takeIf { item.isSpoken && !mixed }
            if (owner != null) {
                if (preferences.getString("last", null) != "spoken" || preferences.getString("spokenKind", null) != owner.kind.name ||
                    preferences.getString("spokenId", null) != owner.id
                ) preferences.edit().putString("last", "spoken").putString("spokenKind", owner.kind.name).putString("spokenId", owner.id).apply()
            } else if (preferences.getString("last", null) != "queue") preferences.edit().putString("last", "queue").apply()
            if (mixed) {
                preferences.edit().putString("mixedItem", item.queueRef().cursorKey(player.currentMediaItemIndex))
                    .putLong("mixedPosition", position).apply()
            }
            if (!item.preserveMusicResume) return
            preferences.edit()
                .putString("track", item.mediaId)
                .putLong("position", position)
                .apply()
        }

        fun saveQueue(context: Context, player: Player) {
            val items = player.queueItems()
            val index = player.currentMediaItemIndex
            val mixed = if (index in items.indices && player.isMixedQueue()) {
                MixedQueue(items.map { it.queueRef() }, index, player.currentPosition.coerceAtLeast(0),
                    player.shuffleOrder().takeIf { player.shuffleModeEnabled && it.size == items.size }, player.repeatMode)
            } else null
            val ids = if (player.currentMediaItem?.preserveMusicResume == true) items.map { it.mediaId } else null
            val app = context.applicationContext
            writer.execute {
                val file = AtomicFile(queueFile(app))
                if (mixed == null && ids == null) {
                    // A standalone book or episode must not replace a saved music-only queue.
                    try {
                        if (file.openRead().use { it.read() } == '{'.code) file.delete()
                    } catch (_: IOException) {
                        // Nothing to clear.
                    }
                    return@execute
                }
                try {
                    val output = file.startWrite()
                    try {
                        output.write((mixed?.encode() ?: ids.orEmpty().joinToString("\n")).toByteArray())
                        file.finishWrite(output)
                    } catch (e: IOException) {
                        file.failWrite(output)
                        throw e
                    }
                } catch (_: IOException) {
                    // Resuming falls back to the last saved queue or the library.
                }
            }
        }
    }
}
