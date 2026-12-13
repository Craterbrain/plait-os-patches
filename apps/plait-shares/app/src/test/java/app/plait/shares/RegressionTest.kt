package app.plait.shares

import app.plait.shares.nfs.AuthSys
import app.plait.shares.nfs.Connector
import app.plait.shares.nfs.Nfs3Session
import app.plait.shares.nfs.RpcConnection
import app.plait.shares.nfs.RpcException
import app.plait.shares.nfs.XdrReader
import app.plait.shares.nfs.XdrWriter
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.nio.ByteBuffer

class RegressionTest {
    @Test fun documentTreeRequiresValidPathComponents() {
        assertTrue(isDocumentDescendant("id/", "id/folder/file"))
        assertTrue(isDocumentDescendant("id/folder/", "id/folder/file"))
        assertFalse(isDocumentDescendant("id/folder", "id/folder-other/file"))
        assertFalse(isDocumentDescendant("id/folder", "id/folder/"))
        assertFalse(isDocumentDescendant("id/folder", "id/folder/../file"))
        assertFalse(isDocumentDescendant("id", "other/file"))
        assertNull(documentPath("id/folder//file"))
        assertFalse(validDocumentName("folder\\file"))
        assertFalse(validDocumentName("file\r\n"))
        assertEquals("folder/a+b", documentPath("id/folder/a+b"))
    }

    @Test fun rejectsMalformedExplicitPorts() {
        for (address in listOf(":445", "nas:0", "nas:65536", "nas:-1", "[::1", "[::1]:abc", "[::1]x")) {
            assertNull(address, Server.parseAddress(address))
        }
        assertEquals("::1" to 0, Server.parseAddress("[::1]"))
        assertEquals("::1" to 445, Server.parseAddress("[::1]:445"))
        assertEquals("nas" to 65535, Server.parseAddress("nas:65535"))
    }

    @Test fun webDavHrefDecodingPreservesLiteralPlusAndRejectsEncodedSeparator() {
        assertEquals("/a+b/c+d e", davHrefPath("https://nas/a+b/c%2Bd%20e"))
        assertNull(davHrefPath("/a%2Fb"))
        assertNull(davHrefPath("/malformed%"))
        val server = Server("::1", protocol = Protocol.WEBDAV)
        assertEquals("https://[::1]/root", Dav.request(server, "root").build().url.toString())
    }

    @Test fun webDavRootListingAndPartialWriteWithoutReportedLength() {
        val original = "0123456789".toByteArray()
        var upload = ByteArray(0)
        com.sun.net.httpserver.HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
            createContext("/") { exchange ->
                exchange.use {
                    val path = it.requestURI.rawPath
                    val body = when (it.requestMethod) {
                        "PROPFIND" -> {
                            val file = "<d:response><d:href>/a+b</d:href></d:response>"
                            val root = "<d:response><d:href>/</d:href><d:resourcetype><d:collection/></d:resourcetype></d:response>"
                            ("<d:multistatus xmlns:d=\"DAV:\">" +
                                (if (path == "/") root + file else file) + "</d:multistatus>").toByteArray()
                        }
                        "GET" -> original
                        "PUT" -> {
                            upload = it.requestBody.readBytes()
                            it.sendResponseHeaders(204, -1)
                            return@createContext
                        }
                        else -> error(it.requestMethod)
                    }
                    it.sendResponseHeaders(if (it.requestMethod == "PROPFIND") 207 else 200, body.size.toLong())
                    it.responseBody.write(body)
                }
            }
            start()
            try {
                val server = Server("127.0.0.1", address.port, protocol = Protocol.WEBDAV, tls = false)
                val fs = protocolFs(Share("dav-regression", server, "/"))
                assertEquals(listOf("a+b"), fs.list("").map { it.name })
                fs.open("a+b", write = true, truncate = false).use { it.write(4, "AB".toByteArray(), 0, 2) }
                assertArrayEquals("0123AB6789".toByteArray(), upload)
            } finally {
                stop(0)
            }
        }
    }

    @Test fun ftpProbeRejectsAListingTheServerRefuses() {
        ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { control ->
            val commands = FutureTask {
                control.accept().use { socket ->
                    socket.soTimeout = 5_000
                    val input = socket.getInputStream().bufferedReader()
                    val output = socket.getOutputStream().bufferedWriter()
                    fun reply(line: String) {
                        output.write("$line\r\n")
                        output.flush()
                    }
                    reply("220 Test FTP")
                    ServerSocket(0, 4, java.net.InetAddress.getByName("127.0.0.1")).use { data ->
                        while (true) {
                            when (val command = input.readLine()?.substringBefore(' ') ?: break) {
                                "USER" -> reply("230 Signed in")
                                "TYPE", "OPTS" -> reply("200 OK")
                                "FEAT" -> reply("502 No features")
                                "SYST" -> reply("215 UNIX Type: L8")
                                "EPSV" -> reply("229 Entering Extended Passive Mode (|||${data.localPort}|)")
                                "PASV" -> reply("227 Entering Passive Mode (127,0,0,1,${data.localPort / 256},${data.localPort % 256})")
                                "MLSD", "LIST" -> reply("550 Access denied")
                                "QUIT" -> { reply("221 Goodbye"); break }
                                else -> error("Unexpected FTP command: $command")
                            }
                        }
                    }
                }
            }
            Thread(commands).apply { isDaemon = true; start() }
            val server = Server("127.0.0.1", control.localPort, protocol = Protocol.FTP, tls = false)
            val result = runCatching { probeFolder(Share("ftp-regression", server, "/denied")) }
            commands.get(5, TimeUnit.SECONDS)
            assertThrows(Ftp.FtpFailed::class.java) { result.getOrThrow() }
        }
    }

    @Test fun nfsMountFailureClosesDataConnectionAndRetriesMount() {
        var dataOpens = 0
        var dataCloses = 0
        var mountOpens = 0
        val connector = Connector { _, port, _ ->
            if (port == 2049) {
                dataOpens++
                RpcConnection(ByteArrayInputStream(byteArrayOf()), ByteArrayOutputStream()) { dataCloses++ }
            } else {
                mountOpens++
                throw IOException("mount unavailable")
            }
        }
        Nfs3Session("nas", "/", AuthSys(1000, 1000), connector, nfsPort = 2049, mountPort = 2050).use {
            repeat(2) { _ -> assertThrows(IOException::class.java) { it.handle("") } }
        }
        assertEquals(2, mountOpens)
        assertEquals(2, dataOpens)
        assertEquals(2, dataCloses)
    }

    @Test fun nfsUsesAdvertisedWriteSizeAndRequiresStableAcknowledgement() {
        val writes = mutableListOf<Int>()
        var committed = 2
        val handle = byteArrayOf(42)
        val connector = Connector { _, port, _ ->
            val input = object : ByteArrayInputStream(byteArrayOf()) {
                fun reply(xid: Int, payload: XdrWriter) {
                    val record = XdrWriter().int(xid).int(1).int(0).int(0).int(0).int(0)
                        .fixed(payload.bytes()).bytes()
                    buf = XdrWriter().int(Int.MIN_VALUE or record.size).fixed(record).bytes()
                    pos = 0
                    count = buf.size
                }
            }
            val output = object : ByteArrayOutputStream() {
                override fun flush() {
                    val call = XdrReader(ByteBuffer.wrap(toByteArray()))
                    reset()
                    call.int()
                    val xid = call.int()
                    repeat(4) { call.int() }
                    val procedure = call.int()
                    repeat(2) { call.int(); call.opaque() }
                    val response = XdrWriter().int(0)
                    when {
                        port == 2050 -> response.opaque(handle)
                        procedure == 19 -> response.bool(false).int(2).int(0).int(0).int(2)
                        procedure == 7 -> {
                            assertArrayEquals(handle, call.opaque())
                            call.long()
                            val length = call.int()
                            assertEquals(2, call.int())
                            assertEquals(length, call.opaque().size)
                            writes += length
                            response.bool(false).bool(false).int(length).int(committed).long(0)
                        }
                        else -> error("Unexpected NFS procedure: $procedure")
                    }
                    input.reply(xid, response)
                }
            }
            RpcConnection(input, output) {}
        }
        Nfs3Session("nas", "/", AuthSys(1000, 1000), connector, nfsPort = 2049, mountPort = 2050).use {
            it.write(it.handle(""), 0, ByteArray(5), 0, 5)
            assertEquals(listOf(2, 2, 1), writes)
            committed = 0
            assertThrows(RpcException::class.java) { it.write(handle, 0, ByteArray(1), 0, 1) }
        }
    }

    @Test fun xdrRejectsOutOfBoundsOpaqueValuesBeforeWritingToDestination() {
        val dest = ByteArray(8)
        val oversized = XdrReader(ByteBuffer.wrap(XdrWriter().opaque(byteArrayOf(1, 2, 3)).bytes()))
        assertThrows(RpcException::class.java) { oversized.opaqueInto(dest, 0, 2) }
        assertArrayEquals(ByteArray(8), dest)
        val truncated = XdrReader(ByteBuffer.wrap(XdrWriter().int(Int.MAX_VALUE).bytes()))
        assertThrows(RpcException::class.java) { truncated.opaque() }
    }
}
