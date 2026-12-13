package app.plait.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class AppModeTest {
    @Test
    fun modeCyclesBackToFull() {
        assertEquals(AppMode.APK, AppMode.FULL.next())
        assertEquals(AppMode.DATA, AppMode.APK.next())
        assertEquals(AppMode.FULL, AppMode.DATA.next())
    }

    @Test
    fun apkAndDataModesPartitionTheFullBackup() {
        assertEquals(Part.entries.toSet(), AppMode.FULL.parts)
        assertEquals(setOf(Part.APK), AppMode.APK.parts)
        assertEquals(Part.entries.toSet() - Part.APK, AppMode.DATA.parts)
    }
}
