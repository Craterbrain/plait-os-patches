package app.plait.listen

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject

internal data class MusicCursor(val cursor: String?, val full: Long) {
    fun incremental(now: Long, force: Boolean) = cursor.takeIf { !force && now - full < 24 * 60 * 60 * 1000L }
}

internal class MusicServerIndex(private val listen: ListenDatabase) {
    fun rows(server: String): List<MusicRow> = listen.readableDatabase.rawQuery(
        "SELECT payload FROM music_server_tracks WHERE server = ?", arrayOf(server),
    ).use { cursor -> buildList {
        while (cursor.moveToNext()) add(MusicRow.decode(JSONObject(cursor.getString(0))))
    } }

    fun cursor(server: String, library: String): MusicCursor = listen.readableDatabase.rawQuery(
        "SELECT cursor, full FROM music_server_cursor WHERE server = ? AND library = ?", arrayOf(server, library),
    ).use { if (it.moveToFirst()) MusicCursor(it.getString(0), it.getLong(1)) else MusicCursor(null, 0) }

    fun upsert(server: String, rows: List<MusicRow>, stamp: Long) {
        val db = listen.writableDatabase
        db.beginTransaction()
        try {
            db.compileStatement("INSERT OR REPLACE INTO music_server_tracks(server, library, id, payload, stamp) VALUES (?, ?, ?, ?, ?)").use { sql ->
                for (row in rows) {
                    sql.bindString(1, server)
                    sql.bindString(2, row.library)
                    sql.bindString(3, row.id)
                    sql.bindString(4, row.encode().toString())
                    sql.bindLong(5, stamp)
                    sql.executeInsert()
                }
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun edit(server: String, row: MusicRow) {
        listen.writableDatabase.update("music_server_tracks", ContentValues().apply { put("payload", row.encode().toString()) },
            "server = ? AND id = ?", arrayOf(server, row.id))
    }

    fun finish(server: String, library: String, marker: String?, stamp: Long, full: Boolean) {
        val db = listen.writableDatabase
        val previousFull = if (full) stamp else cursor(server, library).full
        db.beginTransaction()
        try {
            if (full) db.delete("music_server_tracks", "server = ? AND library = ? AND stamp != ?", arrayOf(server, library, stamp.toString()))
            db.replace("music_server_cursor", null, ContentValues().apply {
                put("server", server)
                put("library", library)
                put("cursor", marker)
                put("full", previousFull)
            })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun remember(server: String, playlists: List<MusicPlaylist>) {
        listen.writableDatabase.replace("music_server_playlists", null, ContentValues().apply {
            put("server", server)
            put("payload", JSONArray(playlists.map { plist -> JSONObject().put("id", plist.id).put("name", plist.name)
                .put("songs", JSONArray(plist.songs)).put("entries", JSONArray(plist.entries)) }).toString())
        })
    }

    fun playlists(server: String): List<MusicPlaylist> = listen.readableDatabase.rawQuery(
        "SELECT payload FROM music_server_playlists WHERE server = ?", arrayOf(server),
    ).use { cursor ->
        if (!cursor.moveToFirst()) emptyList() else JSONArray(cursor.getString(0)).objects().map {
            MusicPlaylist(it.getString("id"), it.getString("name"), it.optJSONArray("songs").strings(),
                it.optJSONArray("entries").strings())
        }
    }

    fun forget(server: String) {
        val db = listen.writableDatabase
        db.beginTransaction()
        try {
            for (table in listOf("music_server_tracks", "music_server_cursor", "music_server_playlists")) {
                db.delete(table, "server = ?", arrayOf(server))
            }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    companion object {
        fun create(exec: (String) -> Unit) {
            exec("CREATE TABLE music_server_tracks(server TEXT NOT NULL, library TEXT NOT NULL, id TEXT NOT NULL, payload TEXT NOT NULL, stamp INTEGER NOT NULL, PRIMARY KEY(server, id))")
            exec("CREATE INDEX music_server_library ON music_server_tracks(server, library, stamp)")
            exec("CREATE TABLE music_server_cursor(server TEXT NOT NULL, library TEXT NOT NULL, cursor TEXT, full INTEGER NOT NULL, PRIMARY KEY(server, library))")
            exec("CREATE TABLE music_server_playlists(server TEXT PRIMARY KEY NOT NULL, payload TEXT NOT NULL)")
        }
    }
}
