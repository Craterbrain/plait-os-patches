package app.plait.listen

/** A chapter's timestamps are relative to its media item. An episode has only part zero. */
internal data class Chapter(
    val part: Int, val start: Long, val title: String,
    val end: Long? = null, val image: String? = null, val link: String? = null,
)

internal fun activeChapterIndex(chapters: List<Chapter>, part: Int, position: Long): Int {
    var best = -1
    for ((index, chapter) in chapters.withIndex()) {
        if (chapter.part > part || chapter.part == part && chapter.start > position) continue
        val prior = chapters.getOrNull(best)
        if (prior == null || chapter.part > prior.part || chapter.part == prior.part && chapter.start >= prior.start) best = index
    }
    return best
}

internal data class ChapterNavigation(val current: Chapter?, val previous: Chapter?, val next: Chapter?)

internal fun chapterNavigation(chapters: List<Chapter>, part: Int, position: Long): ChapterNavigation {
    val index = activeChapterIndex(chapters, part, position)
    val current = chapters.getOrNull(index)
    val previous = if (current?.part == part && position - current.start > 3_000) current else chapters.getOrNull(index - 1)
    return ChapterNavigation(current, previous, chapters.getOrNull(index + 1))
}

internal data class ChapterWindow(val start: Long, val end: Long?)

internal fun chapterWindow(chapters: List<Chapter>, position: Long): ChapterWindow? {
    if (chapters.isEmpty()) return null
    val active = chapters.getOrNull(activeChapterIndex(chapters, 0, position))
    val next = chapters.asSequence().map { it.start }.filter { it > position }.minOrNull()
    val explicit = active?.end?.takeIf { it > position }
    return ChapterWindow(active?.start ?: 0L, listOfNotNull(explicit, next).minOrNull())
}

internal fun chapterStopPosition(end: Long, position: Long, speed: Float): Long =
    (end - (250 * speed).toLong()).coerceAtLeast(position + 1)

internal fun chapterPositionAfterPause(position: Long, end: Long): Long? =
    if (position >= end) (end - 1).coerceAtLeast(0) else null
