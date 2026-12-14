package app.plait.shares

import android.database.Cursor
import android.database.MatrixCursor
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.ProxyFileDescriptorCallback
import android.os.storage.StorageManager
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.DocumentsContract.Root
import android.provider.DocumentsProvider
import android.system.ErrnoException
import android.system.OsConstants
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.FileNotFoundException

/**
 * The saved shares as storage roots, for Files and every app's file picker. A document id is
 * "<share id>/<path>" with "/" between folders ("ab12cd34/" is the share itself). Files are opened in place (a proxy
 * file descriptor reads and writes through the remote file system).
 */
class SharesProvider : DocumentsProvider() {

    private val rootColumns = arrayOf(Root.COLUMN_ROOT_ID, Root.COLUMN_FLAGS, Root.COLUMN_ICON, Root.COLUMN_TITLE,
        Root.COLUMN_SUMMARY, Root.COLUMN_DOCUMENT_ID)
    private val docColumns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE,
        Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED, Document.COLUMN_FLAGS)

    override fun onCreate(): Boolean {
        Scratch.dir = context!!.cacheDir
        return true
    }

    // ------------------------------------------------------------------ roots (no network: Files asks often)

    override fun queryRoots(projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: rootColumns)
        for (share in ShareStore.all(context!!)) {
            cursor.newRow()
                .add(Root.COLUMN_ROOT_ID, share.id)
                .add(Root.COLUMN_FLAGS, Root.FLAG_SUPPORTS_CREATE or Root.FLAG_SUPPORTS_IS_CHILD)
                .add(Root.COLUMN_ICON, app.plait.design.R.drawable.ps_lan)
                .add(Root.COLUMN_TITLE, share.title)
                .add(Root.COLUMN_SUMMARY, share.summary)
                .add(Root.COLUMN_DOCUMENT_ID, "${share.id}/")
        }
        cursor.setNotificationUri(context!!.contentResolver, DocumentsContract.buildRootsUri(ShareStore.AUTHORITY))
        return cursor
    }

    // ------------------------------------------------------------------ ids

    private data class Ref(val share: Share, val path: String) {
        val fs get() = Remotes.of(share)
        val name get() = path.substringAfterLast('/')
        val parentPath get() = path.substringBeforeLast('/', "")
        val parentId get() = "${share.id}/$parentPath"
        fun child(name: String) = Ref(share, if (path.isEmpty()) name else "$path/$name")
        val id get() = "${share.id}/$path"
    }

    private fun ref(documentId: String): Ref {
        val shareId = documentId.substringBefore('/')
        val share = ShareStore.get(context!!, shareId) ?: throw FileNotFoundException("No share $shareId")
        val path = documentPath(documentId) ?: throw FileNotFoundException(documentId)
        return Ref(share, path)
    }

    // ------------------------------------------------------------------ listing

    override fun queryDocument(documentId: String, projection: Array<out String>?): Cursor {
        val cursor = MatrixCursor(projection ?: docColumns)
        val ref = ref(documentId)
        val entry = try {
            ref.fs.stat(ref.path)
        } catch (e: Exception) {
            Log.w(TAG, "stat ${ref.id}", e)
            throw FileNotFoundException(ref.fs.describe(e))
        }
        addRow(cursor, ref, if (ref.path.isEmpty()) ref.share.title else entry.name, entry)
        return cursor
    }

    override fun queryChildDocuments(parentDocumentId: String, projection: Array<out String>?, sortOrder: String?): Cursor {
        val cursor = MatrixCursor(projection ?: docColumns)
        val parent = ref(parentDocumentId)
        try {
            for (e in parent.fs.list(parent.path)) {
                if (validDocumentName(e.name)) addRow(cursor, parent.child(e.name), e.name, e)
            }
        } catch (e: Exception) {
            Log.w(TAG, "list ${parent.id}", e)
            // Files shows this in place of the list
            cursor.extras = Bundle().apply { putString(DocumentsContract.EXTRA_ERROR, parent.fs.describe(e)) }
        }
        cursor.setNotificationUri(context!!.contentResolver,
            DocumentsContract.buildChildDocumentsUri(ShareStore.AUTHORITY, parentDocumentId))
        return cursor
    }

    private fun addRow(cursor: MatrixCursor, ref: Ref, name: String, e: RemoteEntry) {
        val common = Document.FLAG_SUPPORTS_DELETE or Document.FLAG_SUPPORTS_RENAME or Document.FLAG_SUPPORTS_MOVE
        val flags = when {
            ref.path.isEmpty() -> Document.FLAG_DIR_SUPPORTS_CREATE   // the share's top: not renamed, moved or deleted here
            e.dir -> Document.FLAG_DIR_SUPPORTS_CREATE or common
            else -> Document.FLAG_SUPPORTS_WRITE or common
        }
        cursor.newRow()
            .add(Document.COLUMN_DOCUMENT_ID, ref.id)
            .add(Document.COLUMN_DISPLAY_NAME, name)
            .add(Document.COLUMN_MIME_TYPE, if (e.dir) Document.MIME_TYPE_DIR else mimeOf(name))
            .add(Document.COLUMN_SIZE, if (e.dir) null else e.size)
            .add(Document.COLUMN_LAST_MODIFIED, e.modified)
            .add(Document.COLUMN_FLAGS, flags)
    }

    private fun mimeOf(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase()
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
    }

    override fun isChildDocument(parentDocumentId: String, documentId: String) =
        isDocumentDescendant(parentDocumentId, documentId)

    // ------------------------------------------------------------------ open in place

    override fun openDocument(documentId: String, mode: String, signal: CancellationSignal?): ParcelFileDescriptor {
        val ref = ref(documentId)
        val pfdMode = ParcelFileDescriptor.parseMode(mode)
        // MODE_READ_WRITE is READ_ONLY | WRITE_ONLY: the write bit alone says whether the file is written
        val writing = (pfdMode and ParcelFileDescriptor.MODE_WRITE_ONLY) != 0
        // "w" (write only, no append) replaces the file: since Android 10 it often comes without MODE_TRUNCATE, and
        // not truncating would leave the old file's tail after a shorter save
        val writeOnly = writing && (pfdMode and ParcelFileDescriptor.MODE_READ_ONLY) == 0 && (pfdMode and ParcelFileDescriptor.MODE_APPEND) == 0
        val truncate = (pfdMode and ParcelFileDescriptor.MODE_TRUNCATE) != 0 || writeOnly
        signal?.throwIfCanceled()
        if (ref.path.isEmpty()) throw FileNotFoundException(documentId)
        val file = try {
            val app = context!!.applicationContext
            Remotes.openForProvider(ref.share, ref.path, writing, truncate) { scratch ->
                PendingSaveNotifications.retain(app, ref.share, ref.path, ref.name, scratch)
            }
        } catch (e: Exception) {
            throw FileNotFoundException(ref.fs.describe(e))
        }
        // One thread per open file: reads of two files don't wait on each other
        val thread = HandlerThread("share:${ref.name}")
        try {
            signal?.throwIfCanceled()
            thread.start()
            val storage = context!!.getSystemService(StorageManager::class.java)
            return storage.openProxyFileDescriptor(pfdMode, RemoteFileCallback(file, writing, thread) {
                if (writing) notifyChildren(ref.parentId)
            }, Handler(thread.looper))
        } catch (e: Exception) {
            runCatching { file.close() }
            thread.quitSafely()
            throw e
        }
    }

    private class RemoteFileCallback(
        private val file: RemoteFile,
        private val writing: Boolean,
        private val thread: HandlerThread,
        private val onClosed: () -> Unit,
    ) : ProxyFileDescriptorCallback() {
        private var size = file.size

        override fun onGetSize() = size

        override fun onRead(offset: Long, length: Int, data: ByteArray): Int = io {
            var done = 0
            while (done < length) {
                val n = file.read(offset + done, data, done, length - done)
                if (n <= 0) break
                done += n
            }
            done
        }

        override fun onWrite(offset: Long, length: Int, data: ByteArray): Int = io {
            if (!writing) throw ErrnoException("write", OsConstants.EBADF)
            file.write(offset, data, 0, length)
            if (offset + length > size) size = offset + length
            length
        }

        override fun onFsync() { io { file.flush() } }

        override fun onRelease() {
            try {
                file.close()
            } catch (e: Exception) {
                Log.w(TAG, "io", e)
            } finally {
                thread.quitSafely()
                onClosed()
            }
        }

        private fun <T> io(block: () -> T): T = try {
            block()
        } catch (e: ErrnoException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "io", e)
            throw ErrnoException("share", OsConstants.EIO)
        }
    }

    // ------------------------------------------------------------------ changes

    override fun createDocument(parentDocumentId: String, mimeType: String, displayName: String): String {
        val parent = ref(parentDocumentId)
        try {
            val ref = parent.child(freeName(parent, displayName))
            if (mimeType == Document.MIME_TYPE_DIR) parent.fs.mkdir(ref.path) else parent.fs.createFile(ref.path)
            notifyChildren(parent.id)
            return ref.id
        } catch (e: Exception) {
            throw IllegalStateException(parent.fs.describe(e), e)
        }
    }

    /** "name", else "name (1).ext", "name (2).ext"… */
    private fun freeName(parent: Ref, wanted: String): String {
        val clean = wanted.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "Untitled" }
        require(validDocumentName(clean))
        if (!parent.fs.exists(parent.child(clean).path)) return clean
        val base = clean.substringBeforeLast('.', clean)
        val ext = clean.substringAfterLast('.', "").let { if (it.isEmpty() || it == clean) "" else ".$it" }
        for (i in 1..999) {
            val candidate = "$base ($i)$ext"
            if (!parent.fs.exists(parent.child(candidate).path)) return candidate
        }
        throw java.io.IOException("Something by that name is already there.")
    }

    override fun deleteDocument(documentId: String) {
        val ref = ref(documentId)
        if (ref.path.isEmpty()) throw UnsupportedOperationException("The share itself can't be deleted")
        try {
            ref.fs.delete(ref.path)
        } catch (e: Exception) {
            throw IllegalStateException(ref.fs.describe(e), e)
        }
        notifyChildren(ref.parentId)
    }

    override fun renameDocument(documentId: String, displayName: String): String {
        val ref = ref(documentId)
        require(validDocumentName(displayName))
        val target = Ref(ref.share, ref.parentPath).child(displayName)
        move(ref, target)
        notifyChildren(ref.parentId)
        return target.id
    }

    override fun moveDocument(sourceDocumentId: String, sourceParentDocumentId: String, targetParentDocumentId: String): String {
        val ref = ref(sourceDocumentId)
        val sourceParent = ref(sourceParentDocumentId)
        require(sourceParent.share.id == ref.share.id && sourceParent.path == ref.parentPath)
        val targetParent = ref(targetParentDocumentId)
        // Between shares Files copies and deletes instead
        if (targetParent.share.id != ref.share.id) throw UnsupportedOperationException("Move between shares")
        val target = targetParent.child(ref.name)
        move(ref, target)
        notifyChildren(sourceParentDocumentId)
        notifyChildren(targetParentDocumentId)
        return target.id
    }

    private fun move(from: Ref, to: Ref) {
        require(from.path.isNotEmpty() && to.path.isNotEmpty())
        try {
            from.fs.rename(from.path, to.path)
        } catch (e: Exception) {
            throw IllegalStateException(from.fs.describe(e), e)
        }
    }

    private fun notifyChildren(parentDocumentId: String) {
        context!!.contentResolver.notifyChange(
            DocumentsContract.buildChildDocumentsUri(ShareStore.AUTHORITY, parentDocumentId), null)
    }

    private companion object { const val TAG = "PlaitShares" }
}

internal fun validDocumentName(name: String): Boolean =
    name.isNotEmpty() && name != "." && name != ".." &&
        name.none { it == '/' || it == '\\' || it.code == 0 || it == '\r' || it == '\n' }

internal fun documentPath(id: String): String? {
    val path = id.substringAfter('/', "").trimEnd('/')
    return path.takeIf { it.isEmpty() || it.split('/').all(::validDocumentName) }
}

internal fun isDocumentDescendant(parentId: String, childId: String): Boolean {
    if (parentId.substringBefore('/') != childId.substringBefore('/')) return false
    val parent = documentPath(parentId) ?: return false
    val child = documentPath(childId) ?: return false
    return child.isNotEmpty() && (parent.isEmpty() || child.startsWith("$parent/"))
}
