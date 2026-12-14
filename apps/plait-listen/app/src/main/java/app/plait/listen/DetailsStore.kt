package app.plait.listen

import android.content.ContentValues
import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.io.ByteArrayOutputStream

internal object DetailsJson {
    fun encode(details: TrackMetadata): String = JSONObject().apply {
        for (field in DetailField.entries) details.value(field)?.let { put(field.name, it) }
        details.advisory?.let { put("Advisory", it) }
        details.releaseDate?.let { put("ReleaseDate", it) }
        details.author?.let { put("Author", it) }
    }.toString()

    fun decode(value: String): TrackMetadata {
        val json = JSONObject(value)
        fun text(key: String) = if (json.isNull(key)) null else json.getString(key)
        fun number(key: String) = json.optInt(key).takeIf { it > 0 }
        return TrackMetadata(
            title = text("Title"), artist = text("Artist"), album = text("Album"), albumArtist = text("AlbumArtist"),
            genre = text("Genre"), year = number("Year"), author = text("Author"),
            explicit = if (json.isNull("Explicit")) null else json.getBoolean("Explicit"),
            track = number("Track"), tracks = number("Tracks"), disc = number("Disc"), discs = number("Discs"),
            art = text("Artwork"), releaseDate = text("ReleaseDate"),
            advisory = json.optInt("Advisory", -1).takeIf { it in 0..2 },
        )
    }
}

internal class DetailsStore(private val helper: ListenDatabase) {
    fun rows(): List<StoredDetails> = rows(helper.readableDatabase)

    private fun rows(db: SQLiteDatabase): List<StoredDetails> =
        db.query("metadata_override", arrayOf("media_id", "path", "size", "duration", "fields"),
            null, null, null, null, null).use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(StoredDetails(
                        MediaFingerprint(cursor.getString(0), cursor.getString(1),
                            cursor.getLong(2).takeUnless { cursor.isNull(2) }, cursor.getLong(3)),
                        DetailsJson.decode(cursor.getString(4)),
                    ))
                }
            }
        }

    /** Resolve again inside the transaction so manual and background updates cannot erase each other. */
    fun apply(sources: List<DetailsSource>, universe: List<MediaFingerprint>, patch: TrackMetadata?, onlyMissing: Boolean = false): Int {
        val db = helper.writableDatabase
        db.beginTransaction()
        var changed = 0
        try {
            val matches = FingerprintMatches(rows(db), universe)
            for (source in sources.distinctBy { it.file.id }) {
                val file = source.file
                val old = matches.find(file)
                if (patch == null) {
                    if (old != null) changed += db.delete("metadata_override", "media_id = ?", arrayOf(old.source.id))
                    continue
                }
                val additions = if (onlyMissing) source.tags.merged(old?.values).missingFrom(patch) else patch
                if (additions.isEmpty) continue
                val merged = (old?.values ?: TrackMetadata()).merged(additions)
                if (old != null && old.source.id != file.id) {
                    db.delete("metadata_override", "media_id = ?", arrayOf(old.source.id))
                }
                db.replaceOrThrow("metadata_override", null, ContentValues().apply {
                    put("media_id", file.id)
                    put("path", file.path)
                    put("size", file.size)
                    put("duration", file.duration)
                    put("fields", DetailsJson.encode(merged))
                })
                changed++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        if (changed > 0) helper.detailsChanged()
        return changed
    }

    fun fileWritten(before: MediaFingerprint, after: MediaFingerprint, written: TrackMetadata) {
        val db = helper.writableDatabase
        db.beginTransaction()
        try {
            val row = FingerprintMatches(rows(db), listOf(before)).find(before)
            if (row != null) {
                val remaining = row.values.selected(DetailField.entries.filterTo(mutableSetOf()) {
                    written.value(it) == null || !written.sameDetail(row.values, it)
                })
                db.delete("metadata_override", "media_id = ?", arrayOf(row.source.id))
                if (!remaining.isEmpty) db.replaceOrThrow("metadata_override", null, ContentValues().apply {
                    put("media_id", after.id)
                    put("path", after.path)
                    put("size", after.size)
                    put("duration", after.duration)
                    put("fields", DetailsJson.encode(remaining))
                })
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        helper.detailsChanged()
    }

    fun cached(key: String, now: Long): ByteArray? {
        val db = helper.readableDatabase
        val size = db.rawQuery("SELECT length(response) FROM itunes_cache WHERE request = ? AND expires_at > ?",
            arrayOf(key, now.toString())).use { if (it.moveToFirst()) it.getInt(0) else return null }
        // Android CursorWindow can be smaller than the HTTP response limit.
        val output = ByteArrayOutputStream(size)
        var start = 1
        while (start <= size) {
            val chunk = db.rawQuery(
                "SELECT substr(response, ?, 524288) FROM itunes_cache WHERE request = ? AND expires_at > ?",
                arrayOf(start.toString(), key, now.toString()),
            ).use { if (it.moveToFirst()) it.getBlob(0) else return null }
            if (chunk.isEmpty()) return null
            output.write(chunk)
            start += chunk.size
        }
        return output.toByteArray()
    }

    fun remember(key: String, bytes: ByteArray, now: Long) {
        val db = helper.writableDatabase
        db.delete("itunes_cache", "expires_at <= ?", arrayOf(now.toString()))
        db.replaceOrThrow("itunes_cache", null, ContentValues().apply {
            put("request", key)
            put("response", bytes)
            put("expires_at", now + 30 * DAY_MILLIS)
        })
    }

    companion object {
        fun create(exec: (String) -> Unit) {
            exec(
                """
                CREATE TABLE metadata_override (
                    media_id TEXT PRIMARY KEY NOT NULL, path TEXT, size INTEGER,
                    duration INTEGER NOT NULL, fields TEXT NOT NULL
                )
                """.trimIndent()
            )
            exec(
                """
                CREATE TABLE itunes_cache (
                    request TEXT PRIMARY KEY NOT NULL, response BLOB NOT NULL, expires_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }
    }
}

internal data class DetailsSource(
    val file: MediaFingerprint,
    val tags: TrackMetadata,
    val displayTitle: String,
    val baseCover: String? = null,
)

internal data class MergedCatalog(val music: Library?, val books: BookCatalog?, val files: List<MediaFingerprint>)

@androidx.compose.runtime.Composable
internal fun rememberMergedCatalog(
    music: Library?, books: BookCatalog?, folders: Set<String>, rows: List<StoredDetails>?,
    podcasts: PodcastFolders, podcastPaths: PodcastTreePaths, externalKeys: Set<String>, coverRevision: Long,
): MergedCatalog? {
    if (rows == null) return null
    val context = androidx.compose.ui.platform.LocalContext.current
    return searchResult(music, books, folders, rows, podcasts, podcastPaths, externalKeys, coverRevision) {
        val musicOnly = music?.let { all -> Library(all.tracks.filterNot {
            it.id in externalKeys || it.path in externalKeys ||
                folders.none { tree -> podcastPaths.covers(tree, it.path) } && podcasts.excludesMusic(it, podcastPaths)
        }) }
        val visible = when {
            folders.isEmpty() -> musicOnly
            books == null || books.folderNames.keys != folders -> null
            else -> musicOnly?.let { library -> Library(library.tracks.filterNot(books::contains)) }
        }
        val files = visible?.tracks.orEmpty().map(Track::fingerprint) + books?.books.orEmpty().map { it.detailsSource.file }
        val matches = FingerprintMatches(rows, files)
        val withArt = books?.withOverrides(matches)?.let { catalog ->
            catalog.copy(books = catalog.books.map { book -> book.copy(coverSelection = BookCoverStore.read(context, book.id)) })
        }
        MergedCatalog(visible?.withOverrides(matches), withArt, files)
    }
}
