package app.plait.backup

import org.junit.Assert.assertEquals
import org.junit.Test

class ArchiveMergeTest {
    private fun a(pkg: String, size: Long, user: Int = 0) = ArchiveApp(pkg, user, setOf(Part.APK), size)

    @Test fun bothListsABackupOnBothPlacesOnceAsThePhones() {
        val phone = listOf(a("org.example.one", 1), a("org.example.two", 2))
        val share = listOf(a("org.example.two", 20), a("org.example.three", 30))
        val merged = ArchiveList.merge(phone, share, Where.ALL)
        assertEquals(listOf("org.example.one", "org.example.two", "org.example.three"), merged.map { it.packageName })
        assertEquals(2L, merged.first { it.packageName == "org.example.two" }.sizeBytes)
    }

    @Test fun anotherUsersBackupIsNotTheSameBackup() {
        val merged = ArchiveList.merge(listOf(a("org.example.one", 1, user = 0)), listOf(a("org.example.one", 5, user = 10)), Where.ALL)
        assertEquals(2, merged.size)
    }

    @Test fun phoneAndShareShowOnlyTheirOwn() {
        val phone = listOf(a("org.example.one", 1))
        val share = listOf(a("org.example.two", 2))
        assertEquals(phone, ArchiveList.merge(phone, share, Where.PHONE))
        assertEquals(share, ArchiveList.merge(phone, share, Where.SHARE))
    }
}
