package app.plait.shares.nfs

import java.io.Closeable
import java.io.IOException

/** An NFSv3 status other than OK (RFC 1813 §2.6), with words for a person. */
class NfsException(val status: Int, message: String = describe(status)) : IOException(message) {
    companion object {
        const val NOENT = 2
        const val EXIST = 17
        const val NOTDIR = 20
        const val NOTEMPTY = 66
        const val STALE = 70
        const val BADHANDLE = 10001
        const val NOTSUPP = 10004

        fun describe(status: Int) = when (status) {
            1 -> "You're not allowed to do that (the server checks the user ID)."
            2, 70 -> "It isn't there any more."
            5 -> "The server had a read or write error."
            13 -> "Access is denied (the server checks the user and group ID)."
            17 -> "Something by that name is already there."
            20 -> "That isn't a folder."
            21 -> "That's a folder."
            27 -> "The file is too large for the server."
            28 -> "The share is full."
            30 -> "The share is read-only."
            63 -> "The name is too long."
            66 -> "The folder isn't empty."
            69 -> "The share's quota is used up."
            10001, 10006 -> "The server lost track of the file; open the folder again."
            10008 -> "The server is busy; try again."
            else -> "The server said NFS error $status."
        }
    }
}

/** File attributes (fattr3): what Files shows. */
data class Attr(val type: Int, val mode: Int, val uid: Int, val gid: Int, val size: Long, val mtimeMillis: Long, val fileId: Long) {
    val isDir get() = type == 2
}

private fun XdrReader.fattr(): Attr {
    val type = int(); val mode = int(); int() /* nlink */; val uid = int(); val gid = int()
    val size = long(); long() /* used */; int(); int() /* rdev */; long() /* fsid */; val fileId = long()
    int(); int() /* atime */
    val mSec = uint(); val mNsec = uint()
    int(); int() /* ctime */
    return Attr(type, mode, uid, gid, size, mSec * 1000 + mNsec / 1_000_000, fileId)
}

private fun XdrReader.postOpAttr(): Attr? = if (bool()) fattr() else null
private fun XdrReader.wcc() { if (bool()) { long(); int(); int(); int(); int() }; postOpAttr() }
private fun XdrReader.postOpFh(): ByteArray? = if (bool()) opaque() else null

/** sattr3 with only [mode] and/or [size] set. */
private fun XdrWriter.sattr(mode: Int? = null, size: Long? = null) {
    if (mode != null) bool(true).int(mode) else bool(false)
    bool(false); bool(false)   // uid, gid: the server takes them from the credentials
    if (size != null) bool(true).long(size) else bool(false)
    int(1); int(1)             // atime, mtime: the server's clock
}

/** An entry in a folder. */
data class NfsEntry(val name: String, val attr: Attr?, val handle: ByteArray?)

/** The NFS server's exported folders (MOUNT EXPORT). */
data class Export(val path: String, val groups: List<String>)

/**
 * One mounted export: an NFSv3 connection, the export's root handle, and handles looked up by path. Thread-safe (one
 * call at a time on the connection); a dropped connection is opened again on the next call.
 */
class Nfs3Session(
    private val host: String,
    private val exportPath: String,
    private val auth: AuthSys,
    private val connector: Connector,
    /** 0: ask the server's portmapper (rpcbind); else the NFS port. */
    private val nfsPort: Int = 0,
    /** 0: ask the portmapper; for servers that don't run one. */
    private val mountPort: Int = 0,
) : Closeable {
    private var nfs: RpcConnection? = null
    private var root: ByteArray? = null
    private val handles = HashMap<String, ByteArray>()
    @Volatile var readMax = 128 * 1024
        private set
    @Volatile var writeMax = 128 * 1024
        private set

    // ------------------------------------------------------------------ connection

    @Synchronized
    private fun connection(): RpcConnection {
        nfs?.let { if (!it.closed) return it }
        val port = if (nfsPort > 0) nfsPort else Portmap.port(host, connector, NFS, 3).takeIf { it > 0 } ?: 2049
        val c = connector.open(host, port, reserved = true)
        try {
            if (root == null) {
                val handle = Mount.mount(host, exportPath, auth, connector, mountPort)
                fsinfo(c, handle)
                root = handle
            }
            nfs = c
            return c
        } catch (e: Exception) {
            c.close()
            throw e
        }
    }

    private fun fsinfo(c: RpcConnection, handle: ByteArray) {
        val r = c.call(NFS, 3, 19, auth) { opaque(handle) }
        if (r.int() != 0) return
        r.postOpAttr()
        val rtmax = r.int(); r.int(); r.int()
        val wtmax = r.int()
        readMax = rtmax.coerceIn(1, 1024 * 1024)
        writeMax = wtmax.coerceIn(1, 1024 * 1024)
    }

    /** Runs a call; if the connection broke, opens it again and retries once (NFS calls here are safe to repeat). */
    private fun <T> call(procedure: Int, args: XdrWriter.() -> Unit, read: (XdrReader) -> T): T {
        repeat(2) { attempt ->
            val c = connection()
            try {
                return read(c.call(NFS, 3, procedure, auth, args))
            } catch (e: RpcException) {
                throw e
            } catch (e: IOException) {
                if (e is NfsException || attempt == 1) throw e
                synchronized(this) {
                    if (nfs === c && c.closed) nfs = null
                }
            }
        }
        error("unreachable")
    }

    override fun close() {
        synchronized(this) { nfs?.close(); nfs = null }
    }

    // ------------------------------------------------------------------ handles

    /** The handle for [path] ("" is the export), looked up a folder at a time and kept. */
    fun handle(path: String): ByteArray {
        connection()
        if (path.isEmpty()) return root!!
        synchronized(handles) { handles[path]?.let { return it } }
        val parent = handle(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        val fh = call(3, { opaque(parent).string(name) }) { r ->
            val status = r.int()
            if (status != 0) throw NfsException(status)
            r.opaque()
        }
        synchronized(handles) { handles[path] = fh }
        return fh
    }

    private fun forget(path: String) = synchronized(handles) {
        handles.keys.removeAll { it == path || it.startsWith("$path/") }
    }

    /** Runs [block] with the handle for [path]; a stale handle (the server restarted) is looked up again once. */
    private fun <T> withHandle(path: String, block: (ByteArray) -> T): T = try {
        block(handle(path))
    } catch (e: NfsException) {
        if (e.status != NfsException.STALE && e.status != NfsException.BADHANDLE) throw e
        forget(path)
        block(handle(path))
    }

    // ------------------------------------------------------------------ calls

    fun getattr(path: String): Attr = withHandle(path, ::getattr)

    internal fun openHandle(path: String): Pair<ByteArray, Attr> =
        withHandle(path) { it to getattr(it) }

    private fun getattr(handle: ByteArray): Attr =
        call(1, { opaque(handle) }) { r -> r.int().let { if (it != 0) throw NfsException(it) }; r.fattr() }

    /** Whether the server has READDIRPLUS (most do; some small ones only READDIR). */
    @Volatile private var plus = true

    /** The folder's entries, with attributes, without "." and "..". */
    fun list(path: String): List<NfsEntry> {
        if (plus) {
            try {
                return listPlus(path)
            } catch (e: NfsException) {
                if (e.status != NfsException.NOTSUPP) throw e
                plus = false
            }
        }
        return listPlain(path)
    }

    /** READDIR, then LOOKUP for each entry's handle and attributes. */
    private fun listPlain(path: String): List<NfsEntry> = withHandle(path) { fh ->
        val names = ArrayList<String>()
        var cookie = 0L
        var verifier = ByteArray(8)
        while (true) {
            val (eof, next, verf) = call(16, { opaque(fh).long(cookie).fixed(verifier).int(64 * 1024) }) { r ->
                val status = r.int()
                if (status != 0) throw NfsException(status)
                r.postOpAttr()
                val verf = r.fixed(8)
                var last = cookie
                while (r.bool()) {
                    r.long()
                    val name = r.string()
                    last = r.long()
                    if (name != "." && name != "..") names += name
                }
                Triple(r.bool(), last, verf)
            }
            if (eof || next == cookie) break
            cookie = next; verifier = verf
        }
        names.map { name ->
            val (handle, attr) = call(3, { opaque(fh).string(name) }) { r ->
                val status = r.int()
                if (status != 0) throw NfsException(status)
                r.opaque() to r.postOpAttr()
            }
            synchronized(handles) { handles[if (path.isEmpty()) name else "$path/$name"] = handle }
            NfsEntry(name, attr, handle)
        }
    }

    private fun listPlus(path: String): List<NfsEntry> = withHandle(path) { fh ->
        val out = ArrayList<NfsEntry>()
        var cookie = 0L
        var verifier = ByteArray(8)
        while (true) {
            val (eof, next, verf) = call(17, { opaque(fh).long(cookie).fixed(verifier).int(32 * 1024).int(256 * 1024) }) { r ->
                val status = r.int()
                if (status != 0) throw NfsException(status)
                r.postOpAttr()
                val verf = r.fixed(8)
                var last = cookie
                while (r.bool()) {
                    r.long()   // fileid
                    val name = r.string()
                    last = r.long()
                    val attr = r.postOpAttr()
                    val handle = r.postOpFh()
                    if (name != "." && name != "..") out += NfsEntry(name, attr, handle)
                }
                Triple(r.bool(), last, verf)
            }
            if (eof || next == cookie) break
            cookie = next; verifier = verf
        }
        // Handles came with the entries: no LOOKUP needed to open them
        synchronized(handles) {
            out.forEach { e -> e.handle?.let { handles[if (path.isEmpty()) e.name else "$path/${e.name}"] = it } }
        }
        out
    }

    fun read(path: String, offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int =
        withHandle(path) { read(it, offset, dest, destOffset, length) }

    internal fun read(fh: ByteArray, offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        val count = minOf(length, readMax)
        return call(6, { opaque(fh).long(offset).int(count) }) { r ->
            val status = r.int()
            if (status != 0) throw NfsException(status)
            r.postOpAttr(); r.int() /* count */; r.bool() /* eof */
            r.opaqueInto(dest, destOffset, count)
        }
    }

    /** Writes [length] bytes in pieces of the server's size. */
    fun write(path: String, offset: Long, src: ByteArray, srcOffset: Int, length: Int) =
        withHandle(path) { write(it, offset, src, srcOffset, length) }

    internal fun write(fh: ByteArray, offset: Long, src: ByteArray, srcOffset: Int, length: Int) {
        var done = 0
        while (done < length) {
            val n = minOf(length - done, writeMax)
            val written = call(7, { opaque(fh).long(offset + done).int(n).int(2 /* FILE_SYNC */).opaque(src, srcOffset + done, n) }) { r ->
                val status = r.int()
                if (status != 0) throw NfsException(status)
                r.wcc()
                val count = r.int()
                if (r.int() != 2) throw RpcException("NFS server did not commit the write")
                count
            }
            if (written !in 1..n) throw IOException("invalid NFS write count: $written")
            done += written
        }
    }

    fun commit(path: String) = withHandle(path) { fh ->
        call(21, { opaque(fh).long(0).int(0) }) { r -> r.int().let { if (it != 0) throw NfsException(it) } }
    }

    fun truncate(path: String, size: Long) = withHandle(path) { truncate(it, size) }

    internal fun truncate(fh: ByteArray, size: Long) =
        call(2, { opaque(fh); sattr(size = size); bool(false) }) { r -> r.int().let { if (it != 0) throw NfsException(it) } }

    /** Creates an empty file (GUARDED: fails if it exists), readable and writable by its owner and group. */
    fun create(path: String) {
        val dir = handle(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        call(8, { opaque(dir).string(name).int(1 /* GUARDED */); sattr(mode = "664".toInt(8)) }) { r ->
            r.int().let { if (it != 0) throw NfsException(it) }
        }
    }

    fun mkdir(path: String) {
        val dir = handle(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        call(9, { opaque(dir).string(name); sattr(mode = "775".toInt(8)) }) { r ->
            r.int().let { if (it != 0) throw NfsException(it) }
        }
    }

    fun exists(path: String) = try { getattr(path); true } catch (e: NfsException) {
        if (e.status == NfsException.NOENT) false else throw e
    }

    /** Deletes a file, or a folder with everything in it. */
    fun delete(path: String) {
        val attr = getattr(path)
        if (attr.isDir) list(path).forEach { delete(if (path.isEmpty()) it.name else "$path/${it.name}") }
        val dir = handle(path.substringBeforeLast('/', ""))
        val name = path.substringAfterLast('/')
        call(if (attr.isDir) 13 else 12, { opaque(dir).string(name) }) { r ->
            r.int().let { if (it != 0 && it != NfsException.NOENT) throw NfsException(it) }; r.wcc()
        }
        forget(path)
    }

    fun rename(from: String, to: String) {
        val fromDir = handle(from.substringBeforeLast('/', ""))
        val toDir = handle(to.substringBeforeLast('/', ""))
        if (exists(to)) throw NfsException(NfsException.EXIST)
        call(14, { opaque(fromDir).string(from.substringAfterLast('/')).opaque(toDir).string(to.substringAfterLast('/')) }) { r ->
            r.int().let { if (it != 0) throw NfsException(it) }
        }
        forget(from); forget(to)
    }

    companion object {
        const val NFS = 100003
        const val MOUNT = 100005
    }
}

/** The portmapper (rpcbind's version 2 protocol, port 111): where a server's NFS and MOUNT services listen. */
object Portmap {
    fun port(host: String, connector: Connector, program: Int, version: Int): Int =
        connector.open(host, 111, reserved = false).use { c ->
            c.call(100000, 2, 3, null) { int(program).int(version).int(6 /* TCP */).int(0) }.int()
        }
}

/** MOUNT version 3: listing exports and getting an export's root handle. */
object Mount {
    private fun open(host: String, connector: Connector, port: Int, reserved: Boolean): RpcConnection {
        val p = if (port > 0) port else Portmap.port(host, connector, Nfs3Session.MOUNT, 3)
        if (p <= 0) throw IOException("$host doesn't offer NFS (no mount service)")
        return connector.open(host, p, reserved)
    }

    fun exports(host: String, connector: Connector, port: Int = 0): List<Export> = open(host, connector, port, reserved = false).use { c ->
        val r = c.call(Nfs3Session.MOUNT, 3, 5, null)
        val out = ArrayList<Export>()
        while (r.bool()) {
            val dir = r.string()
            val groups = ArrayList<String>()
            while (r.bool()) groups += r.string()
            out += Export(dir, groups)
        }
        out
    }

    fun mount(host: String, path: String, auth: AuthSys, connector: Connector, port: Int = 0): ByteArray =
        open(host, connector, port, reserved = true).use { c ->
            val r = c.call(Nfs3Session.MOUNT, 3, 1, auth) { string(path) }
            when (val status = r.int()) {
                0 -> r.opaque()
                13 -> throw NfsException(13, "The server refused to share $path with this phone. Check the export " +
                    "allows this phone's address, and has the \"insecure\" option unless PlaitOS can use a reserved port.")
                2 -> throw NfsException(2, "There's no export called $path.")
                else -> throw NfsException(status)
            }
        }
}
