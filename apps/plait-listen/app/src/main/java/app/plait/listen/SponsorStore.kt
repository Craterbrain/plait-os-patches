package app.plait.listen

import android.content.ContentValues
import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray

internal data class SponsorSettings(val offline: Boolean, val online: Boolean, val categories: Set<SponsorCategory>) {
    val enabled get() = (offline || online) && categories.isNotEmpty()

    companion object {
        fun preferences(context: Context) = context.getSharedPreferences("sponsors", Context.MODE_PRIVATE)

        fun read(context: Context): SponsorSettings = with(preferences(context)) {
            SponsorSettings(getBoolean("offline", false), getBoolean("online", false),
                SponsorCategory.entries.filterTo(linkedSetOf()) { getBoolean(it.api, it.default) })
        }

        fun write(context: Context, settings: SponsorSettings) = with(preferences(context).edit()) {
            putBoolean("offline", settings.offline)
            putBoolean("online", settings.online)
            SponsorCategory.entries.forEach { putBoolean(it.api, it in settings.categories) }
            apply()
        }
    }
}

internal suspend fun lookupSponsors(context: Context, videoId: String, duration: Long): SponsorLookup =
    withContext(Dispatchers.IO) {
        val db = ListenDatabase.get(context)
        val now = System.currentTimeMillis()
        val cached = db.readableDatabase.rawQuery("SELECT response FROM sponsor_cache WHERE video_id = ? AND expires > ?",
            arrayOf(videoId, now.toString())).use { if (it.moveToFirst()) it.getBlob(0) else null }
        if (cached != null) return@withContext parseSponsorResponse(cached, videoId, duration)
        val response = try {
            PodcastNetwork.fetch(sponsorRequest(videoId), maxBytes = MAX_CHAPTER_BYTES, redirectHost = "sponsor.ajay.app").bytes
                ?: return@withContext SponsorLookup()
        } catch (e: HttpStatus) {
            if (e.code == 404) "[]".toByteArray() else throw e
        }
        if (!boundedJson(response)) return@withContext SponsorLookup()
        val rows = runCatching { JSONArray(response.toString(Charsets.UTF_8)) }.getOrNull() ?: return@withContext SponsorLookup()
        val filtered = JSONArray((0 until rows.length()).mapNotNull { index ->
            rows.optJSONObject(index)?.takeIf { it.optString("videoID") == videoId }
        }).toString().toByteArray()
        db.writableDatabase.delete("sponsor_cache", "expires <= ?", arrayOf(now.toString()))
        db.writableDatabase.replace("sponsor_cache", null, ContentValues().apply {
            put("video_id", videoId)
            put("expires", now + 7 * 24 * 60 * 60 * 1000L)
            put("response", filtered)
        })
        parseSponsorResponse(filtered, videoId, duration)
    }
