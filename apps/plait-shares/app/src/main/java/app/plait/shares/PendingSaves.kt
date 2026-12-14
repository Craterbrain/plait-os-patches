package app.plait.shares

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.util.Properties
import java.util.UUID

internal data class PendingSave(
    val id: String,
    val shareId: String,
    val shareTitle: String,
    val path: String,
    val name: String,
    val time: Long,
    val destination: String,
    val retryFailed: Boolean = false,
)

/** Entries with metadata and a payload are committed saves. All access is from I/O workers. */
internal class PendingSaveStore(private val root: File) {
    fun retain(
        scratch: File,
        shareId: String,
        shareTitle: String,
        path: String,
        name: String,
        destination: String,
    ): PendingSave = synchronized(lock) {
        val save = PendingSave(UUID.randomUUID().toString(), shareId, shareTitle, path, name,
            System.currentTimeMillis(), destination)
        val dir = File(root, save.id)
        if (!dir.mkdirs()) throw IOException("Could not create pending-save directory")
        try {
            writeMetadata(dir, save)
            // Sibling app-private cache and files directories are on the same filesystem.
            Files.move(scratch.toPath(), payload(dir).toPath(), ATOMIC_MOVE)
        } catch (e: Exception) {
            if (!payload(dir).exists()) dir.deleteRecursively()
            throw e
        }
        save
    }

    fun all(): List<PendingSave> = synchronized(lock) {
        root.listFiles().orEmpty().mapNotNull { read(it.name) }
    }

    sealed interface Retry {
        data object Missing : Retry
        data object Saved : Retry
        data class Failed(val save: PendingSave, val cause: Exception) : Retry
    }

    fun retry(id: String, upload: (PendingSave, File) -> Unit): Retry = synchronized(lock) {
        val save = read(id) ?: return@synchronized Retry.Missing
        val dir = File(root, save.id)
        try {
            upload(save, payload(dir))
        } catch (e: Exception) {
            val failed = save.copy(retryFailed = true)
            runCatching { writeMetadata(dir, failed) }.onFailure { e.addSuppressed(it) }
            return@synchronized Retry.Failed(failed, e)
        }
        remove(dir)
        Retry.Saved
    }

    fun discard(id: String) = synchronized(lock) {
        val save = read(id) ?: return@synchronized
        remove(File(root, save.id))
    }

    private fun read(id: String): PendingSave? = runCatching {
        if (UUID.fromString(id).toString() != id) return null
        val dir = File(root, id)
        if (!payload(dir).isFile) return null
        val metadata = Properties().apply { File(dir, META).inputStream().use { load(it) } }
        PendingSave(id, metadata.getProperty("shareId"), metadata.getProperty("shareTitle"),
            metadata.getProperty("path"), metadata.getProperty("name"), metadata.getProperty("time").toLong(),
            metadata.getProperty("destination"), metadata.getProperty("retryFailed").toBoolean())
    }.getOrNull()

    private fun writeMetadata(dir: File, save: PendingSave) {
        val metadata = Properties().apply {
            setProperty("shareId", save.shareId)
            setProperty("shareTitle", save.shareTitle)
            setProperty("path", save.path)
            setProperty("name", save.name)
            setProperty("time", save.time.toString())
            setProperty("destination", save.destination)
            setProperty("retryFailed", save.retryFailed.toString())
        }
        val temp = File(dir, "metadata.new")
        temp.outputStream().use {
            metadata.store(it, null)
            it.fd.sync()
        }
        Files.move(temp.toPath(), File(dir, META).toPath(), ATOMIC_MOVE)
    }

    private fun remove(dir: File) {
        if (!payload(dir).delete() && payload(dir).exists()) throw IOException("Could not delete pending copy")
        dir.deleteRecursively()
    }

    private fun payload(dir: File) = File(dir, "data")

    private companion object {
        val lock = Any()
        const val META = "metadata"
    }
}
