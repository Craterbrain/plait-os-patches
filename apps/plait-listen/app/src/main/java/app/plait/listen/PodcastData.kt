package app.plait.listen

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase

internal data class ShowSettings(
    val newest: Int = 0,
    val deletePlayed: Boolean = false,
    val speedStep: Int = 10,
    val skipSilence: Boolean = false,
)

internal data class PodcastShow(
    val id: Long,
    val feedUrl: String,
    val title: String,
    val author: String?,
    val image: String?,
    val validators: FeedValidators?,
    val settings: ShowSettings,
    val serverName: String? = null,
) {
    val localOnly get() = feedUrl.isEmpty() && serverName == null
    val filterText = FilterText(mapOf(TextField.Show to title, TextField.Author to author, TextField.Source to (serverName ?: "This device")))
}

internal enum class EpisodeState(val label: String) {
    New("New"), InProgress("In progress"), Played("Played")
}

internal data class PodcastEpisode(
    val id: Long,
    val showId: Long,
    val title: String,
    val audioUrl: String,
    val notes: String,
    val published: Long?,
    val duration: Long?,
    val number: Int?,
    val season: Int?,
    val explicit: Boolean?,
    val image: String?,
    val state: EpisodeState,
    val position: Long,
    val downloadId: Long?,
    val localUri: String?,
    val autoDownloadBlocked: Boolean,
    val external: Boolean = false,
    val sourcePath: String? = null,
    val chaptersUrl: String? = null,
    val chapters: List<Chapter> = emptyList(),
    val chaptersLoaded: Boolean = false,
    val serverKey: AbsKey? = null,
) {
    val mayHaveChapters get() = chaptersUrl != null || localUri != null
    val chapterKey get() = listOf(chaptersUrl, localUri, duration?.toString()).joinToString("\n")

    private val text = FilterText(mapOf(TextField.Title to title, TextField.EpisodeTitle to title))

    fun filterItem(show: PodcastShow?) = FilterItem(
        text, kind = MediaKind.Podcast, duration = duration?.takeIf { it > 0 },
        status = when (state) {
            EpisodeState.New -> ListeningStatus.NotStarted
            EpisodeState.InProgress -> ListeningStatus.InProgress
            EpisodeState.Played -> ListeningStatus.Finished
        },
        downloaded = localUri != null, hasChapters = chapters.isNotEmpty() || !chaptersLoaded && chaptersUrl != null, explicit = explicit == true, contextText = show?.filterText,
        numbers = buildMap {
            published?.let { put(NumberField.Published, it) }
            season?.let { put(NumberField.Season, it.toLong()) }
            number?.let { put(NumberField.EpisodeNumber, it.toLong()) }
        },
    )
}

internal data class PodcastCatalog(
    val shows: List<PodcastShow> = emptyList(),
    val episodes: List<PodcastEpisode> = emptyList(),
    val localShowLinks: Map<Long, Long> = emptyMap(),
    val localEpisodeLinks: Map<Long, Long> = emptyMap(),
) {
    fun show(id: Long) = shows.firstOrNull { it.id == id }
    fun episode(id: Long) = episodes.firstOrNull { it.id == (localEpisodeLinks[id] ?: id) }
}

internal class PodcastData(private val helper: ListenDatabase) {
    fun read(): PodcastCatalog = PodcastCatalog(shows(), episodes())

    private fun shows() = helper.readableDatabase.query(
        "shows", null, null, null, null, null, "title COLLATE NOCASE, id",
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) with(cursor) {
                add(PodcastShow(
                    long("id"), string("feed_url")!!, string("title")!!, string("author"), string("image"),
                    string("response_url")?.let { FeedValidators(it, string("etag"), string("last_modified")) },
                    ShowSettings(int("newest"), int("delete_played") != 0, int("speed_step"), int("skip_silence") != 0),
                ))
            }
        }
    }

    private fun episodes() = helper.readableDatabase.query(
        "episodes", null, null, null, null, null, "published DESC, feed_order ASC, id DESC",
    ).use { cursor ->
        buildList {
            while (cursor.moveToNext()) with(cursor) {
                add(PodcastEpisode(
                    long("id"), long("show_id"), string("title")!!, string("audio_url")!!, string("notes")!!,
                    nullableLong("published"), nullableLong("duration"), nullableLong("episode_number")?.toInt(),
                    nullableLong("season")?.toInt(), nullableLong("explicit")?.let { it != 0L }, string("image"),
                    EpisodeState.entries[int("state")], long("position"), nullableLong("download_id"), string("local_uri"),
                    int("auto_download_blocked") != 0, chaptersUrl = string("chapters_url"),
                ))
            }
        }
    }

    fun upsertFeed(url: String, showId: Long?, feed: PodcastFeed?, validators: FeedValidators): Long? {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val id = showId ?: db.insertWithOnConflict(
                "shows", null, ContentValues().apply { put("feed_url", url); put("title", feed?.title ?: url) },
                SQLiteDatabase.CONFLICT_IGNORE,
            ).takeUnless { it == -1L } ?: return null
            val updated = db.update("shows", ContentValues().apply {
                put("response_url", validators.url)
                put("etag", validators.etag)
                put("last_modified", validators.lastModified)
                if (feed != null) {
                    put("title", feed.title)
                    put("author", feed.author)
                    feed.image?.let { put("image", it) }
                }
            }, "id = ?", arrayOf(id.toString()))
            if (updated == 0) return null
            feed?.episodes?.forEachIndexed { index, item ->
                val values = ContentValues().apply {
                    put("show_id", id)
                    put("feed_key", item.key)
                    put("feed_order", index)
                    put("title", item.title)
                    put("audio_url", item.audioUrl)
                    put("notes", item.notes)
                    put("published", item.published)
                    put("duration", item.duration)
                    put("episode_number", item.number)
                    put("season", item.season)
                    put("explicit", item.explicit)
                    put("image", item.image)
                    put("chapters_url", item.chaptersUrl)
                }
                val existing = db.update("episodes", values, "show_id = ? AND feed_key = ?", arrayOf(id.toString(), item.key))
                if (existing == 0) db.insertOrThrow("episodes", null, values)
            }
            db.setTransactionSuccessful()
            return id
        } finally {
            db.endTransaction()
        }
    }

    fun setOptions(id: Long, options: ShowSettings) = helper.writableDatabase.update("shows", ContentValues().apply {
        put("newest", options.newest)
        put("delete_played", options.deletePlayed)
        put("speed_step", options.speedStep)
        put("skip_silence", options.skipSilence)
    }, "id = ?", arrayOf(id.toString()))

    fun setProgress(id: Long, position: Long, state: EpisodeState) = helper.writableDatabase.update(
        "episodes", ContentValues().apply {
            put("position", position)
            put("state", state.ordinal)
        }, "id = ?", arrayOf(id.toString()),
    )

    fun setDownload(id: Long, download: Long?, localUri: String?, blockAuto: Boolean? = null) = helper.writableDatabase.update(
        "episodes", ContentValues().apply {
            put("download_id", download)
            put("local_uri", localUri)
            if (blockAuto != null) put("auto_download_blocked", blockAuto)
        }, "id = ?", arrayOf(id.toString()),
    )

    fun removeShow(id: Long) = helper.writableDatabase.delete("shows", "id = ?", arrayOf(id.toString()))

    fun localProgress(): Map<Long, LocalEpisodeProgress> =
        helper.readableDatabase.rawQuery("SELECT id, position, state FROM local_episode_progress", null).use { cursor ->
            buildMap {
                while (cursor.moveToNext()) put(cursor.getLong(0),
                    LocalEpisodeProgress(cursor.getLong(1), EpisodeState.entries[cursor.getInt(2)]))
            }
        }

    fun setLocalProgress(id: Long, progress: LocalEpisodeProgress) {
        helper.writableDatabase.replaceOrThrow("local_episode_progress", null, ContentValues().apply {
            put("id", id)
            put("position", progress.position)
            put("state", progress.state.ordinal)
        })
    }

    fun chapterCache(): Map<Long, EpisodeChapterCache> =
        helper.readableDatabase.rawQuery("""
            SELECT h.episode_id, h.source, h.retry_after, c.start_ms, c.title, c.end_ms, c.image, c.link
            FROM episode_chapters h LEFT JOIN episode_chapter_items c ON c.episode_id = h.episode_id
            ORDER BY h.episode_id, c.ordinal
        """.trimIndent(), null).use { cursor ->
            val entries = linkedMapOf<Long, EpisodeChapterCache>()
            val chapters = mutableMapOf<Long, MutableList<Chapter>>()
            while (cursor.moveToNext()) {
                val id = cursor.getLong(0)
                entries.putIfAbsent(id, EpisodeChapterCache(cursor.getString(1), emptyList(), cursor.getLong(2)))
                if (!cursor.isNull(3)) chapters.getOrPut(id) { mutableListOf() }.add(
                    Chapter(0, cursor.getLong(3), cursor.getString(4),
                        cursor.getLong(5).takeUnless { cursor.isNull(5) }, cursor.getString(6), cursor.getString(7)),
                )
            }
            entries.mapValues { (id, cached) -> cached.copy(chapters = chapters[id].orEmpty()) }
        }

    fun setChapterCache(id: Long, entry: EpisodeChapterCache) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            // Replacing the cache header cascades to the previous chapter list.
            db.replaceOrThrow("episode_chapters", null, ContentValues().apply {
                put("episode_id", id)
                put("source", entry.source)
                put("retry_after", entry.retryAfter)
            })
            entry.chapters.forEachIndexed { index, chapter ->
                db.insertOrThrow("episode_chapter_items", null, ContentValues().apply {
                    put("episode_id", id)
                    put("ordinal", index)
                    put("start_ms", chapter.start)
                    put("title", chapter.title)
                    put("end_ms", chapter.end)
                    put("image", chapter.image)
                    put("link", chapter.link)
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun Cursor.long(column: String) = getLong(getColumnIndexOrThrow(column))
    private fun Cursor.int(column: String) = getInt(getColumnIndexOrThrow(column))
    private fun Cursor.string(column: String) = getString(getColumnIndexOrThrow(column))
    private fun Cursor.nullableLong(column: String) =
        getColumnIndexOrThrow(column).let { if (isNull(it)) null else getLong(it) }

    companion object {
        fun create(exec: (String) -> Unit) {
            exec(
                """
                CREATE TABLE shows (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    feed_url TEXT NOT NULL UNIQUE,
                    title TEXT NOT NULL,
                    author TEXT,
                    image TEXT,
                    response_url TEXT,
                    etag TEXT,
                    last_modified TEXT,
                    newest INTEGER NOT NULL DEFAULT 0 CHECK (newest >= 0),
                    delete_played INTEGER NOT NULL DEFAULT 0,
                    speed_step INTEGER NOT NULL DEFAULT 10 CHECK (speed_step BETWEEN 5 AND 30),
                    skip_silence INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            exec(
                """
                CREATE TABLE episodes (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    show_id INTEGER NOT NULL REFERENCES shows(id) ON DELETE CASCADE,
                    feed_key TEXT NOT NULL,
                    feed_order INTEGER NOT NULL,
                    title TEXT NOT NULL,
                    audio_url TEXT NOT NULL,
                    notes TEXT NOT NULL,
                    published INTEGER,
                    duration INTEGER,
                    episode_number INTEGER,
                    season INTEGER,
                    explicit INTEGER,
                    image TEXT,
                    state INTEGER NOT NULL DEFAULT 0 CHECK (state BETWEEN 0 AND 2),
                    position INTEGER NOT NULL DEFAULT 0,
                    download_id INTEGER,
                    local_uri TEXT,
                    auto_download_blocked INTEGER NOT NULL DEFAULT 0,
                    UNIQUE (show_id, feed_key)
                )
                """.trimIndent()
            )
        }
    }
}


internal data class EpisodeChapterCache(val source: String, val chapters: List<Chapter>, val retryAfter: Long = Long.MAX_VALUE)

/** Broadcast IDs are only hints. Only IDs recorded by Listen can be queried. */
internal fun downloadReconciliationItems(episodes: List<PodcastEpisode>, reportedId: Long?): List<PodcastEpisode> =
    episodes.filter { episode -> episode.downloadId?.let { it > 0 && (reportedId == null || it == reportedId) } == true }
