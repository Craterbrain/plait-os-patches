package app.plait.listen

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Track IDs are the same MediaStore content URIs used by the queue and playlists. */
internal class ListenDatabase private constructor(context: Context) :
    SQLiteOpenHelper(context, "listen.db", null, ListenSchema.VERSION) {

    private val filterRevision = MutableStateFlow(0L)
    val filterChanges = filterRevision.asStateFlow()
    private val detailsRevision = MutableStateFlow(0L)
    val detailsChanges = detailsRevision.asStateFlow()

    fun detailsChanged() {
        detailsRevision.update { it + 1 }
    }

    fun filterStats(checkActive: () -> Unit): Map<String, FilterStats> {
        val db = readableDatabase
        val events = db.rawQuery("SELECT track_id, played_at FROM play_events ORDER BY track_id, played_at", null).use { cursor ->
            buildMap<String, MutableList<Long>> {
                while (cursor.moveToNext()) {
                    checkActive()
                    getOrPut(cursor.getString(0)) { mutableListOf() }.add(cursor.getLong(1))
                }
            }
        }
        return db.rawQuery(
            """
            SELECT ids.track_id, COALESCE(h.play_count, 0), COALESCE(h.skip_count, 0),
                   COALESCE(r.stars, 0), h.date_added, h.last_played, h.last_skipped, r.track_id IS NOT NULL
            FROM (SELECT track_id FROM play_history UNION SELECT track_id FROM ratings) AS ids
            LEFT JOIN play_history h ON h.track_id = ids.track_id
            LEFT JOIN ratings r ON r.track_id = ids.track_id
            """.trimIndent(), null,
        ).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    checkActive()
                    put(cursor.getString(0), FilterStats(
                        plays = cursor.getLong(1), skips = cursor.getLong(2), rating = cursor.getLong(3),
                        added = cursor.getLong(4).takeIf { it > 0 },
                        lastPlayed = cursor.getLong(5).takeIf { it > 0 },
                        lastSkipped = cursor.getLong(6).takeIf { it > 0 }, rated = cursor.getInt(7) != 0,
                        playEvents = events[cursor.getString(0)].orEmpty(),
                    ))
                }
            }
        }

    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        ListenSchema.createV1(db::execSQL)
        ListenSchema.migrate(1, ListenSchema.VERSION, db::execSQL)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ListenSchema.migrate(oldVersion, newVersion, db::execSQL)
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        ListenSchema.migrate(oldVersion, newVersion, db::execSQL)
    }

    fun recordDatesAdded(tracks: List<Track>, checkActive: () -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("INSERT OR IGNORE INTO play_history (track_id, date_added) VALUES (?, ?)").use { insert ->
                db.compileStatement("UPDATE play_history SET date_added = ? WHERE track_id = ? AND date_added != ?").use { update ->
                    for (track in tracks) {
                        checkActive()
                        insert.bindString(1, track.id)
                        insert.bindLong(2, track.dateAdded)
                        if (insert.executeInsert() == -1L) {
                            update.bindLong(1, track.dateAdded)
                            update.bindString(2, track.id)
                            update.bindLong(3, track.dateAdded)
                            update.executeUpdateDelete()
                        }
                    }
                }
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun recordHistory(trackId: String, event: HistoryEvent, at: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO play_history (track_id) VALUES (?)", arrayOf(trackId))
            when (event) {
                HistoryEvent.Play -> {
                    db.execSQL("INSERT INTO play_events (track_id, played_at) VALUES (?, ?)", arrayOf<Any>(trackId, at))
                    db.execSQL(
                        "UPDATE play_history SET play_count = play_count + 1, last_played = ? WHERE track_id = ?",
                        arrayOf<Any>(at, trackId),
                    )
                }
                HistoryEvent.Skip -> db.execSQL(
                    "UPDATE play_history SET skip_count = skip_count + 1, last_skipped = ? WHERE track_id = ?",
                    arrayOf<Any>(at, trackId),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        filterRevision.update { it + 1 }
    }

    fun rating(trackId: String): Int = ratingOrNull(trackId) ?: 0

    fun ratingOrNull(trackId: String): Int? = readableDatabase.query(
        "ratings", arrayOf("stars"), "track_id = ?", arrayOf(trackId), null, null, null,
    ).use { if (it.moveToFirst()) it.getInt(0) else null }

    fun setRating(trackId: String, stars: Int) {
        require(stars in 0..5)
        writableDatabase.replaceOrThrow("ratings", null, ContentValues().apply {
            put("track_id", trackId)
            put("stars", stars)
        })
        filterRevision.update { it + 1 }
    }

    fun bookStates(): Map<String, BookState> = readBooks(null)

    fun updateBook(bookId: String, values: ContentValues): BookState {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL("INSERT OR IGNORE INTO books (book_id) VALUES (?)", arrayOf(bookId))
            db.update("books", values, "book_id = ?", arrayOf(bookId))
            val updated = readBooks(bookId).getValue(bookId)
            db.setTransactionSuccessful()
            return updated
        } finally {
            db.endTransaction()
        }
    }

    private fun readBooks(bookId: String?): Map<String, BookState> = readableDatabase.query(
        "books", arrayOf("book_id", "part_id", "position", "speed_step", "skip_silence", "finished", "last_played"),
        bookId?.let { "book_id = ?" }, bookId?.let { arrayOf(it) }, null, null, null,
    ).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                put(
                    cursor.getString(0),
                    BookState(cursor.getString(1), cursor.getLong(2), cursor.getInt(3), cursor.getInt(4) != 0,
                        cursor.getInt(5) != 0, cursor.getLong(6).takeUnless { cursor.isNull(6) }),
                )
            }
        }
    }

    companion object {
        @Volatile private var instance: ListenDatabase? = null

        fun get(context: Context): ListenDatabase = instance ?: synchronized(this) {
            instance ?: ListenDatabase(context.applicationContext).also { instance = it }
        }
    }
}
