package app.plait.listen

import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ListenSchemaTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun realSqliteMigratesEveryVersionAndRefusesDowngrade() {
        assumeTrue("sqlite3 command is required for the host migration test",
            runCatching { ProcessBuilder("sqlite3", "-version").start().waitFor() == 0 }.getOrDefault(false))
        val db = temp.newFile("listen.db")
        val v1 = buildList { ListenSchema.createV1(::add) }
        runSql(db, v1 + listOf("INSERT INTO play_history VALUES ('song',4,2,14,10)", "INSERT INTO ratings VALUES ('song',5)"))
        val inserts = mapOf(
            2 to listOf("INSERT INTO books(book_id,part_id,position,speed_step) VALUES ('book','part',123,17)"),
            3 to listOf("INSERT INTO shows(id,feed_url,title) VALUES (1,'https://example.test/feed','show')",
                "INSERT INTO episodes(id,show_id,feed_key,feed_order,title,audio_url,notes) VALUES (2,1,'guid',1,'episode','https://example.test/audio','notes')"),
            4 to listOf("INSERT INTO metadata_override VALUES ('song','/song',5,1000,'{}')",
                "INSERT INTO itunes_cache VALUES ('request',X'1234',1000)"),
            5 to listOf("UPDATE play_history SET last_skipped=15", "INSERT INTO play_events VALUES ('song',14)"),
            6 to listOf("INSERT INTO local_episode_progress VALUES (4,200,1)"),
            7 to listOf("UPDATE episodes SET chapters_url='https://example.test/chapters'",
                "INSERT INTO episode_chapters VALUES (2,'feed',0)",
                "INSERT INTO episode_chapter_items VALUES (2,0,0,'chapter',NULL,NULL,NULL)"),
            8 to listOf("INSERT INTO sponsor_cache VALUES ('video',1000,X'0102')"),
            9 to listOf("INSERT INTO music_server_tracks VALUES ('server','library','track','{}',123)",
                "INSERT INTO music_server_cursor VALUES ('server','library','cursor',123)",
                "INSERT INTO music_server_playlists VALUES ('server','[]')"),
        )
        val tables = mutableListOf<String>()
        for (version in 2..ListenSchema.VERSION) {
            tables.clear()
            tables += sql(db, "SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' ORDER BY name")
            val queries = tables.map { table ->
                val columns = sql(db, "SELECT group_concat(name, ',') FROM pragma_table_info('$table')").single()
                "SELECT $columns FROM $table ORDER BY 1"
            }
            val before = queries.map { sql(db, it) }
            val upgrade = buildList { ListenSchema.migrate(version - 1, version, ::add) }
            runSql(db, upgrade)
            assertEquals("Rows changed during schema $version", before, queries.map { sql(db, it) })
            runSql(db, inserts.getValue(version))
        }
        assertEquals(listOf("ok"), sql(db, "PRAGMA integrity_check"))
        assertEquals(emptyList<String>(), sql(db, "PRAGMA foreign_key_check"))
        assertThrows(IllegalStateException::class.java) {
            ListenSchema.migrate(ListenSchema.VERSION, 1) { error("Downgrade attempted SQL") }
        }
    }

    private fun runSql(db: File, statements: List<String>) =
        sql(db, "BEGIN;\n" + statements.joinToString(";\n", postfix = ";\nCOMMIT"))

    private fun sql(db: File, statements: String): List<String> {
        val process = ProcessBuilder("sqlite3", "-bail", db.path).redirectErrorStream(true).start()
        process.outputStream.bufferedWriter().use { it.write("PRAGMA foreign_keys=ON;\n$statements;\n") }
        check(process.waitFor(5, TimeUnit.SECONDS)) { "SQLite migration timed out" }
        val output = process.inputStream.bufferedReader().use { it.readLines() }
        assertEquals(output.joinToString("\n"), 0, process.exitValue())
        return output
    }
}
