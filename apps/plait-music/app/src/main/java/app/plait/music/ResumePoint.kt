package app.plait.music

import android.content.Context
import androidx.core.content.edit
import androidx.media3.common.Player
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext

/** Where playback stopped: the song, the position in it and the queue around it, for resuming after a restart. */
internal data class ResumePoint(
    val trackId: String,
    val position: Long,
    val queue: List<String> = emptyList(),
    val queueIndex: Int = -1,
) {
    fun positionFor(track: Track): Long =
        if (track.duration > 0 && position >= track.duration) 0 else position

    fun <T> restoreQueue(find: (String) -> T?): Pair<List<T>, Int>? {
        val preferred = queueIndex.takeIf { queue.getOrNull(it) == trackId }
        val result = mutableListOf<T>()
        var index = -1
        queue.forEachIndexed { originalIndex, id ->
            val track = find(id) ?: return@forEachIndexed
            if (id == trackId && (index == -1 || originalIndex == preferred)) index = result.size
            result += track
        }
        return if (index >= 0) result to index else null
    }

    companion object {
        /** Queue writes go one at a time off the main thread; a long queue is a few hundred kilobytes. */
        private val writer = Executors.newSingleThreadExecutor()
        private val queueDispatcher = writer.asCoroutineDispatcher()

        private fun queueFile(context: Context) = File(context.filesDir, "queue.txt")

        suspend fun read(context: Context): ResumePoint? = withContext(queueDispatcher) {
            val preferences = context.getSharedPreferences("playback", Context.MODE_PRIVATE).all
            val trackId = preferences["track"] as? String ?: return@withContext null
            val queue = try {
                queueFile(context).readLines().filter { it.isNotBlank() }
            } catch (_: IOException) {
                emptyList()
            }
            fromPreferences(trackId, preferences, queue)
        }

        internal fun fromPreferences(trackId: String, preferences: Map<String, *>, queue: List<String>): ResumePoint {
            val position = (preferences["position"] as? Long ?: 0).coerceAtLeast(0)
            return ResumePoint(trackId, position, queue, preferences["queueIndex"] as? Int ?: -1)
        }

        fun clear(context: Context) {
            context.getSharedPreferences("playback", Context.MODE_PRIVATE).edit {
                remove("track")
                remove("position")
                remove("queueIndex")
            }
        }

        fun save(context: Context, player: Player) {
            val trackId = player.currentMediaItem?.mediaId ?: return
            val position = if (player.playbackState == Player.STATE_ENDED) 0L else player.currentPosition
            context.getSharedPreferences("playback", Context.MODE_PRIVATE).edit {
                putString("track", trackId)
                putLong("position", position.coerceAtLeast(0))
                putInt("queueIndex", player.currentMediaItemIndex)
            }
        }

        fun saveQueue(context: Context, player: Player) {
            val ids = List(player.mediaItemCount) { player.getMediaItemAt(it).mediaId }
            val app = context.applicationContext
            writer.execute {
                val target = queueFile(app)
                val temp = File(target.parentFile, target.name + ".tmp")
                try {
                    temp.writeText(ids.joinToString("\n"))
                    if (!temp.renameTo(target)) throw IOException("Couldn’t replace the queue file")
                } catch (e: IOException) {
                    android.util.Log.w("ResumePoint", "Couldn’t save the playback queue", e)
                } finally {
                    temp.delete()
                }
            }
        }
    }
}
