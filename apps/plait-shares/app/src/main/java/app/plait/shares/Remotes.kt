package app.plait.shares

import android.os.Parcel
import android.os.ParcelFileDescriptor
import android.util.Log
import app.plait.shares.nfs.AuthSys
import app.plait.shares.nfs.Connector
import app.plait.shares.nfs.Export
import app.plait.shares.nfs.Mount
import app.plait.shares.nfs.Nfs3Session
import app.plait.shares.nfs.RpcConnection
import app.plait.shares.nfs.plainConnector
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2CreateOptions
import com.hierynomus.mssmb2.SMB2ShareAccess
import java.io.Closeable
import java.io.FileInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.EnumSet

/** A file or folder on a share. */
data class RemoteEntry(val name: String, val dir: Boolean, val size: Long?, val modified: Long?)

/** An open file on a share, read and written at offsets. */
interface RemoteFile : Closeable {
    val size: Long
    fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int
    fun write(offset: Long, src: ByteArray, srcOffset: Int, length: Int)
    fun flush()
}

/** What the Files provider needs from a share, the same for SMB and NFS. Paths use "/"; "" is the share's top. */
interface RemoteFs {
    fun stat(path: String): RemoteEntry
    fun list(path: String): List<RemoteEntry>
    fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile
    fun exists(path: String): Boolean
    fun mkdir(path: String)
    fun createFile(path: String)
    /** A file, or a folder with everything in it. */
    fun delete(path: String)
    fun rename(from: String, to: String)
    /** Words for a person about [e], which a call on this share threw. */
    fun describe(e: Throwable): String
}

/**
 * The share's file system: one per saved share. Its connection closes after [IDLE_MS] without use (no call running,
 * no file open) and is made again on the next call, so nothing is held open to a server while no share is in use.
 */
object Remotes {
    /** How long an unused share keeps its connection. */
    const val IDLE_MS = 60_000L

    private val open = HashMap<Share, IdleFs>()
    private val retired = mutableSetOf<Share>()
    private val sweeper = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "shares-idle").apply { isDaemon = true }
    }.also { it.scheduleWithFixedDelay({ runCatching { sweep() } }, 15, 15, java.util.concurrent.TimeUnit.SECONDS) }

    fun of(share: Share): RemoteFs = pooled(share)

    internal fun openForProvider(
        share: Share,
        path: String,
        write: Boolean,
        truncate: Boolean,
        retainFailedSave: (File) -> Unit,
    ): RemoteFile = pooled(share).open(path, write, truncate, retainFailedSave)

    @Synchronized
    private fun pooled(share: Share): IdleFs = open.getOrPut(share) {
        IdleFs(share) {
            when (share.server.protocol) {
                Protocol.SMB -> SmbFs(share)
                Protocol.NFS -> NfsFs(share)
                else -> protocolFs(share)
            }
        }
    }

    @Synchronized
    fun retire(shares: Collection<Share>) {
        retired += shares.filter { it in open }
    }

    @Synchronized
    fun forget() {
        open.values.forEach { it.closeNow() }
        open.clear()
        retired.clear()
    }

    /** Closes the connections of shares unused for [IDLE_MS]. */
    @Synchronized
    fun sweep(now: Long = monotonicMs()) {
        val idle = open.values.filter { it.idleSince(now) >= IDLE_MS }
        for (fs in idle) {
            if (fs.share.server.protocol == Protocol.SMB) {
                // SMB shares of one server share its sign-in: it goes only when none of them is in use
                val siblings = open.values.filter { it.share.server == fs.share.server }
                if (siblings.all { it.idleSince(now) >= IDLE_MS } && siblings.all { it.closeIfIdle(now) }) Smb.drop(fs.share.server)
            } else {
                fs.closeIfIdle(now)
            }
        }
        retired.removeAll { share ->
            if (open[share]?.idleSince(now)?.let { it >= IDLE_MS } == true) {
                open.remove(share)
                true
            } else false
        }
    }
}

/**
 * Counts what is in use on a share (calls running, files open) and when it was last used; [closeIfIdle] closes the
 * connection only when nothing is, and the next call opens a new one ([make]).
 */
internal class IdleFs(
    val share: Share,
    private val clock: () -> Long = ::monotonicMs,
    private val make: () -> RemoteFs,
) : RemoteFs {
    private var inner: RemoteFs? = null
    private var busy = 0
    private var lastUse = clock()

    @Synchronized
    private fun enter(): RemoteFs {
        val fs = inner ?: make().also { inner = it }
        busy++
        return fs
    }
    @Synchronized private fun exit() { busy--; lastUse = clock() }

    private inline fun <T> use(block: (RemoteFs) -> T): T {
        val fs = enter()
        try { return block(fs) } finally { exit() }
    }

    /** How long nothing has been in use (0 while something is). */
    @Synchronized fun idleSince(now: Long) = if (busy > 0) 0 else now - lastUse

    /** Closes the connection if still unused; true when nothing is open now. */
    @Synchronized
    fun closeIfIdle(now: Long): Boolean {
        if (busy > 0 || now - lastUse < Remotes.IDLE_MS) return false
        closeNow()
        return true
    }

    @Synchronized
    fun closeNow() {
        (inner as? Closeable)?.let { runCatching { it.close() } }
        inner = null
    }

    override fun stat(path: String) = use { it.stat(path) }
    override fun list(path: String) = use { it.list(path) }
    override fun exists(path: String) = use { it.exists(path) }
    override fun mkdir(path: String) = use { it.mkdir(path) }
    override fun createFile(path: String) = use { it.createFile(path) }
    override fun delete(path: String) = use { it.delete(path) }
    override fun rename(from: String, to: String) = use { it.rename(from, to) }
    override fun describe(e: Throwable) = describeRemoteError(e, share.server)

    /** An open file counts as in use until it is closed. */
    override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile =
        open(path, write, truncate, null)

    internal fun open(
        path: String,
        write: Boolean,
        truncate: Boolean,
        retainFailedSave: ((File) -> Unit)?,
    ): RemoteFile {
        val fs = enter()
        val file = try { fs.open(path, write, truncate) } catch (e: Throwable) { exit(); throw e }
        if (file is WholeFileUpload) file.retainFailedSave = retainFailedSave
        return object : RemoteFile by file {
            private var closed = false
            @Synchronized
            override fun close() {
                if (closed) return
                closed = true
                try { file.close() } finally { exit() }
            }
        }
    }
}

// ---------------------------------------------------------------------- SMB

private class SmbFs(private val share: Share) : RemoteFs {
    private fun smb(path: String) = path.replace('/', '\\')

    override fun stat(path: String): RemoteEntry {
        if (path.isEmpty()) return RemoteEntry(share.title, true, null, null)
        val info = Smb.onShare(share) { it.getFileInformation(smb(path)) }
        return RemoteEntry(path.substringAfterLast('/'), info.standardInformation.isDirectory,
            info.standardInformation.endOfFile, info.basicInformation.lastWriteTime.toEpochMillis())
    }

    override fun list(path: String): List<RemoteEntry> = Smb.onShare(share) { it.list(smb(path)) }.mapNotNull { e ->
        if (e.fileName == "." || e.fileName == "..") return@mapNotNull null
        val a = e.fileAttributes
        // Windows' own (desktop.ini, $RECYCLE.BIN): hidden and system; plain hidden files stay for Show hidden files
        if ((a and FileAttributes.FILE_ATTRIBUTE_SYSTEM.value) != 0L && (a and FileAttributes.FILE_ATTRIBUTE_HIDDEN.value) != 0L) return@mapNotNull null
        RemoteEntry(e.fileName, (a and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L, e.endOfFile, e.lastWriteTime.toEpochMillis())
    }

    override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile {
        val file = Smb.onShare(share) { s ->
            s.openFile(smb(path),
                if (write) EnumSet.of(AccessMask.GENERIC_READ, AccessMask.GENERIC_WRITE) else EnumSet.of(AccessMask.GENERIC_READ),
                null, SMB2ShareAccess.ALL,
                when {
                    truncate -> SMB2CreateDisposition.FILE_OVERWRITE_IF
                    write -> SMB2CreateDisposition.FILE_OPEN_IF
                    else -> SMB2CreateDisposition.FILE_OPEN
                },
                EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE))
        }
        return object : RemoteFile {
            override val size get() = file.fileInformation.standardInformation.endOfFile
            override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int) = file.read(dest, offset, destOffset, length)
            override fun write(offset: Long, src: ByteArray, srcOffset: Int, length: Int) { file.write(src, offset, srcOffset, length) }
            override fun flush() = file.flush()
            override fun close() = file.close()
        }
    }

    override fun exists(path: String) = Smb.onShare(share) { it.fileExists(smb(path)) || it.folderExists(smb(path)) }

    override fun mkdir(path: String) = Smb.onShare(share) { it.mkdir(smb(path)) }

    override fun createFile(path: String) = Smb.onShare(share) { s ->
        s.openFile(smb(path), EnumSet.of(AccessMask.GENERIC_WRITE), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_CREATE, EnumSet.of(SMB2CreateOptions.FILE_NON_DIRECTORY_FILE)).close()
    }

    override fun delete(path: String) = Smb.onShare(share) { s ->
        if (s.folderExists(smb(path))) s.rmdir(smb(path), true) else s.rm(smb(path))
    }

    override fun rename(from: String, to: String) = Smb.onShare(share) { s ->
        s.open(smb(from), EnumSet.of(AccessMask.DELETE, AccessMask.GENERIC_READ), null, SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN, null).use { it.rename(smb(to), false) }
    }

    override fun describe(e: Throwable) = Smb.describe(e, share.server)
}

// ---------------------------------------------------------------------- NFS

private class NfsFs(share: Share) : RemoteFs, Closeable {
    private val server = share.server
    private val session = Nfs3Session(server.host, share.name, AuthSys(server.login.uid, server.login.gid),
        Nfs.connector, nfsPort = server.port, mountPort = server.mountPort)
    private val title = share.title

    override fun stat(path: String): RemoteEntry {
        if (path.isEmpty()) return RemoteEntry(title, true, null, null)
        val a = session.getattr(path)
        return RemoteEntry(path.substringAfterLast('/'), a.isDir, a.size, a.mtimeMillis)
    }

    override fun list(path: String) = session.list(path).map { e ->
        RemoteEntry(e.name, e.attr?.isDir ?: false, e.attr?.size, e.attr?.mtimeMillis)
    }

    override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile {
        if (write && !session.exists(path)) {
            try {
                session.create(path)
            } catch (e: app.plait.shares.nfs.NfsException) {
                if (e.status != app.plait.shares.nfs.NfsException.EXIST) throw e
            }
        }
        val (handle, attr) = session.openHandle(path)
        if (truncate) session.truncate(handle, 0)
        var known = if (truncate) 0L else attr.size
        return object : RemoteFile {
            override val size get() = known
            override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
                var done = 0
                while (done < length) {
                    val n = session.read(handle, offset + done, dest, destOffset + done, length - done)
                    if (n <= 0) break
                    done += n
                }
                return done
            }
            override fun write(offset: Long, src: ByteArray, srcOffset: Int, length: Int) {
                session.write(handle, offset, src, srcOffset, length)
                if (offset + length > known) known = offset + length
            }
            override fun flush() {}
            override fun close() {}
        }
    }

    override fun exists(path: String) = session.exists(path)
    override fun mkdir(path: String) = session.mkdir(path)
    override fun createFile(path: String) = session.create(path)
    override fun delete(path: String) = session.delete(path)
    override fun rename(from: String, to: String) = session.rename(from, to)
    override fun describe(e: Throwable) = Nfs.describe(e, server)
    override fun close() = session.close()
}

/** NFS servers on the network: connections (through the Broker when it may), the export list, errors in words. */
object Nfs {
    private const val TAG = "PlaitShares"
    private const val TX_RESERVED_SOCKET = 10018
    private const val DESCRIPTOR = "moe.shizuku.server.IShizukuService"

    /**
     * From a reserved port through Plait Broker when it gives this app one (PlaitOS's own apps only), else a plain
     * connection, which servers accept for exports with the "insecure" option.
     */
    val connector = Connector { host, port, reserved ->
        if (reserved) brokerSocket(host, port)?.let { return@Connector it }
        plainConnector.open(host, port, false)
    }

    /** Whether the last connection came from a reserved port (the add sheet says so). */
    @Volatile var reservedPorts: Boolean? = null
        private set

    private fun brokerSocket(host: String, port: Int): RpcConnection? {
        val binder = runCatching { rikka.shizuku.Shizuku.getBinder() }.getOrNull()
        if (binder == null || !binder.isBinderAlive) { reservedPorts = false; return null }
        val data = Parcel.obtain()
        val reply = Parcel.obtain()
        return try {
            data.writeInterfaceToken(DESCRIPTOR)
            data.writeString(host)
            data.writeInt(port)
            if (!binder.transact(TX_RESERVED_SOCKET, data, reply, 0)) {
                reservedPorts = false
                return null
            }
            reply.readException()
            if (reply.readInt() == 0) {
                reservedPorts = false
                return null
            }
            val pfd = ParcelFileDescriptor.CREATOR.createFromParcel(reply)
            try {
                // A server that stops answering fails the call instead of hanging it
                android.system.Os.setsockoptTimeval(pfd.fileDescriptor, android.system.OsConstants.SOL_SOCKET,
                    android.system.OsConstants.SO_RCVTIMEO, android.system.StructTimeval.fromMillis(60_000))
                RpcConnection(FileInputStream(pfd.fileDescriptor), FileOutputStream(pfd.fileDescriptor), pfd)
                    .also { reservedPorts = true }
            } catch (failure: Exception) {
                runCatching { pfd.close() }
                throw failure
            }
        } catch (e: Exception) {
            // Not a PlaitOS app, Broker access off, an older Broker: a plain connection instead
            Log.i(TAG, "no reserved port from the Broker: ${e.message}")
            reservedPorts = false
            null
        } finally {
            data.recycle(); reply.recycle()
        }
    }

    fun exports(server: Server): List<Export> = Mount.exports(server.host, connector, server.mountPort)

    /** Mounts [path] once, to check it can be used as this server's login. */
    fun tryExport(server: Server, path: String) {
        Nfs3Session(server.host, path, AuthSys(server.login.uid, server.login.gid), connector, server.port, server.mountPort)
            .use { it.list("") }
    }

    fun describe(e: Throwable, server: Server): String {
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is app.plait.shares.nfs.NfsException -> return t.message ?: "NFS error"
                is app.plait.shares.nfs.RpcException -> return "${server.address}: ${t.message}."
                is java.net.UnknownHostException -> return "${server.address} wasn't found on this network."
                is java.net.ConnectException, is java.net.NoRouteToHostException ->
                    return "${server.address} isn't answering. Check it's on, has NFS switched on, and is on this network."
                is java.net.SocketTimeoutException -> return "${server.address} took too long to answer."
            }
            t = t.cause
        }
        return e.message ?: "Something went wrong talking to ${server.address}."
    }
}

internal fun describeRemoteError(e: Throwable, server: Server): String = when (server.protocol) {
    Protocol.SMB -> Smb.describe(e, server)
    Protocol.NFS -> Nfs.describe(e, server)
    Protocol.SFTP -> Sftp.describe(e, server)
    Protocol.FTP -> Ftp.describe(e, server)
    Protocol.WEBDAV -> Dav.describe(e, server)
}

/** Milliseconds on a clock that never jumps (also on a computer, for the tests). */
internal fun monotonicMs() = System.nanoTime() / 1_000_000
