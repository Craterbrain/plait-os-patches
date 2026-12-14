package app.plait.listen

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteException
import android.util.Log
import java.util.concurrent.Executors
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal data class BookState(
    val partId: String? = null,
    val offset: Long = 0,
    val speedStep: Int = 10,
    val skipSilence: Boolean = false,
    val finished: Boolean = false,
    val lastPlayed: Long? = null,
) {
    val speed get() = speedStep / 10f
}

internal class BookStore private constructor(context: Context) {
    private val database = ListenDatabase.get(context)
    private val writer = Executors.newSingleThreadExecutor()
    private val state = MutableStateFlow<Map<String, BookState>?>(null)
    val states = state.asStateFlow()

    init {
        reload()
    }

    private fun reload() = write {
        try {
            state.value = database.bookStates()
        } catch (e: SQLiteException) {
            state.value = emptyMap()
            throw e
        }
    }

    fun savePosition(id: String, partId: String, offset: Long, lastPlayed: Long, finished: Boolean, complete: () -> Unit = {}) {
        update(id, complete) {
            put("part_id", partId)
            put("position", offset.coerceAtLeast(0))
            put("last_played", lastPlayed)
            put("finished", finished)
        }
    }

    fun setFinished(id: String) = update(id) { put("finished", true) }

    fun setOptions(id: String, speedStep: Int, skipSilence: Boolean) = update(id) {
        put("speed_step", speedStep)
        put("skip_silence", skipSilence)
    }

    private fun update(id: String, complete: () -> Unit = {}, fill: ContentValues.() -> Unit) {
        val values = ContentValues().apply(fill)
        write {
            try {
                val updated = database.updateBook(id, values)
                state.update { it?.plus(id to updated) }
            } finally {
                complete()
            }
        }
    }

    private fun write(action: () -> Unit) {
        writer.execute {
            try {
                action()
            } catch (e: SQLiteException) {
                Log.e("BookStore", "Could not access audiobook state", e)
            }
        }
    }

    companion object {
        @Volatile private var instance: BookStore? = null

        fun get(context: Context): BookStore = instance ?: synchronized(this) {
            instance ?: BookStore(context.applicationContext).also { instance = it }
        }
    }
}
