package app.plait.listen

import java.nio.ByteBuffer
import java.security.MessageDigest

internal data class PodcastFolder(val value: String, val tree: Boolean = false) {
    val key get() = if (tree) "tree:$value" else "path:$value"
    val label get() = if (tree) android.net.Uri.decode(value.substringAfterLast('/')).substringAfter(':') else value
}

internal data class PodcastFolders(
    val folders: Set<PodcastFolder> = emptySet(),
    val files: Map<String, String> = emptyMap(),
    val dismissed: Set<String> = emptySet(),
)

internal fun PodcastFolders.selects(uri: String, path: String?, folder: String?, treeMatch: (String) -> Boolean): Boolean =
    (path ?: uri) in files || uri in files || folders.any {
        if (it.tree) treeMatch(it.value) else inPodcastFolder(it.value, folder)
    }

internal fun relativePodcastPath(value: String): String? {
    val path = value.trim().replace('\\', '/').trim('/')
    return path.takeIf { it.isNotBlank() && it.split('/').none { part -> part.isBlank() || part == "." || part == ".." } &&
        !value.trimStart().startsWith('/') && ':' !in it }
}

internal fun inPodcastFolder(folder: String, directory: String?): Boolean =
    directory != null && (directory.equals(folder, true) || directory.startsWith("$folder/", true))

internal data class LocalAudio(
    val uri: String,
    val path: String?,
    val folder: String?,
    val name: String,
    val tags: TrackMetadata,
    val duration: Long?,
    val added: Long?,
    val audiobook: Boolean = false,
    val tree: String? = null,
) {
    val key get() = path ?: uri
    val episode get(): LocalEpisode {
        val stem = name.substringBeforeLast('.').displayPunctuation()
        val parts = stem.split(" - ", limit = 2)
        val show = listOf(tags.albumArtist, tags.artist, parts.firstOrNull()?.takeIf { parts.size == 2 })
            .firstNotNullOfOrNull(::realTag)?.displayPunctuation() ?: "Unknown show"
        val title = realTag(tags.title)?.displayPunctuation()?.takeUnless { podcastName(it) == podcastName(stem) }
            ?: parts.getOrNull(1)?.trim()?.takeIf(String::isNotBlank) ?: stem
        return LocalEpisode(podcastId("file", key), uri, show, title, duration, added, path)
    }
}

private fun realTag(text: String?) = text?.trim()?.takeUnless { it.isBlank() || it.equals("<unknown>", true) }
private fun String.displayPunctuation() = replace('：', ':').replace('？', '?')
private val podcastPunctuation = Regex("[\\p{P}\\p{S}]+")
private val podcastSpaces = Regex("\\s+")
internal fun podcastName(value: String) = normalizeSearch(java.text.Normalizer.normalize(value, java.text.Normalizer.Form.NFKC))
    .replace(podcastPunctuation, " ").replace(podcastSpaces, " ").trim()

internal fun podcastId(kind: String, value: String): Long =
    ByteBuffer.wrap(MessageDigest.getInstance("SHA-256").digest("$kind:$value".toByteArray())).long or Long.MIN_VALUE

internal data class LocalEpisode(
    val id: Long, val uri: String, val show: String, val title: String, val duration: Long?, val added: Long?,
    val path: String? = null,
)

internal fun classifyLocalPodcasts(
    audio: List<LocalAudio>, settings: PodcastFolders, book: (LocalAudio) -> Boolean,
    treeMatch: (PodcastFolder, LocalAudio) -> Boolean = { folder, file -> folder.value == file.tree },
): List<LocalAudio> = audio.filter { file ->
    !file.audiobook && !book(file) && settings.selects(file.uri, file.path, file.folder) {
        treeMatch(PodcastFolder(it, tree = true), file)
    }
}.distinctBy(LocalAudio::key)

internal data class PodcastFolderSuggestion(val folder: String, val count: Int, val shows: List<String>)
private val downloaderFolders = setOf("ytdlns", "podcasts", "podcastaddict", "antennapod")

internal fun podcastFolderSuggestions(
    audio: List<LocalAudio>, classified: List<LocalAudio>, settings: PodcastFolders, subscriptions: List<PodcastShow>,
    book: (LocalAudio) -> Boolean,
): List<PodcastFolderSuggestion> {
    val existing = classified.mapTo(hashSetOf(), LocalAudio::key)
    val subscribed = subscriptions.filterNot { it.localOnly }.mapTo(hashSetOf()) { podcastName(it.title) }
    return audio.filter { it.folder != null && !it.audiobook && it.key !in existing && !book(it) }
        .groupBy { requireNotNull(it.folder).lowercase(java.util.Locale.ROOT) }.values.mapNotNull { files ->
            val folder = requireNotNull(files.first().folder)
            if (settings.dismissed.any { it.equals(folder, true) }) return@mapNotNull null
            val known = normalizeSearch(folder.substringAfterLast('/')) in downloaderFolders
            val matches = files.count { (it.duration ?: 0) > 15 * 60_000L && realTag(it.tags.artist)?.let(::podcastName) in subscribed }
            if (!known && matches * 2 <= files.size) null
            else PodcastFolderSuggestion(folder, files.size, files.map { it.episode.show }.distinctBy(::podcastName).sorted())
        }.sortedByDescending { it.count }
}

private val numberPrefix = Regex("^\\s*(?:#|ep(?:isode)?\\.?\\s*)?(\\d+)\\s*[-–—:：]", RegexOption.IGNORE_CASE)
private fun prefixNumber(title: String) = numberPrefix.find(title)?.groupValues?.get(1)?.toIntOrNull()

internal fun matchLocalEpisode(local: LocalEpisode, episodes: List<PodcastEpisode>): PodcastEpisode? {
    val title = podcastName(local.title)
    if (title.isBlank()) return null
    val numbered = prefixNumber(local.title)
    val core = podcastName(local.title.replaceFirst(numberPrefix, ""))
    val matches = episodes.mapNotNull { episode ->
        val duration = episode.duration?.takeIf { it > 0 }
        val actual = local.duration?.takeIf { it > 0 }
        if (duration != null && actual != null && kotlin.math.abs(actual.toDouble() - duration) > duration * .05) return@mapNotNull null
        val other = podcastName(episode.title)
        val otherNumber = prefixNumber(episode.title) ?: episode.number
        val otherCore = podcastName(episode.title.replaceFirst(numberPrefix, ""))
        val rank = when {
            title == other -> 0
            numbered != null && otherNumber != null && numbered != otherNumber -> return@mapNotNull null
            core.isNotBlank() && otherCore.isNotBlank() &&
                (" $core ".contains(" $otherCore ") || " $otherCore ".contains(" $core ")) -> 1
            numbered != null && numbered == otherNumber -> 2
            else -> return@mapNotNull null
        }
        val distance = if (actual != null && duration != null) kotlin.math.abs(actual - duration) else Long.MAX_VALUE
        Triple(episode, rank, distance)
    }.sortedWith(compareBy<Triple<PodcastEpisode, Int, Long>> { it.second }.thenBy { it.third })
    val best = matches.firstOrNull() ?: return null
    if (matches.getOrNull(1)?.let { it.second == best.second && it.third == best.third } == true) return null
    return best.first
}

internal data class LocalEpisodeProgress(val position: Long, val state: EpisodeState)
internal data class LocalPodcastCatalog(val catalog: PodcastCatalog, val links: Map<Long, Long>)

internal fun mergeLocalPodcasts(
    base: PodcastCatalog, local: List<LocalEpisode>, progress: Map<Long, LocalEpisodeProgress>,
    aliases: Map<String, Long> = emptyMap(),
    forcedLinks: Map<Long, Long> = emptyMap(),
    localOptions: (Long) -> ShowSettings = { ShowSettings() },
): LocalPodcastCatalog {
    val shows = base.shows.toMutableList()
    val episodes = base.episodes.associateByTo(linkedMapOf()) { it.id }
    val byShow = base.episodes.groupBy { it.showId }
    val subscriptions = base.shows.groupBy { podcastName(it.title) }
    val links = mutableMapOf<Long, Long>()
    val showLinks = mutableMapOf<Long, Long>()
    val claimed = mutableSetOf<Long>()
    val preferred = forcedLinks.entries.groupBy({ it.value }, { it.key })
    for ((name, files) in local.groupBy { podcastName(it.show) }) {
        val localId = podcastId("show", name)
        val subscription = aliases[name]?.let(base::show) ?: subscriptions[name]?.singleOrNull()
        if (subscription != null) showLinks[localId] = subscription.id
        val show = subscription ?: PodcastShow(localId, "", files.first().show, null, null, null,
            localOptions(localId)).also(shows::add)
        for (file in files.sortedWith(compareByDescending<LocalEpisode> { it.id in forcedLinks }.thenByDescending { it.added }.thenBy { it.id })) {
            val forced = forcedLinks[file.id]?.let(episodes::get)
            val match = forced ?: subscription?.let { matchLocalEpisode(file, byShow[it.id].orEmpty()) }
            if (match != null) {
                links[file.id] = match.id
                if ((forced != null || preferred[match.id].isNullOrEmpty()) && claimed.add(match.id)) episodes[match.id] = match.copy(
                    duration = if (forced != null) file.duration ?: match.duration else match.duration ?: file.duration, localUri = file.uri, external = true, sourcePath = file.path,
                )
                continue
            }
            val saved = progress[file.id]
            episodes[file.id] = PodcastEpisode(file.id, show.id, file.title, "", "", file.added, file.duration,
                prefixNumber(file.title), null, null, null, saved?.state ?: EpisodeState.New, saved?.position ?: 0,
                null, file.uri, true, external = true, sourcePath = file.path)
        }
    }
    val populatedShows = episodes.values.mapTo(hashSetOf(), PodcastEpisode::showId)
    val visibleShows = shows.filter { !it.localOnly || it.id in populatedShows }
    return LocalPodcastCatalog(PodcastCatalog(visibleShows, episodes.values.sortedByDescending { it.published }, showLinks, links), links)
}
