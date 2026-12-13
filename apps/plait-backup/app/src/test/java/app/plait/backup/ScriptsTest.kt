package app.plait.backup

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ScriptsTest {
    @Test
    fun scriptsAreWrittenForOnDeviceTesting() {
        // Keep the generated scripts available for manual device testing.
        val dir = Files.createTempDirectory(File("/tmp").toPath(), "plait-device-scripts-").toFile()
        val pkg = System.getProperty("pkg") ?: "app.plait.testclient"
        File(dir, "backup.sh").writeText(DevRootBackend.backupScript(pkg, 0, Part.entries.toSet()))
        File(dir, "restore.sh").writeText(DevRootBackend.restoreScript(pkg, 0, Part.entries.toSet() - Part.APK))
        File(dir, "restore_apk.sh").writeText(DevRootBackend.restoreScript(pkg, 0, setOf(Part.APK)))
        assertTrue(File(dir, "backup.sh").readText().contains("apk.tar.zst"))
    }

    @Test
    fun onlyRealPackageNamesReachTheShell() {
        assertTrue(Layout.isSafePackage("com.example.app_2"))
        assertFalse(Layout.isSafePackage("com.example;rm -rf /"))
        assertFalse(Layout.isSafePackage("../../data"))
        assertFalse(Layout.isSafePackage("noDots"))
    }

    @Test
    fun unsuccessfulRootReplacementPreservesThePreviousArchive() {
        val root = java.nio.file.Files.createTempDirectory("plait-archive-swap").toFile()
        try {
            val dest = File(root, "user_0")
            val old = File(root, "user_0.old").apply { mkdir() }
            File(old, "previous").writeText("backup")
            val process = ProcessBuilder("sh", "-c", DevRootBackend.replaceArchiveScript(dest.path))
                .redirectErrorStream(true).start()
            process.inputStream.use { it.readBytes() }
            assertFalse(process.waitFor() == 0)
            assertTrue(File(dest, "previous").isFile)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rootListingFindsPhoneDataEvenWithoutAppBackups() {
        val root = java.nio.file.Files.createTempDirectory("plait-personal-list").toFile()
        try {
            val kind = Personal.SMS
            val dir = File(root, "personal/${kind.dirName}/user_10").apply { mkdirs() }
            File(dir, kind.fileName + ArchiveCrypto.SUFFIX).writeText("backup")
            val process = ProcessBuilder("sh", "-c", DevRootBackend.listScript(root.path))
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().use { it.readText() }
            org.junit.Assert.assertEquals(0, process.waitFor())
            val archive = DevRootBackend.parseList(output).single()
            org.junit.Assert.assertEquals(kind.target, archive.packageName)
            org.junit.Assert.assertEquals(10, archive.userId)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun rootCommandTimeoutAlsoCoversBlockedStdin() {
        val result = RootShell.runProcess(ProcessBuilder("sh", "-c", "exec sleep 2"), "#".repeat(1024 * 1024), 100)
        org.junit.Assert.assertEquals(-2, result.code)
    }

    @Test
    fun rootCommandDrainsBothStreamsAndKeepsTheExitStatus() {
        val result = RootShell.runProcess(ProcessBuilder("sh"), "echo output; echo error >&2; false", 5_000)
        org.junit.Assert.assertEquals(1, result.code)
        org.junit.Assert.assertEquals("output\n", result.out)
        org.junit.Assert.assertEquals("error\n", result.err)
    }
}
