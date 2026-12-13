package app.plait.backup

import java.io.File
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/**
 * Runs a script as root through Magisk's su (dev backend only; PlaitOS has no su).
 *
 * Always in the global mount namespace (--mount-master). su otherwise runs in this app's own namespace, where Android's
 * app data isolation hides every other app under /data/user and /data/user_de: their folders simply do not exist there,
 * so a backup found no data and a restore wrote into a throwaway tmpfs.
 */
object RootShell {
    private val SU = listOf("su", "--mount-master")

    class Result(val code: Int, val out: String, val err: String) {
        val ok get() = code == 0
    }

    fun run(script: String, timeoutMinutes: Long = 30): Result = runFor(script, timeoutMinutes * 60_000)

    private fun runFor(script: String, timeoutMs: Long): Result =
        runProcess(ProcessBuilder(SU), script, timeoutMs)

    internal fun runProcess(builder: ProcessBuilder, script: String, timeoutMs: Long): Result {
        return try {
            val p = builder.start()
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
            fun remaining() = (deadline - System.nanoTime()).coerceAtLeast(0)
            fun <T> worker(name: String, action: () -> T): FutureTask<T> =
                FutureTask(action).also { task -> thread(name = name, isDaemon = true) { task.run() } }

            try {
                val stdout = worker("PlaitRootOutput") { p.inputStream.bufferedReader().use { it.readText() } }
                val stderr = worker("PlaitRootError") { p.errorStream.bufferedReader().use { it.readText() } }
                val writer = worker("PlaitRootInput") {
                    // Passing the script on stdin keeps su from interpreting it as command-line arguments.
                    p.outputStream.bufferedWriter().use { it.write(script); it.write("\nexit \$?\n") }
                }
                if (!p.waitFor(remaining(), TimeUnit.NANOSECONDS)) throw TimeoutException()
                val out = stdout.get(remaining(), TimeUnit.NANOSECONDS)
                val err = stderr.get(remaining(), TimeUnit.NANOSECONDS)
                // If the shell failed before reading stdin, its exit status and stderr explain why.
                if (p.exitValue() == 0) writer.get(remaining(), TimeUnit.NANOSECONDS)
                Result(p.exitValue(), out, err)
            } finally {
                if (p.isAlive) p.destroyForcibly()
            }
        } catch (_: TimeoutException) {
            Result(-2, "", "timed out")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            Result(-1, "", e.message ?: e.toString())
        } catch (e: Exception) {
            Result(-1, "", e.cause?.message ?: e.message ?: e.toString())
        }
    }

    /** [s] as one single-quoted shell word, whatever it contains. */
    fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /**
     * Streams a root-only file into [consume]. [path] must be one of ours (fixed dirs, validated names): it is put
     * in a shell command.
     */
    fun <T> readFile(path: String, consume: (java.io.InputStream) -> T): T {
        val p = ProcessBuilder(SU + listOf("-c", "cat ${quote(path)}"))
            .redirectError(File("/dev/null")).start()
        try {
            p.outputStream.close()
            val result = p.inputStream.use(consume)
            check(p.waitFor() == 0) { "could not read $path" }
            return result
        } finally {
            p.destroy()
        }
    }

    /** Streams [produce]'s output into a file as root (created 0600). Same rule for [path] as [readFile]. */
    fun writeFile(path: String, produce: (java.io.OutputStream) -> Unit) {
        val p = ProcessBuilder(SU + listOf("-c", "umask 077; cat > ${quote(path)}"))
            .redirectOutput(File("/dev/null")).redirectError(File("/dev/null")).start()
        try {
            p.outputStream.use(produce)
            check(p.waitFor() == 0) { "could not write $path" }
        } finally {
            p.destroy()
        }
    }

    /** Null if root works, else what went wrong (su missing, denied, or not answered). */
    fun problem(): String? {
        val r = runFor("id -u", 15_000)
        return when {
            r.ok && r.out.trim() == "0" -> null
            // Magisk 31.1+ has no prompt: su waits until the app is switched on in the Superuser tab
            r.code == -2 -> "No answer from Magisk. Magisk 31.1 and later never ask: open Magisk > Superuser, " +
                "switch on Backup, then tap Try root again."
            r.code == -1 && r.err.contains("No such file", ignoreCase = true) ->
                "su not found: Magisk's su is not visible to this app"
            r.code == -1 -> "su could not run: ${r.err}"
            else -> "Root denied by Magisk (exit ${r.code}${r.err.trim().takeIf { it.isNotEmpty() }?.let { ": $it" } ?: ""}). " +
                "Check Magisk > Superuser > Backup."
        }
    }
}
