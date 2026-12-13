package app.plait.backup

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.core.content.edit
import java.io.File
import java.io.IOException

/**
 * A network share as a second home for backups: a folder that Plait Shares (SMB, NFS, SFTP, FTP, WebDAV) offers through
 * Android's document picker. It holds the same tree as the archive folder on the phone (`apps/<pkg>/user_N`,
 * `personal/<kind>/user_N`), so the folder on the share is itself a valid archive folder. Backups are made on the phone
 * as always, then copied there; a backup that is only on the share is copied back to the phone before it is restored.
 *
 * Every copy lands under a `.partial` name first and replaces the old copy only once it is complete, so an interrupted
 * copy never leaves a half backup under the real name, on either side.
 */
class ShareTarget(private val context: Context) {
    private val resolver: ContentResolver get() = context.contentResolver
    private val prefs get() = context.getSharedPreferences("app", Context.MODE_PRIVATE)

    /** The chosen folder (a tree URI from the picker), or null when no share is set up. */
    val tree: Uri? get() = prefs.getString(PREF_TREE, null)?.let(Uri::parse)
    /** Copy each new backup to the share once it is made on the phone. */
    var copyAfterBackup: Boolean
        get() = prefs.getBoolean(PREF_AUTO, true)
        set(value) = prefs.edit { putBoolean(PREF_AUTO, value) }

    /** What to show for the folder: its name in the picker, kept from when it was chosen. */
    val label: String? get() = prefs.getString(PREF_LABEL, null)

    fun choose(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        tree?.takeIf { it != uri }?.let { old -> runCatching { resolver.releasePersistableUriPermission(old, flags) } }
        resolver.takePersistableUriPermission(uri, flags)
        val name = runCatching { describe(uri) }.getOrNull()
        prefs.edit { putString(PREF_TREE, uri.toString()); putString(PREF_LABEL, name) }
    }

    fun forget() {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        tree?.let { runCatching { resolver.releasePersistableUriPermission(it, flags) } }
        prefs.edit { remove(PREF_TREE); remove(PREF_LABEL) }
    }

    /** The folder's name, as the share shows it. */
    private fun describe(tree: Uri): String {
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val folder = query(DocumentsContract.buildDocumentUriUsingTree(tree, rootId), arrayOf(Document.COLUMN_DISPLAY_NAME)) {
            if (it.moveToFirst()) it.getString(0) else null
        }
        return folder ?: tree.lastPathSegment.orEmpty()
    }

    /** Whether the folder can still be reached (the grant held, the server answered). Null when fine, else why not. */
    fun problem(): String? {
        val t = tree ?: return "No network share is set up"
        if (resolver.persistedUriPermissions.none { it.uri == t && it.isWritePermission }) return "Access to the share folder was lost: choose it again"
        return try {
            children(t, DocumentsContract.getTreeDocumentId(t))
            null
        } catch (e: Exception) {
            e.message ?: "The share did not answer"
        }
    }

    // ------------------------------------------------------------------ listing

    /** The backups on the share, as [SystemBackend.listArchives] lists the phone's. */
    fun listArchives(): List<ArchiveApp> {
        val t = tree ?: return emptyList()
        val root = DocumentsContract.getTreeDocumentId(t)
        val top = children(t, root)
        val apps = top.firstOrNull { it.dir && it.name == "apps" }?.let { appsDir ->
            children(t, appsDir.id).filter { it.dir && Layout.isSafePackage(it.name) }.flatMap { pkgDir ->
                children(t, pkgDir.id).filter { it.dir }.mapNotNull { userDir ->
                    val user = Layout.archiveUserId(userDir.name) ?: return@mapNotNull null
                    val files = children(t, userDir.id)
                    val names = files.map { it.name }.toSet()
                    val parts = Part.entries.filter { p -> p.fileName in names || p.fileName + ArchiveCrypto.SUFFIX in names }.toSet()
                    if (parts.isEmpty()) return@mapNotNull null
                    val label = files.firstOrNull { it.name == AppMeta.LABEL }?.let { readBounded(t, it, AppMeta.MAX_LABEL_BYTES) }
                        ?.let { AppMeta.parseLabel(it.decodeToString()) }
                    val icon = files.firstOrNull { it.name == AppMeta.ICON }?.let { readBounded(t, it, AppMeta.MAX_ICON_BYTES) }
                        ?.takeIf(AppMeta::looksLikeIcon)
                    ArchiveApp(pkgDir.name, user, parts, files.sumOf { it.size }, label, icon)
                }
            }
        }.orEmpty()
        val personal = top.firstOrNull { it.dir && it.name == "personal" }?.let { personalDir ->
            val kinds = children(t, personalDir.id).filter { it.dir }
            Personal.entries.flatMap { kind ->
                val kindDir = kinds.firstOrNull { it.name == kind.dirName } ?: return@flatMap emptyList()
                children(t, kindDir.id).filter { it.dir }.mapNotNull { userDir ->
                    val user = Layout.archiveUserId(userDir.name) ?: return@mapNotNull null
                    val files = children(t, userDir.id)
                    if (files.none { it.name == kind.fileName || it.name == kind.fileName + ArchiveCrypto.SUFFIX }) return@mapNotNull null
                    ArchiveApp(kind.target, user, emptySet(), treeSize(t, files))
                }
            }
        }.orEmpty()
        return apps.sortedBy { it.packageName } + personal
    }

    // ------------------------------------------------------------------ copying

    /** Copies the phone's backup at [relative] (see [Layout.archiveRelative]) to the same place on the share. */
    fun upload(relative: String, local: File, progress: (Long) -> Unit = {}) {
        val t = tree ?: throw IOException("No network share is set up")
        require(local.isDirectory) { "No backup at $relative on this phone" }
        val segments = relative.split('/')
        var parent = DocumentsContract.getTreeDocumentId(t)
        for (segment in segments.dropLast(1)) parent = ensureDir(t, parent, segment)
        val name = segments.last()
        val partial = "$name$PARTIAL"
        children(t, parent).firstOrNull { it.name == partial }?.let { deleteTree(t, it) }
        val staging = createDir(t, parent, partial)
        var copied = 0L
        fun copyDir(from: File, to: String) {
            for (f in from.listFiles().orEmpty().sortedBy { it.name }) {
                if (f.isDirectory) copyDir(f, createDir(t, to, f.name))
                else {
                    val uri = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(t, to), MIME_BINARY, f.name)
                        ?: throw IOException("The share refused ${f.name}")
                    resolver.openOutputStream(uri, "w")?.use { out ->
                        f.inputStream().use { input -> copyStream(input, out) { copied += it; progress(copied) } }
                    } ?: throw IOException("The share could not open ${f.name} for writing")
                }
            }
        }
        try {
            copyDir(local, staging)
        } catch (e: Exception) {
            runCatching { deleteTree(t, Entry(staging, partial, true, 0)) }
            throw e
        }
        replace(t, parent, staging, name)
    }

    /** Copies the share's backup at [relative] to [local] on the phone, replacing what is there only once it is complete. */
    fun download(relative: String, local: File, progress: (Long) -> Unit = {}) {
        val t = tree ?: throw IOException("No network share is set up")
        val source = find(t, relative) ?: throw IOException("The backup is no longer on the share")
        val partial = File(local.parentFile, local.name + PARTIAL)
        partial.deleteRecursively()
        if (!partial.mkdirs()) throw IOException("Could not make ${partial.path}")
        var copied = 0L
        fun copyDir(from: String, to: File) {
            for (e in children(t, from)) {
                val target = File(to, e.name)
                if (e.dir) {
                    if (!target.mkdir()) throw IOException("Could not make ${target.path}")
                    copyDir(e.id, target)
                } else {
                    resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(t, e.id))?.use { input ->
                        target.outputStream().use { out -> copyStream(input, out) { copied += it; progress(copied) } }
                    } ?: throw IOException("The share could not open ${e.name}")
                }
            }
        }
        try {
            copyDir(source.id, partial)
        } catch (e: Exception) {
            partial.deleteRecursively()
            throw e
        }
        val old = File(local.parentFile, local.name + OLD)
        old.deleteRecursively()
        if (local.exists() && !local.renameTo(old)) throw IOException("Could not move the old backup aside")
        if (!partial.renameTo(local)) {
            old.renameTo(local)
            throw IOException("Could not put the copied backup in place")
        }
        old.deleteRecursively()
    }

    /** Removes the share's backup at [relative] (and its app folder once nothing else is in it). True when it is gone. */
    fun delete(relative: String): Boolean {
        val t = tree ?: return true
        val segments = relative.split('/')
        val entry = find(t, relative) ?: return true
        deleteTree(t, entry)
        // The app's folder (apps/<pkg>), once no user's backup is left in it
        find(t, segments.dropLast(1).joinToString("/"))?.let { parent ->
            if (segments.size == 3 && children(t, parent.id).isEmpty()) runCatching { deleteDoc(t, parent.id) }
        }
        return true
    }

    // ------------------------------------------------------------------ documents

    private data class Entry(val id: String, val name: String, val dir: Boolean, val size: Long)

    private fun children(t: Uri, parentId: String): List<Entry> =
        query(DocumentsContract.buildChildDocumentsUriUsingTree(t, parentId), COLUMNS) { c ->
            buildList {
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    add(Entry(c.getString(0), name, c.getString(2) == Document.MIME_TYPE_DIR, if (c.isNull(3)) 0L else c.getLong(3)))
                }
            }
        } ?: throw IOException("The share did not list a folder")

    private fun find(t: Uri, relative: String): Entry? {
        var current = Entry(DocumentsContract.getTreeDocumentId(t), "", true, 0)
        for (segment in relative.split('/').filter { it.isNotEmpty() }) {
            current = children(t, current.id).firstOrNull { it.name == segment } ?: return null
        }
        return current
    }

    private fun ensureDir(t: Uri, parentId: String, name: String): String =
        children(t, parentId).firstOrNull { it.name == name }?.let { if (it.dir) it.id else throw IOException("$name on the share is a file") }
            ?: createDir(t, parentId, name)

    private fun createDir(t: Uri, parentId: String, name: String): String {
        val uri = DocumentsContract.createDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(t, parentId), Document.MIME_TYPE_DIR, name)
            ?: throw IOException("The share refused the folder $name")
        // A provider that already had the name gives the new folder another one ("name (1)"): that is not the folder asked for
        val made = children(t, parentId).firstOrNull { it.id == DocumentsContract.getDocumentId(uri) }
        if (made != null && made.name != name) {
            runCatching { deleteDoc(t, made.id) }
            throw IOException("$name is already on the share")
        }
        return DocumentsContract.getDocumentId(uri)
    }

    /** Puts the complete copy [stagingId] in place as [name], keeping the old copy until the swap has worked. */
    private fun replace(t: Uri, parentId: String, stagingId: String, name: String) {
        val siblings = children(t, parentId)
        siblings.firstOrNull { it.name == "$name$OLD" }?.let { deleteTree(t, it) }
        val current = siblings.firstOrNull { it.name == name }
        val oldId = current?.let { renameDoc(t, it.id, "$name$OLD") }
        try {
            renameDoc(t, stagingId, name)
        } catch (e: Exception) {
            if (oldId != null) runCatching { renameDoc(t, oldId, name) }
            throw e
        }
        if (oldId != null) runCatching { deleteTree(t, Entry(oldId, "$name$OLD", true, 0)) }
    }

    private fun renameDoc(t: Uri, id: String, name: String): String {
        val renamed = DocumentsContract.renameDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(t, id), name)
            ?: throw IOException("The share could not rename to $name")
        return DocumentsContract.getDocumentId(renamed)
    }

    /** Deletes children first: not every server removes a folder that still has files in it. */
    private fun deleteTree(t: Uri, entry: Entry) {
        if (entry.dir) children(t, entry.id).forEach { deleteTree(t, it) }
        deleteDoc(t, entry.id)
    }

    private fun deleteDoc(t: Uri, id: String) {
        if (!DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(t, id))) {
            throw IOException("The share could not delete a file")
        }
    }

    private fun treeSize(t: Uri, entries: List<Entry>): Long = entries.sumOf { if (it.dir) treeSize(t, children(t, it.id)) else it.size }

    private fun readBounded(t: Uri, entry: Entry, max: Int): ByteArray? {
        if (entry.size > max) return null
        return runCatching {
            resolver.openInputStream(DocumentsContract.buildDocumentUriUsingTree(t, entry.id))?.use { input ->
                val bytes = input.readNBytesCompat(max + 1)
                bytes.takeIf { it.size <= max }
            }
        }.getOrNull()
    }

    private fun <T> query(uri: Uri, projection: Array<String>, read: (android.database.Cursor) -> T): T? =
        resolver.query(uri, projection, null, null, null)?.use(read)

    companion object {
        const val SHARES_AUTHORITY = "app.plait.shares.documents"
        const val SHARES_PACKAGE = "app.plait.shares"
        private const val PREF_TREE = "share_tree"
        private const val PREF_LABEL = "share_label"
        private const val PREF_AUTO = "share_copy_after_backup"
        internal const val PARTIAL = ".partial"
        internal const val OLD = ".old"
        private const val MIME_BINARY = "application/octet-stream"
        private val COLUMNS = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)

        fun sharesInstalled(context: Context) =
            runCatching { context.packageManager.getPackageInfo(SHARES_PACKAGE, 0) }.isSuccess
    }
}

/** Copies in 1 MiB blocks, reporting each block's size. */
internal fun copyStream(input: java.io.InputStream, output: java.io.OutputStream, onBlock: (Int) -> Unit) {
    val buffer = ByteArray(1 shl 20)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        output.write(buffer, 0, n)
        onBlock(n)
    }
}

/** Up to [limit] bytes, without reading further. */
internal fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}
