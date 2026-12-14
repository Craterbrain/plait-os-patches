package app.plait.listen

import kotlin.math.ceil

internal const val SPOKEN_TICK_MS = 9_000L
internal const val SPOKEN_ALARM_MS = 120_000L
private const val CHAPTER_ALARM_TOLERANCE_MS = 1_000L
private const val CHAPTER_ALARM_LEAD_MS = 300L
internal const val CHAPTER_WAKE_TIMEOUT_MS = 2_000L

private fun chapterRemainingDelay(end: Long, position: Long, speed: Float): Long =
    ceil((end - position).coerceAtLeast(0) / speed.toDouble()).toLong()

internal fun chapterAlarmDelay(end: Long, position: Long, speed: Float): Long =
    (chapterRemainingDelay(end, position, speed) - CHAPTER_ALARM_LEAD_MS).coerceAtLeast(1)

internal sealed interface ChapterAlarmAction {
    data object Ignore : ChapterAlarmAction
    data class PauseAfter(val delay: Long) : ChapterAlarmAction
    data class Rearm(val delay: Long) : ChapterAlarmAction
}

internal fun chapterAlarmAction(playing: Boolean, end: Long, position: Long, speed: Float): ChapterAlarmAction =
    when {
        !playing -> ChapterAlarmAction.Ignore
        end - position <= CHAPTER_ALARM_TOLERANCE_MS -> ChapterAlarmAction.PauseAfter(chapterRemainingDelay(end, position, speed))
        else -> ChapterAlarmAction.Rearm(chapterAlarmDelay(end, position, speed))
    }

internal enum class SpokenCheckpointMode { Off, Tick, Alarm }

/** Switch exactly one periodic checkpoint source as playback and the real sink configuration change. */
internal class SpokenCheckpointScheduler(
    private val scheduleTick: (Long) -> Unit,
    private val cancelTick: () -> Unit,
    private val scheduleAlarm: (Long) -> Unit,
    private val cancelAlarm: () -> Unit,
    private val save: () -> Unit,
) {
    var mode = SpokenCheckpointMode.Off
        private set

    fun update(playingSpoken: Boolean, offload: Boolean) {
        val next = when {
            !playingSpoken -> SpokenCheckpointMode.Off
            offload -> SpokenCheckpointMode.Alarm
            else -> SpokenCheckpointMode.Tick
        }
        if (mode == next) return
        when (mode) {
            SpokenCheckpointMode.Tick -> cancelTick()
            SpokenCheckpointMode.Alarm -> cancelAlarm()
            SpokenCheckpointMode.Off -> Unit
        }
        mode = next
        when (next) {
            SpokenCheckpointMode.Tick -> scheduleTick(SPOKEN_TICK_MS)
            SpokenCheckpointMode.Alarm -> scheduleAlarm(SPOKEN_ALARM_MS)
            SpokenCheckpointMode.Off -> Unit
        }
    }

    fun tick() {
        if (mode != SpokenCheckpointMode.Tick) return
        save()
        if (mode == SpokenCheckpointMode.Tick) scheduleTick(SPOKEN_TICK_MS)
    }
}
