package app.plait.listen

internal object ListenSchema {
    const val VERSION = 9

    fun createV1(exec: (String) -> Unit) {
        exec(
            """
            CREATE TABLE play_history (
                track_id TEXT PRIMARY KEY NOT NULL,
                play_count INTEGER NOT NULL DEFAULT 0,
                skip_count INTEGER NOT NULL DEFAULT 0,
                last_played INTEGER,
                date_added INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
        exec(
            """
            CREATE TABLE ratings (
                track_id TEXT PRIMARY KEY NOT NULL,
                stars INTEGER NOT NULL CHECK (stars BETWEEN 0 AND 5)
            )
            """.trimIndent()
        )
    }

    private fun createBooks(exec: (String) -> Unit) {
        exec(
            """
            CREATE TABLE books (
                book_id TEXT PRIMARY KEY NOT NULL,
                part_id TEXT,
                position INTEGER NOT NULL DEFAULT 0,
                speed_step INTEGER NOT NULL DEFAULT 10 CHECK (speed_step BETWEEN 5 AND 30),
                skip_silence INTEGER NOT NULL DEFAULT 0,
                finished INTEGER NOT NULL DEFAULT 0,
                last_played INTEGER
            )
            """.trimIndent()
        )
    }

    private fun createPlayEvents(exec: (String) -> Unit) {
        exec("ALTER TABLE play_history ADD COLUMN last_skipped INTEGER")
        exec("CREATE TABLE play_events (track_id TEXT NOT NULL, played_at INTEGER NOT NULL)")
        exec("CREATE INDEX play_events_track_time ON play_events (track_id, played_at)")
    }

    private fun createLocalProgress(exec: (String) -> Unit) {
        exec("CREATE TABLE local_episode_progress (id INTEGER PRIMARY KEY, position INTEGER NOT NULL, state INTEGER NOT NULL)")
    }

    private fun createEpisodeChapters(exec: (String) -> Unit) {
        exec("""
            CREATE TABLE episode_chapters (
                episode_id INTEGER PRIMARY KEY,
                source TEXT NOT NULL,
                retry_after INTEGER NOT NULL
            )
        """.trimIndent())
        exec("""
            CREATE TABLE episode_chapter_items (
                episode_id INTEGER NOT NULL REFERENCES episode_chapters(episode_id) ON DELETE CASCADE,
                ordinal INTEGER NOT NULL,
                start_ms INTEGER NOT NULL,
                title TEXT NOT NULL,
                end_ms INTEGER,
                image TEXT,
                link TEXT,
                PRIMARY KEY (episode_id, ordinal)
            )
        """.trimIndent())
    }

    private fun createSponsorCache(exec: (String) -> Unit) {
        exec("CREATE TABLE sponsor_cache (video_id TEXT PRIMARY KEY, expires INTEGER NOT NULL, response BLOB NOT NULL)")
    }

    fun migrate(oldVersion: Int, newVersion: Int, exec: (String) -> Unit) {
        check(oldVersion in 1..VERSION && newVersion in oldVersion..VERSION) {
            "Missing Listen database migration from $oldVersion to $newVersion"
        }
        for (version in (oldVersion + 1)..newVersion) when (version) {
            2 -> createBooks(exec)
            3 -> PodcastData.create(exec)
            4 -> DetailsStore.create(exec)
            5 -> createPlayEvents(exec)
            6 -> createLocalProgress(exec)
            7 -> {
                exec("ALTER TABLE episodes ADD COLUMN chapters_url TEXT")
                createEpisodeChapters(exec)
            }
            8 -> createSponsorCache(exec)
            9 -> MusicServerIndex.create(exec)
        }
    }
}
