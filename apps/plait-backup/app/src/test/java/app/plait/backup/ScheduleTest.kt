package app.plait.backup

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleTest {
    private val zone = ZoneId.of("America/Chicago")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, zone)

    @Test fun dailyLaterTodayOrTomorrow() {
        val s = BackupSchedule.Settings(enabled = true, hour = 2, minute = 0)
        assertEquals(at(2026, 12, 13, 2, 0), BackupSchedule.nextRun(at(2026, 12, 12, 17, 30), s))
        assertEquals(at(2026, 12, 12, 2, 0), BackupSchedule.nextRun(at(2026, 12, 12, 1, 59), s))
        // Exactly at the time: that run is happening, the next is tomorrow
        assertEquals(at(2026, 12, 13, 2, 0), BackupSchedule.nextRun(at(2026, 12, 12, 2, 0), s))
    }

    @Test fun weeklyOnTheChosenDay() {
        val s = BackupSchedule.Settings(enabled = true, hour = 3, minute = 30, weekday = DayOfWeek.SUNDAY)
        // Saturday Dec 12 2026 -> Sunday Dec 13
        assertEquals(at(2026, 12, 13, 3, 30), BackupSchedule.nextRun(at(2026, 12, 12, 12, 0), s))
        // Sunday after the time -> next Sunday
        assertEquals(at(2026, 12, 20, 3, 30), BackupSchedule.nextRun(at(2026, 12, 13, 4, 0), s))
    }

    @Test fun acrossTheSpringClockChange() {
        // Mar 8 2026, 2:30 AM does not exist in Chicago: the run moves to 3:30
        val s = BackupSchedule.Settings(enabled = true, hour = 2, minute = 30)
        assertEquals(at(2026, 3, 8, 3, 30), BackupSchedule.nextRun(at(2026, 3, 7, 23, 0), s))
    }

    @Test fun dailyAfterShiftedGapReturnsToTheConfiguredTime() {
        val s = BackupSchedule.Settings(enabled = true, hour = 2, minute = 30)
        assertEquals(at(2026, 3, 9, 2, 30), BackupSchedule.nextRun(at(2026, 3, 8, 3, 45), s))
    }

    @Test fun weeklyResolvesTheWallTimeOnTheSelectedDate() {
        val sunday = BackupSchedule.Settings(enabled = true, hour = 2, minute = 30, weekday = DayOfWeek.SUNDAY)
        assertEquals(at(2026, 3, 8, 3, 30), BackupSchedule.nextRun(at(2026, 3, 7, 23, 0), sunday))
        assertEquals(at(2026, 3, 15, 2, 30), BackupSchedule.nextRun(at(2026, 3, 8, 3, 45), sunday))
        assertEquals(at(2026, 3, 9, 2, 30),
            BackupSchedule.nextRun(at(2026, 3, 8, 1, 0), sunday.copy(weekday = DayOfWeek.MONDAY)))
    }

}
