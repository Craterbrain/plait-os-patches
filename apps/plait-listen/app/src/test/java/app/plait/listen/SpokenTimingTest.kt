package app.plait.listen

import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy
import org.junit.Assert.*
import org.junit.Test

class SpokenTimingTest {
    @Test fun boundaryDelayUsesWallClockTimeAtDifferentSpeeds() {
        val boundary = 120_000L
        val position = 90_000L
        assertEquals(59_700L, chapterAlarmDelay(boundary, position, 0.5f))
        assertEquals(29_700L, chapterAlarmDelay(boundary, position, 1f))
        assertEquals(19_700L, chapterAlarmDelay(boundary, position, 1.5f))
        assertEquals(14_700L, chapterAlarmDelay(boundary, position, 2f))
        assertEquals(1L, chapterAlarmDelay(boundary, boundary + 100, 1f))
        assertEquals(1L, chapterAlarmDelay(boundary, boundary - 3, 2f))
    }

    @Test fun aSeekRetargetsTheChapterAndSpeedChangesRecalculateItsAlarm() {
        val chapters = listOf(Chapter(0, 0, "First"), Chapter(0, 60_000, "Second"), Chapter(0, 120_000, "Third"))
        fun delay(position: Long, speed: Float) =
            chapterAlarmDelay(requireNotNull(chapterWindow(chapters, position)?.end), position, speed)

        assertEquals(29_700L, delay(30_000, 1f))
        assertEquals(7_700L, delay(52_000, 1f))
        assertEquals(3_700L, delay(52_000, 2f))
        assertEquals(24_700L, delay(70_000, 2f))
        assertEquals(49_700L, delay(70_000, 1f))
    }

    @Test fun earlyAlarmRearmsButNearLateAndPausedPositionsAreHandledSeparately() {
        val end = 120_000L
        assertEquals(ChapterAlarmAction.Rearm(3_700), chapterAlarmAction(true, end, 112_000, 2f))
        assertEquals(ChapterAlarmAction.Rearm(201), chapterAlarmAction(true, end, 118_999, 2f))
        assertEquals(ChapterAlarmAction.PauseAfter(500), chapterAlarmAction(true, end, 119_000, 2f))
        assertEquals(ChapterAlarmAction.PauseAfter(0), chapterAlarmAction(true, end, 120_140, 1f))
        assertEquals(ChapterAlarmAction.Ignore, chapterAlarmAction(false, end, 120_140, 1f))
        assertNull(chapterPositionAfterPause(119_000, end))
        assertEquals(119_999L, chapterPositionAfterPause(120_140, end))
    }

    @Test fun leadAlarmLeavesThreeHundredMillisecondsForTheAwakePauseAtEachSpeed() {
        val end = 120_000L
        for (speed in listOf(1f, 1.5f, 2f)) {
            val position = end - (300 * speed).toLong()
            assertEquals(1L, chapterAlarmDelay(end, position, speed))
            assertEquals(ChapterAlarmAction.PauseAfter(300), chapterAlarmAction(true, end, position, speed))
        }
    }

    @Test fun correctiveSeekKeepsTheEndingChapterAtTheBoundaryAndAfterIt() {
        val end = 60_000L
        val chapters = listOf(Chapter(0, 0, "Ending"), Chapter(0, end, "Next"))
        for (position in listOf(end, end + 175)) {
            val resume = chapterPositionAfterPause(position, end)
            assertEquals(end - 1, resume)
            assertEquals("Ending", chapterNavigation(chapters, 0, requireNotNull(resume)).current?.title)
        }
        assertNull(chapterPositionAfterPause(end - 1, end))
    }

    @Test fun checkpointsSwitchBetweenTickAndRepeatingAlarmAndCancelOnPause() {
        val actions = mutableListOf<String>()
        val scheduler = SpokenCheckpointScheduler(
            { actions += "tick:$it" }, { actions += "cancel tick" },
            { actions += "alarm:$it" }, { actions += "cancel alarm" }, { actions += "save" },
        )
        scheduler.update(playingSpoken = true, offload = false)
        scheduler.tick()
        scheduler.update(playingSpoken = true, offload = true)
        scheduler.tick()
        scheduler.update(playingSpoken = true, offload = true)
        assertEquals(SpokenCheckpointMode.Alarm, scheduler.mode)
        scheduler.update(playingSpoken = false, offload = true)
        scheduler.update(playingSpoken = true, offload = true)
        scheduler.update(playingSpoken = true, offload = false)
        scheduler.update(playingSpoken = false, offload = false)
        assertEquals(listOf("tick:9000", "save", "tick:9000", "cancel tick", "alarm:120000",
            "cancel alarm", "alarm:120000", "cancel alarm", "tick:9000", "cancel tick"), actions)
        assertEquals(SpokenCheckpointMode.Off, scheduler.mode)
    }

    @UnstableApi
    @Test fun spokenSettingsAndMusicRestoreDoNotReadOrWriteTheOffloadPreference() {
        val changes = mutableListOf<Pair<String, Any?>>()
        val player = Proxy.newProxyInstance(ExoPlayer::class.java.classLoader, arrayOf(ExoPlayer::class.java)) { _, method, args ->
            assertTrue(method.name, method.name == "setPlaybackParameters" || method.name == "setSkipSilenceEnabled")
            changes += method.name to args?.singleOrNull()
            null
        } as ExoPlayer

        player.setSpokenOutput(10, false)
        player.setSpokenOutput(15, true)
        player.restoreMusicOutput()

        assertEquals(listOf(
            "setPlaybackParameters" to PlaybackParameters(1f), "setSkipSilenceEnabled" to false,
            "setPlaybackParameters" to PlaybackParameters(1.5f), "setSkipSilenceEnabled" to true,
            "setPlaybackParameters" to PlaybackParameters.DEFAULT, "setSkipSilenceEnabled" to false,
        ), changes)
    }
}
