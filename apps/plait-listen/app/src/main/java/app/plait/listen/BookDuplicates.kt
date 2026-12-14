package app.plait.listen

import kotlin.math.abs
import kotlin.math.max

/*
 * The same book from two places (a file on the phone and an Audiobookshelf item, or a server that holds it twice)
 * is listed once. The file on the phone wins; between server copies, a downloaded one, then one with progress.
 * Matching is deliberately strict: the same title once edition noise is dropped ("(Unabridged)", ", Book 2", brackets),
 * compatible authors (or one missing) and lengths within 3 % when both are known.
 */

private val bracketed = Regex("""[(\[{][^)\]}]*[)\]}]""")
private val bookNumber = Regex("""[,:\-–]?\s*\b(book|bk|vol|volume|part)\.?\s*\d+\b""")
private val noise = Regex("""\b(unabridged|abridged|a novel|audiobook)\b""")

internal fun duplicateTitleKey(title: String): String = title.lowercase()
    .replace(bracketed, " ").replace(bookNumber, " ").replace(noise, " ").replace("&", " and ")
    .replace(Regex("[^\\p{L}\\p{N}]+"), " ").trim()

private fun authorKey(author: String?) = author?.lowercase()?.replace(Regex("[^\\p{L}\\p{N}]+"), "").orEmpty()

internal fun sameAuthor(a: String?, b: String?): Boolean {
    val x = authorKey(a)
    val y = authorKey(b)
    return x.isEmpty() || y.isEmpty() || x == y || x.contains(y) || y.contains(x)
}

internal fun closeDurations(a: Long, b: Long) = a <= 0 || b <= 0 || abs(a - b) <= max(a, b) * 3 / 100

private fun BookState.started() = partId != null || finished

internal data class DuplicateCandidate(val id: String, val title: String, val author: String?, val duration: Long, val rank: Int)

/** Which copy folds into which (left-out id to kept id); lower rank is kept, ties keep list order. */
internal fun duplicateMerges(candidates: List<DuplicateCandidate>): Map<String, String> {
    val into = linkedMapOf<String, String>()
    for (group in candidates.groupBy { duplicateTitleKey(it.title) }) {
        if (group.value.size < 2 || group.key.isEmpty()) continue
        val left = group.value.sortedBy { it.rank }.toMutableList()
        while (left.size > 1) {
            val keep = left.removeAt(0)
            val same = left.filter { sameAuthor(keep.author, it.author) && closeDurations(keep.duration, it.duration) }
            same.forEach { into[it.id] = keep.id }
            left.removeAll(same)
        }
    }
    return into
}

/** The same moment in another copy split into different parts: (part index, offset in it). */
internal fun mapBookPosition(from: List<Long>, index: Int, offset: Long, to: List<Long>): Pair<Int, Long> {
    var elapsed = from.take(index).sum() + offset
    var part = 0
    while (part < to.lastIndex && to[part] in 1..elapsed) {
        elapsed -= to[part]
        part++
    }
    return part to elapsed.coerceAtLeast(0)
}

/** Lists each book once; the copies left out stay reachable through [BookCatalog.book] (queues, history, open pages). */
internal fun BookCatalog.mergeDuplicates(started: Set<String>): BookCatalog {
    if (books.size < 2) return this
    val into = duplicateMerges(books.map { book ->
        DuplicateCandidate(book.id, book.title, book.author, book.duration, when {
            book.serverKey == null -> 0
            book.offlineAvailable -> 1
            book.id in started -> 2
            else -> 3
        })
    })
    if (into.isEmpty()) return this
    return copy(books = books.filter { it.id !in into }, merged = merged + books.filter { it.id in into }, mergedInto = mergedInto + into)
}

/**
 * The kept copy shows the newest progress of its group: a server copy listened to elsewhere moves the local copy to the
 * same point in time (mapped across the two copies' parts), unless the local copy was played more recently.
 */
internal fun BookCatalog.carryProgress(states: Map<String, BookState>?): Map<String, BookState>? {
    if (states == null || mergedInto.isEmpty()) return states
    val result = states.toMutableMap()
    for ((hiddenId, keptId) in mergedInto) {
        val from = states[hiddenId]?.takeIf { it.started() } ?: continue
        val hiddenBook = book(hiddenId) ?: continue
        val keptBook = book(keptId) ?: continue
        val current = result[keptId]
        if (current != null && current.started() && (current.lastPlayed ?: 0) >= (from.lastPlayed ?: 0)) continue
        val base = current ?: BookState()
        result[keptId] = if (from.finished) base.copy(finished = true, lastPlayed = from.lastPlayed) else {
            val index = hiddenBook.parts.indexOfFirst { it.id == from.partId }
            if (index < 0) continue
            val (part, offset) = mapBookPosition(hiddenBook.parts.map { it.duration }, index, from.offset, keptBook.parts.map { it.duration })
            base.copy(partId = keptBook.parts[part].id, offset = offset, finished = false, lastPlayed = from.lastPlayed)
        }
    }
    return result
}
