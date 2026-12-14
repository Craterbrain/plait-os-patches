package app.plait.listen

import android.net.Uri

internal fun AbsItem.book(serverName: String, downloaded: Boolean): Audiobook {
    val metadata = TrackMetadata(title = title, artist = author, genre = genre, year = year)
    return Audiobook(key.bookId, title, author, narrator, tracks.mapIndexed { index, track ->
        BookPart("${key.bookId}:$index", Uri.parse(key.uri(index.toString())), track.duration)
    }, chapters.map { Chapter(it.part, it.start, it.title, it.end) }, fileMetadata = metadata,
        embeddedArt = Uri.parse(key.uri("cover")).takeIf { hasCover }, source = serverName, series = series, serverKey = key, offlineAvailable = downloaded)
}

internal fun AbsView.bookCatalog(local: BookCatalog?): BookCatalog? {
    if (local == null && servers.isEmpty()) return null
    val names = servers.associate { it.id to it.name }
    val books = visibleCatalogs.flatMap { it.books }.map { it.book(names.getValue(it.key.server), it.key in downloaded) }
    return BookCatalog((local?.books.orEmpty() + books).sortedBy { it.title.lowercase() }, local?.folderNames.orEmpty())
}

internal fun AbsView.bookProgress(local: Map<String, BookState>?): Map<String, BookState>? {
    if (local == null && servers.isEmpty()) return null
    return local.orEmpty() + visibleCatalogs.flatMap { it.books }.mapNotNull { book ->
        val value = progress[book.key] ?: return@mapNotNull null
        val state = local?.get(book.key.bookId) ?: BookState()
        val (index, offset) = book.part(value.position)
        book.key.bookId to state.copy(partId = "${book.key.bookId}:$index", offset = offset,
            finished = value.finished, lastPlayed = value.updated)
    }
}

internal fun AbsView.podcastCatalog(local: PodcastCatalog?, showOptions: (Long) -> ShowSettings): PodcastCatalog? {
    if (local == null && servers.isEmpty()) return null
    val names = servers.associate { it.id to it.name }
    val shows = visibleCatalogs.flatMap { it.shows }.map { item ->
        PodcastShow(item.key.showId, "", item.title, item.author, item.key.uri("cover").takeIf { item.hasCover },
            null, showOptions(item.key.showId), serverName = names[item.key.server])
    }
    val episodes = visibleCatalogs.flatMap { it.episodes }.map { item ->
        val value = progress[item.key]
        val position = value?.position ?: 0
        val state = when {
            value?.finished == true -> EpisodeState.Played
            position > 0 -> EpisodeState.InProgress
            else -> EpisodeState.New
        }
        val address = item.key.uri("0")
        PodcastEpisode(item.key.episodeId, item.key.showId, item.title, address, item.description, item.published,
            item.duration, null, null, null, item.key.uri("cover").takeIf { item.hasCover }, state, position,
            null, address.takeIf { item.key in downloaded }, true, external = true,
            chapters = item.chapters.map { Chapter(it.part, it.start, it.title, it.end) }, chaptersLoaded = true,
            serverKey = item.key)
    }
    return PodcastCatalog(local?.shows.orEmpty() + shows, (local?.episodes.orEmpty() + episodes).sortedByDescending { it.published },
        local?.localShowLinks.orEmpty(), local?.localEpisodeLinks.orEmpty())
}
