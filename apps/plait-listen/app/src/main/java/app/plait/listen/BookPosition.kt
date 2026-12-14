package app.plait.listen

/** Resume on the next part when playback stopped exactly at the end of a part. */
internal fun bookResume(ids: List<String>, durations: List<Long>, state: BookState): Pair<Int, Long> {
    val index = ids.indexOf(state.partId)
    if (state.finished || index < 0) return 0 to 0L
    val duration = durations[index]
    if (duration <= 0 || state.offset < duration) return index to state.offset.coerceAtLeast(0)
    return (index + 1).coerceAtMost(ids.lastIndex) to 0L
}

/** Jumps across part boundaries when the adjacent durations are known. */
internal fun bookJump(durations: List<Long>, part: Int, position: Long, delta: Long): Pair<Int, Long> {
    var index = part
    var offset = position + delta
    while (offset < 0 && index > 0 && durations[index - 1] > 0) {
        index--
        offset += durations[index]
    }
    while (index < durations.lastIndex && durations[index] > 0 && offset >= durations[index]) {
        offset -= durations[index]
        index++
    }
    val length = durations[index].takeIf { it > 0 } ?: Long.MAX_VALUE
    return index to offset.coerceIn(0, length)
}
