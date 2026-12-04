package app.plait.shares

import net.schmizz.sshj.SSHClient
import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.sftp.FileMode
import net.schmizz.sshj.sftp.OpenMode
import net.schmizz.sshj.sftp.RemoteResourceInfo
import net.schmizz.sshj.sftp.SFTPClient
import net.schmizz.sshj.sftp.SFTPException
import net.schmizz.sshj.sftp.Response
import net.schmizz.sshj.transport.TransportException
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import net.schmizz.sshj.userauth.UserAuthException
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response as HttpResponse
import org.apache.commons.net.ftp.FTP
import org.apache.commons.net.ftp.FTPClient
import org.apache.commons.net.ftp.FTPFile
import org.apache.commons.net.ftp.FTPReply
import org.apache.commons.net.ftp.FTPSClient
import java.io.Closeable
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.PublicKey
import java.util.EnumSet
import java.util.concurrent.TimeUnit
import javax.xml.parsers.DocumentBuilderFactory

/** Where open files that can only be uploaded whole (FTP, WebDAV) are kept until they are closed. */
object Scratch {
    @Volatile var dir: File = File(System.getProperty("java.io.tmpdir") ?: "/tmp")
    fun file(): File = File.createTempFile("upload", ".part", dir)
}

/**
 * A file read at any offset from a protocol that only streams from a starting point (FTP's REST, HTTP's Range):
 * one stream is kept while reads follow on, and opened again from the new offset when a read jumps.
 */
private class StreamingReader(private val openAt: (Long) -> Closeable2) : Closeable {
    /** An input stream that also finishes the transfer it belongs to. */
    interface Closeable2 : Closeable { val input: InputStream }

    private var current: Closeable2? = null
    private var position = -1L

    @Synchronized
    fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        if (current == null || offset != position) {
            current?.let { runCatching { it.close() } }
            current = openAt(offset)
            position = offset
        }
        var done = 0
        while (done < length) {
            val n = current!!.input.read(dest, destOffset + done, length - done)
            if (n < 0) break
            done += n
        }
        position += done
        return done
    }

    @Synchronized
    override fun close() {
        current?.let { runCatching { it.close() } }
        current = null
    }
}

/**
 * An open file on a protocol that can only store whole files (FTP, WebDAV): reads come from the server until the
 * first write; writes go to a local scratch copy (filled from the server first unless truncated), uploaded on
 * flush or close.
 */
private class WholeFileUpload(
    initialSize: Long,
    private val truncate: Boolean,
    private val reader: StreamingReader,
    private val download: (File) -> Unit,
    private val upload: (File) -> Unit,
) : RemoteFile {
    private var scratch: File? = null
    private var raf: RandomAccessFile? = null
    private var dirty = truncate
    private var known = if (truncate) 0L else initialSize

    override val size get() = known

    private fun local(): RandomAccessFile {
        raf?.let { return it }
        val f = Scratch.file()
        if (!truncate) download(f)
        scratch = f
        return RandomAccessFile(f, "rw").also { raf = it }
    }

    @Synchronized
    override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int): Int {
        val r = raf ?: return reader.read(offset, dest, destOffset, length)
        r.seek(offset)
        return r.read(dest, destOffset, length).coerceAtLeast(0)
    }

    @Synchronized
    override fun write(offset: Long, src: ByteArray, srcOffset: Int, length: Int) {
        val r = local()
        r.seek(offset)
        r.write(src, srcOffset, length)
        dirty = true
        known = r.length()
    }

    @Synchronized
    override fun flush() {
        if (!dirty) return
        val r = local()
        r.fd.sync()
        upload(scratch!!)
        dirty = false
    }

    @Synchronized
    override fun close() {
        try {
            flush()
        } finally {
            reader.close()
            raf?.close()
            scratch?.delete()
        }
    }
}

private fun join(base: String, path: String): String {
    val b = base.trimEnd('/')
    return if (path.isEmpty()) b.ifEmpty { "/" } else "$b/$path"
}

// ====================================================================== SFTP

/** The SHA-256 fingerprint OpenSSH shows ("SHA256:…"). */
fun fingerprint(key: PublicKey): String = SecurityUtils.getFingerprint(key).let {
    val raw = net.schmizz.sshj.common.Buffer.PlainBuffer().putPublicKey(key).compactData
    "SHA256:" + java.util.Base64.getEncoder().withoutPadding().encodeToString(java.security.MessageDigest.getInstance("SHA-256").digest(raw))
}

/** The server's key fingerprint, when it differs from the one kept (the add sheet shows it; later it's refused). */
class HostKeyChanged(val seen: String) : IOException("The server's key changed")

object Sftp {
    init {
        // Android's own "BC" provider is a cut-down Bouncy Castle (no X25519, Ed25519, ChaCha20...): the app's full one
        // takes its place, so sshj finds the key exchanges and ciphers servers use today
        java.security.Security.removeProvider("BC")
        java.security.Security.insertProviderAt(org.bouncycastle.jce.provider.BouncyCastleProvider(), 1)
    }

    /** Connects and signs in; with no kept key ([Server.hostKey] empty) any key is taken and passed to [seen]. */
    fun connect(server: Server, seen: (String) -> Unit = {}): SSHClient {
        val ssh = SSHClient()
        ssh.connectTimeout = 10_000
        ssh.timeout = 60_000
        ssh.addHostKeyVerifier(object : HostKeyVerifier {
            override fun verify(hostname: String, port: Int, key: PublicKey): Boolean {
                val fp = fingerprint(key)
                seen(fp)
                if (server.hostKey.isNotEmpty() && server.hostKey != fp) throw HostKeyChanged(fp)
                return true
            }
            override fun findExistingAlgorithms(hostname: String, port: Int) = emptyList<String>()
        })
        ssh.connect(server.host, server.effectivePort)
        try {
            ssh.authPassword(server.login.user, server.login.password)
        } catch (e: Exception) {
            ssh.close()
            throw e
        }
        return ssh
    }

    /** Connects to see the server's key and home folder (for the add sheet). */
    fun probe(server: Server): Pair<String, String> {
        var key = ""
        connect(server) { key = it }.use { ssh -> ssh.newSFTPClient().use { return key to it.canonicalize(".") } }
    }

    fun describe(e: Throwable, server: Server): String {
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is HostKeyChanged -> return "${server.address}'s key isn't the one it had when you added it " +
                    "(now ${t.seen}). If the server was reinstalled, remove the share and add it again; otherwise " +
                    "something is between you and it."
                is UserAuthException -> return "The user name or password is wrong."
                is SFTPException -> return when (t.statusCode) {
                    Response.StatusCode.NO_SUCH_FILE, Response.StatusCode.NO_SUCH_PATH -> "It isn't there any more."
                    Response.StatusCode.PERMISSION_DENIED -> "Access is denied."
                    Response.StatusCode.FILE_ALREADY_EXISTS -> "Something by that name is already there."
                    Response.StatusCode.NO_SPACE_ON_FILESYSTEM -> "The server is full."
                    else -> "The server said: ${t.message}"
                }
            }
            t = t.cause
        }
        return networkWords(e, server)
    }
}

private class SftpFs(private val share: Share) : RemoteFs, Closeable {
    private val server = share.server
    private val base = share.name
    private var ssh: SSHClient? = null
    private var sftp: SFTPClient? = null

    @Synchronized
    private fun client(): SFTPClient {
        sftp?.let { if (ssh?.isConnected == true && ssh?.isAuthenticated == true) return it }
        close()
        val c = Sftp.connect(server)
        ssh = c
        return c.newSFTPClient().also { sftp = it }
    }

    private fun <T> run(block: (SFTPClient) -> T): T = try {
        block(client())
    } catch (e: TransportException) {
        close(); block(client())
    } catch (e: net.schmizz.sshj.connection.ConnectionException) {
        close(); block(client())
    }

    private fun full(path: String) = join(base, path)

    private fun entry(name: String, a: net.schmizz.sshj.sftp.FileAttributes) =
        RemoteEntry(name, a.type == FileMode.Type.DIRECTORY, a.size, a.mtime * 1000)

    override fun stat(path: String): RemoteEntry {
        if (path.isEmpty()) return RemoteEntry(share.title, true, null, null)
        return entry(path.substringAfterLast('/'), run { it.stat(full(path)) })
    }

    override fun list(path: String) = run { it.ls(full(path)) }.map { r: RemoteResourceInfo -> entry(r.name, r.attributes) }

    override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile {
        val modes = when {
            truncate -> EnumSet.of(OpenMode.READ, OpenMode.WRITE, OpenMode.CREAT, OpenMode.TRUNC)
            write -> EnumSet.of(OpenMode.READ, OpenMode.WRITE, OpenMode.CREAT)
            else -> EnumSet.of(OpenMode.READ)
        }
        val file = run { it.open(full(path), modes) }
        return object : RemoteFile {
            private var known = file.length()
            override val size get() = known
            override fun read(offset: Long, dest: ByteArray, destOffset: Int, length: Int) =
                file.read(offset, dest, destOffset, length).coerceAtLeast(0)
            override fun write(offset: Long, src: ByteArray, srcOffset: Int, length: Int) {
                file.write(offset, src, srcOffset, length)
                if (offset + length > known) known = offset + length
            }
            override fun flush() {}
            override fun close() = file.close()
        }
    }

    override fun exists(path: String) = run { it.statExistence(full(path)) != null }
    override fun mkdir(path: String) = run { it.mkdir(full(path)) }
    override fun createFile(path: String) = run { it.open(full(path), EnumSet.of(OpenMode.WRITE, OpenMode.CREAT, OpenMode.EXCL)).close() }

    override fun delete(path: String) = run { c -> deleteTree(c, full(path)) }

    private fun deleteTree(c: SFTPClient, p: String) {
        if (c.stat(p).type == FileMode.Type.DIRECTORY) {
            c.ls(p).forEach { deleteTree(c, "$p/${it.name}") }
            c.rmdir(p)
        } else c.rm(p)
    }

    override fun rename(from: String, to: String) = run { c ->
        if (c.statExistence(full(to)) != null) throw IOException("Something by that name is already there.")
        c.rename(full(from), full(to))
    }

    override fun describe(e: Throwable) = Sftp.describe(e, server)

    @Synchronized
    override fun close() {
        runCatching { sftp?.close() }
        runCatching { ssh?.disconnect() }
        sftp = null; ssh = null
    }
}

// ====================================================================== FTP

object Ftp {
    fun connect(server: Server): FTPClient {
        val c = if (server.tls) FTPSClient(false) else FTPClient()
        c.controlEncoding = "UTF-8"
        c.connectTimeout = 10_000
        c.setDataTimeout(java.time.Duration.ofSeconds(60))
        c.connect(server.host, server.effectivePort)
        if (!FTPReply.isPositiveCompletion(c.replyCode)) { c.disconnect(); throw IOException("The server refused the connection: ${c.replyString.trim()}") }
        if (c is FTPSClient) { c.execPBSZ(0); c.execPROT("P") }
        val user = server.login.user.ifBlank { "anonymous" }
        val pass = if (server.login.user.isBlank()) "plaitos@" else server.login.password
        if (!c.login(user, pass)) { val why = c.replyString.trim(); c.disconnect(); throw FtpLoginFailed(why) }
        c.enterLocalPassiveMode()
        c.setFileType(FTP.BINARY_FILE_TYPE)
        c.sendCommand("OPTS", "UTF8 ON")
        return c
    }

    /** Signs in to see the starting folder (for the add sheet). */
    fun probe(server: Server): String {
        val c = connect(server)
        try { return c.printWorkingDirectory() ?: "/" } finally { runCatching { c.logout() }; runCatching { c.disconnect() } }
    }

    class FtpLoginFailed(reply: String) : IOException(reply)
    class FtpFailed(val reply: String) : IOException(reply)

    fun describe(e: Throwable, server: Server): String {
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is FtpLoginFailed -> return "The user name or password is wrong."
                is FtpFailed -> return when {
                    t.reply.startsWith("550") -> "It isn't there, or access is denied."
                    t.reply.startsWith("552") -> "The server is full."
                    t.reply.startsWith("553") -> "The server doesn't allow that name."
                    else -> "The server said: ${t.reply.trim()}"
                }
                is javax.net.ssl.SSLException -> return "${server.address} doesn't offer an encrypted connection " +
                    "(FTPS), or its certificate isn't trusted. Switch encryption off only on a network you trust."
            }
            t = t.cause
        }
        return networkWords(e, server)
    }
}

private class FtpFs(private val share: Share) : RemoteFs, Closeable {
    private val server = share.server
    private val base = share.name
    private var control: FTPClient? = null

    @Synchronized
    private fun <T> run(block: (FTPClient) -> T): T {
        repeat(2) { attempt ->
            val c = control?.takeIf { it.isConnected } ?: Ftp.connect(server).also { control = it }
            try {
                return block(c)
            } catch (e: Ftp.FtpFailed) {
                throw e
            } catch (e: IOException) {
                runCatching { c.disconnect() }
                control = null
                if (attempt == 1) throw e
            }
        }
        error("unreachable")
    }

    private fun full(path: String) = join(base, path)
    private fun ok(c: FTPClient, done: Boolean) { if (!done) throw Ftp.FtpFailed(c.replyString ?: "error") }

    private fun entry(f: FTPFile) = RemoteEntry(f.name, f.isDirectory, f.size.takeIf { it >= 0 }, f.timestamp?.timeInMillis)

    private fun listRaw(c: FTPClient, p: String): List<FTPFile> {
        val mlsd = runCatching { c.mlistDir(p) }.getOrNull()
        val files = if (mlsd != null && FTPReply.isPositiveCompletion(c.replyCode)) mlsd else c.listFiles(p)
        return files.filterNotNull().filter { it.name != "." && it.name != ".." && it.name != null }
    }

    override fun stat(path: String): RemoteEntry {
        if (path.isEmpty()) return RemoteEntry(share.title, true, null, null)
        val name = path.substringAfterLast('/')
        return list(path.substringBeforeLast('/', "")).firstOrNull { it.name == name } ?: throw FileNotFoundException(path)
    }

    override fun list(path: String) = run { c -> listRaw(c, full(path)).map(::entry) }

    override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile {
        val size = if (truncate) 0L else runCatching { stat(path).size ?: 0L }.getOrElse { if (write) 0L else throw it }
        // Each read stream needs a connection of its own (the control connection stays free for the listing)
        val reader = StreamingReader { offset ->
            val c = Ftp.connect(server)
            if (offset > 0) c.restartOffset = offset
            val input = c.retrieveFileStream(full(path)) ?: run { val r = c.replyString; c.disconnect(); throw Ftp.FtpFailed(r) }
            object : StreamingReader.Closeable2 {
                override val input = input
                override fun close() { runCatching { input.close() }; runCatching { c.abort() }; runCatching { c.disconnect() } }
            }
        }
        return WholeFileUpload(size, truncate, reader,
            download = { f -> if (size > 0) run { c -> f.outputStream().use { out -> ok(c, c.retrieveFile(full(path), out)) } } },
            upload = { f -> run { c -> f.inputStream().use { input -> ok(c, c.storeFile(full(path), input)) } } })
    }

    override fun exists(path: String) = path.isEmpty() || runCatching { stat(path) }.isSuccess
    override fun mkdir(path: String) = run { c -> ok(c, c.makeDirectory(full(path))) }
    override fun createFile(path: String) = run { c -> ok(c, c.storeFile(full(path), ByteArray(0).inputStream())) }

    override fun delete(path: String) = run { c -> deleteTree(c, full(path)) }

    private fun deleteTree(c: FTPClient, p: String) {
        if (c.deleteFile(p)) return
        listRaw(c, p).forEach { deleteTree(c, "$p/${it.name}") }
        ok(c, c.removeDirectory(p))
    }

    override fun rename(from: String, to: String) = run { c ->
        if (exists(to)) throw IOException("Something by that name is already there.")
        ok(c, c.rename(full(from), full(to)))
    }

    override fun describe(e: Throwable) = Ftp.describe(e, server)

    @Synchronized
    override fun close() {
        control?.let { runCatching { it.logout() }; runCatching { it.disconnect() } }
        control = null
    }
}

// ====================================================================== WebDAV

object Dav {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        // Idle connections go after a minute, like the other protocols' (Remotes.IDLE_MS)
        .connectionPool(okhttp3.ConnectionPool(4, Remotes.IDLE_MS, TimeUnit.MILLISECONDS))
        .build()

    /** The server's base URL for a share: scheme, host, port; the share's name is the path. */
    fun origin(server: Server) = (if (server.tls) "https://" else "http://") + server.host.let { if (it.contains(':')) "[$it]" else it } +
        (if (server.port > 0) ":${server.port}" else "")

    fun encodePath(path: String) = path.split('/').joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }

    fun request(server: Server, path: String) = Request.Builder().url(origin(server) + encodePath(path)).apply {
        if (!server.login.guest) header("Authorization", Credentials.basic(server.login.user, server.login.password, Charsets.UTF_8))
    }

    class DavFailed(val code: Int, message: String) : IOException(message)

    fun check(r: HttpResponse): HttpResponse {
        if (r.isSuccessful || r.code == 207) return r
        val code = r.code
        r.close()
        throw DavFailed(code, "HTTP $code")
    }

    /** PROPFIND [path] with [depth]: (href path, entry) for each response. */
    fun propfind(server: Server, path: String, depth: Int): List<Pair<String, RemoteEntry>> {
        val body = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:getcontentlength/><d:getlastmodified/><d:displayname/></d:prop></d:propfind>"""
        val r = check(http.newCall(request(server, path).header("Depth", depth.toString())
            .method("PROPFIND", body.toRequestBody("application/xml; charset=utf-8".toMediaType())).build()).execute())
        val xml = r.use { it.body!!.byteStream().readBytes() }
        val doc = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
            .parse(xml.inputStream())
        val out = ArrayList<Pair<String, RemoteEntry>>()
        val responses = doc.getElementsByTagNameNS("DAV:", "response")
        for (i in 0 until responses.length) {
            val resp = responses.item(i) as org.w3c.dom.Element
            val href = resp.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
            val hrefPath = URLDecoder.decode(java.net.URI(href).rawPath ?: href, "UTF-8").let { if (it.startsWith("http")) java.net.URI(it).path else it }
            val dir = resp.getElementsByTagNameNS("DAV:", "collection").length > 0
            val size = resp.getElementsByTagNameNS("DAV:", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull()
            val modified = resp.getElementsByTagNameNS("DAV:", "getlastmodified").item(0)?.textContent?.trim()?.let {
                runCatching { java.time.ZonedDateTime.parse(it, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull()
            }
            val name = hrefPath.trimEnd('/').substringAfterLast('/')
            out += hrefPath to RemoteEntry(name, dir, if (dir) null else size, modified)
        }
        return out
    }

    /** Signs in to check the folder is a WebDAV collection (for the add sheet). */
    fun probe(server: Server, path: String) {
        val self = propfind(server, path.ifEmpty { "/" }, 0)
        if (self.firstOrNull()?.second?.dir != true) throw IOException("That address isn't a WebDAV folder.")
    }

    fun describe(e: Throwable, server: Server): String {
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is DavFailed -> return when (t.code) {
                    401 -> "The user name or password is wrong."
                    403 -> "Access is denied."
                    404 -> "It isn't there (check the address's path)."
                    405 -> "That address doesn't speak WebDAV."
                    409 -> "The folder it belongs in isn't there."
                    412 -> "Something by that name is already there."
                    423 -> "It's locked by another program."
                    507 -> "The server is full."
                    else -> "The server said HTTP ${t.code}."
                }
                is javax.net.ssl.SSLException -> return "${server.address}'s secure connection failed (https). Its " +
                    "certificate may not be trusted; switch https off only on a network you trust."
            }
            t = t.cause
        }
        return networkWords(e, server)
    }
}

private class DavFs(private val share: Share) : RemoteFs {
    private val server = share.server
    private val base = share.name.trimEnd('/')
    private fun full(path: String) = join(base, path).let { if (it.isEmpty()) "/" else it }

    override fun stat(path: String): RemoteEntry {
        if (path.isEmpty()) return RemoteEntry(share.title, true, null, null)
        val (_, e) = Dav.propfind(server, full(path), 0).firstOrNull() ?: throw FileNotFoundException(path)
        return e.copy(name = path.substringAfterLast('/'))
    }

    override fun list(path: String): List<RemoteEntry> {
        val self = full(path).trimEnd('/')
        return Dav.propfind(server, full(path) + "/", 1).filter { (href, _) -> href.trimEnd('/') != self }.map { it.second }
    }

    override fun open(path: String, write: Boolean, truncate: Boolean): RemoteFile {
        val size = if (truncate) 0L else runCatching { stat(path).size ?: 0L }.getOrElse { if (write) 0L else throw it }
        val reader = StreamingReader { offset ->
            val r = Dav.check(Dav.http.newCall(Dav.request(server, full(path)).apply { if (offset > 0) header("Range", "bytes=$offset-") }.get().build()).execute())
            val input = r.body!!.byteStream()
            // A server that ignores Range sends the whole file: skip to the offset
            if (offset > 0 && r.code == 200) input.skipNBytesCompat(offset)
            object : StreamingReader.Closeable2 {
                override val input = input
                override fun close() = r.close()
            }
        }
        return WholeFileUpload(size, truncate, reader,
            download = { f -> if (size > 0) Dav.check(Dav.http.newCall(Dav.request(server, full(path)).get().build()).execute())
                .use { r -> f.outputStream().use { r.body!!.byteStream().copyTo(it) } } },
            upload = { f -> Dav.check(Dav.http.newCall(Dav.request(server, full(path))
                .put(f.asRequestBody("application/octet-stream".toMediaType())).build()).execute()).close() })
    }

    override fun exists(path: String) = path.isEmpty() || try { stat(path); true } catch (e: Dav.DavFailed) {
        if (e.code == 404) false else throw e
    } catch (e: FileNotFoundException) { false }

    override fun mkdir(path: String) {
        Dav.check(Dav.http.newCall(Dav.request(server, full(path) + "/").method("MKCOL", null).build()).execute()).close()
    }

    override fun createFile(path: String) {
        Dav.check(Dav.http.newCall(Dav.request(server, full(path)).header("If-None-Match", "*")
            .put(ByteArray(0).toRequestBody(null)).build()).execute()).close()
    }

    override fun delete(path: String) {
        Dav.check(Dav.http.newCall(Dav.request(server, full(path)).delete().build()).execute()).close()
    }

    override fun rename(from: String, to: String) {
        val destination = Dav.origin(server) + Dav.encodePath(full(to))
        Dav.check(Dav.http.newCall(Dav.request(server, full(from)).header("Destination", destination).header("Overwrite", "F")
            .method("MOVE", null).build()).execute()).close()
    }

    override fun describe(e: Throwable) = Dav.describe(e, server)
}

private fun InputStream.skipNBytesCompat(n: Long) {
    var left = n
    while (left > 0) {
        val s = skip(left)
        if (s <= 0) { if (read() < 0) return; left-- } else left -= s
    }
}

/** Network failures in words, the same for every protocol. */
fun networkWords(e: Throwable, server: Server): String {
    var t: Throwable? = e
    while (t != null) {
        when (t) {
            is java.net.UnknownHostException -> return "${server.address} wasn't found on this network."
            is java.net.ConnectException, is java.net.NoRouteToHostException ->
                return "${server.address} isn't answering. Check it's on, has ${server.protocol.title} switched on, and is on this network."
            is java.net.SocketTimeoutException -> return "${server.address} took too long to answer."
        }
        t = t.cause
    }
    return e.message ?: "Something went wrong talking to ${server.address}."
}

/** The file system for an SFTP, FTP or WebDAV share. */
internal fun protocolFs(share: Share): RemoteFs = when (share.server.protocol) {
    Protocol.SFTP -> SftpFs(share)
    Protocol.FTP -> FtpFs(share)
    Protocol.WEBDAV -> DavFs(share)
    else -> error("not handled here")
}
