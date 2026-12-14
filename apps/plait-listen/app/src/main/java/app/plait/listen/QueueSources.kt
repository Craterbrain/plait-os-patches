package app.plait.listen

import androidx.media3.common.MediaItem

/** Resolve saved references against the current library, including changed podcast download paths and artwork. */
internal class QueueSources(
    private val music: Library?,
    private val books: BookCatalog?,
    private val podcasts: PodcastCatalog?,
    private val states: Map<String, BookState>?,
    private val fallbackMusic: (String) -> Track? = { null },
) {
    private val bookItems = mutableMapOf<String, Map<String, MediaItem>>()

    fun resolve(ref: QueueItemRef, resumeEpisode: Boolean = false): MediaItem? = when (ref.owner.kind) {
        MediaKind.Music -> (music?.track(ref.mediaId) ?: fallbackMusic(ref.mediaId))?.mediaItem()
        MediaKind.Book -> bookItems.getOrPut(ref.owner.id) {
            books?.book(ref.owner.id)?.items().orEmpty().associateBy { it.mediaId }
        }[ref.mediaId]?.let { item ->
            val state = states?.get(ref.owner.id)
            item.forQueue("restored", ref.start, state?.speedStep ?: 10, state?.skipSilence ?: false)
        }
        MediaKind.Podcast -> {
            val episode = ref.owner.id.toLongOrNull()?.let { podcasts?.episode(it) }
            val show = episode?.let { podcasts?.show(it.showId) }
            if (episode == null || show == null) null else {
                val start = if (!resumeEpisode) ref.start else episode.resumeOffset
                episode.mediaItem(show).forQueue("restored", start, show.settings.speedStep, show.settings.skipSilence)
            }
        }
    }

    fun playlistItem(id: String): MediaItem? = spokenPlaylistRef(id)?.let { resolve(it, resumeEpisode = true) }
        ?: (music?.track(id) ?: fallbackMusic(id))?.mediaItem()
}

internal val PodcastEpisode.resumeOffset get() = if (state == EpisodeState.Played) 0L else position
