package app.plait.shares

import com.hierynomus.mserref.NtStatus
import com.hierynomus.mssmb2.SMBApiException
import com.hierynomus.security.bc.BCSecurityProvider
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.session.Session
import com.hierynomus.smbj.share.DiskShare
import com.rapid7.client.dcerpc.mssrvs.ServerService
import com.rapid7.client.dcerpc.transport.SMBTransportFactories
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

/** A share the server offers (from its share list). */
data class OfferedShare(val name: String, val remark: String)

/**
 * SMB 2/3 through smbj. One client for the app; a signed-in session per server and login, and the open shares on
 * it, are kept and reused, and dropped (and made again) when the connection goes away.
 */
object Smb {
    private val config = SmbConfig.builder()
        // Android's JCE has no MD4 (NTLM) or AES-CMAC/CCM (SMB 3 signing and encryption): Bouncy Castle's
        .withSecurityProvider(BCSecurityProvider())
        .withTimeout(20, TimeUnit.SECONDS)
        .withSoTimeout(30, TimeUnit.SECONDS)
        .withMultiProtocolNegotiate(true)
        .withSigningRequired(false)
        .withEncryptData(false)
        .withDfsEnabled(false)
        .build()
    private val client = SMBClient(config)

    private val sessions = HashMap<Server, Session>()
    private val shares = HashMap<Pair<Server, String>, DiskShare>()

    /** Signs in to [server] (or reuses the session). */
    @Synchronized
    fun session(server: Server): Session {
        sessions[server]?.let { if (it.connection.isConnected) return it }
        sessions.remove(server)?.let(::closeSession)
        return authenticate(server).also { sessions[server] = it }
    }

    private fun authenticate(server: Server): Session {
        val connection = client.connect(server.host, server.effectivePort)
        val login = server.login
        try {
            return if (login.guest) {
                // Some servers turn the guest account away but take an anonymous sign-in (and the other way round)
                try {
                    connection.authenticate(AuthenticationContext.guest())
                } catch (e: SMBApiException) {
                    connection.authenticate(AuthenticationContext.anonymous())
                }
            } else {
                connection.authenticate(AuthenticationContext(login.user, login.password.toCharArray(), login.domain.ifBlank { null }))
            }
        } catch (e: Exception) {
            runCatching { connection.close() }
            throw e
        }
    }

    private fun closeSession(session: Session) {
        runCatching { session.close() }
        runCatching { session.connection.close() }
    }

    private inline fun <T> withProbeSession(server: Server, block: (Session) -> T): T {
        val session = authenticate(server)
        try {
            return block(session)
        } finally {
            closeSession(session)
        }
    }

    /** The share, open on its server (reused while connected). */
    @Synchronized
    fun disk(share: Share): DiskShare {
        val key = share.server to share.name
        shares[key]?.let { if (it.isConnected && it.treeConnect.session.connection.isConnected) return it }
        shares.remove(key)
        val connected = session(share.server).connectShare(share.name)
        if (connected !is DiskShare) {
            connected.close()
            throw IOException("${share.name} isn't a folder share")
        }
        val disk = connected
        shares[key] = disk
        return disk
    }

    /**
     * Runs [block] on the share; when the connection had gone (the server restarted, the phone changed networks),
     * signs in again once and retries.
     */
    fun <T> onShare(share: Share, block: (DiskShare) -> T): T {
        var current: DiskShare? = null
        return try {
            val disk = disk(share)
            current = disk
            block(disk)
        } catch (e: Exception) {
            if (!isConnectionLost(e)) throw e
            synchronized(this) {
                if (current == null || sessions[share.server] === current.treeConnect.session) drop(share.server)
            }
            block(disk(share))
        }
    }

    /** The folder shares [server] offers (not printers or the hidden admin ones ending in $). */
    fun listShares(server: Server): List<OfferedShare> = withProbeSession(server, ::listShares)

    internal fun findShares(server: Server): List<OfferedShare>? = withProbeSession(server) {
        try {
            listShares(it)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } catch (_: NoClassDefFoundError) {
            // Android lacks the java.rmi exceptions used by the RPC decoder.
            null
        }
    }

    private fun listShares(session: Session): List<OfferedShare> {
        val transport = SMBTransportFactories.SRVSVC.getTransport(session)
        return ServerService(transport).shares1
            .filter { (it.type and 0xFFFF) == 0 && !it.netName.endsWith("$") }
            .map { OfferedShare(it.netName, it.remark.orEmpty()) }
            .sortedBy { it.name.lowercase() }
    }

    /** Checks that [name] can be opened on [server] (for a share typed in by hand). */
    fun tryShare(server: Server, name: String) = withProbeSession(server) { session ->
        session.connectShare(name).use { share ->
            if (share !is DiskShare) throw IOException("$name isn't a folder share")
        }
    }

    @Synchronized
    fun drop(server: Server) {
        shares.keys.filter { it.first == server }.forEach { shares.remove(it) }
        sessions.remove(server)?.let(::closeSession)
    }

    /** Closes everything (the saved shares changed). */
    @Synchronized
    fun forget() {
        shares.clear()
        sessions.values.forEach(::closeSession)
        sessions.clear()
    }

    private fun isConnectionLost(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is com.hierynomus.smbj.common.SMBRuntimeException && t.message?.contains("closed", true) == true) return true
            if (t is com.hierynomus.protocol.transport.TransportException) return true
            if (t is SMBApiException && t.status in setOf(NtStatus.STATUS_NETWORK_SESSION_EXPIRED,
                    NtStatus.STATUS_USER_SESSION_DELETED, NtStatus.STATUS_NETWORK_NAME_DELETED)) return true
            if (t is java.net.SocketException) return true
            t = t.cause
        }
        return false
    }

    /** What went wrong, in words for a person. */
    fun describe(e: Throwable, server: Server? = null): String {
        val where = server?.address ?: "the server"
        var t: Throwable? = e
        while (t != null) {
            when (t) {
                is UnknownHostException -> return "$where wasn't found on this network."
                is ConnectException, is NoRouteToHostException ->
                    return "$where isn't answering. Check it's on, sharing files, and on this network."
                is SocketTimeoutException -> return "$where took too long to answer."
                is SMBApiException -> return when (t.status) {
                    NtStatus.STATUS_LOGON_FAILURE -> "The user name or password is wrong."
                    NtStatus.STATUS_ACCOUNT_DISABLED ->
                        "This account can't sign in to $where."
                    NtStatus.STATUS_ACCESS_DENIED -> "Access is denied."
                    NtStatus.STATUS_BAD_NETWORK_NAME -> "There's no share by that name."
                    NtStatus.STATUS_OBJECT_NAME_NOT_FOUND, NtStatus.STATUS_OBJECT_PATH_NOT_FOUND -> "It isn't there any more."
                    NtStatus.STATUS_OBJECT_NAME_COLLISION -> "Something by that name is already there."
                    NtStatus.STATUS_DISK_FULL -> "The share is full."
                    NtStatus.STATUS_SHARING_VIOLATION -> "It's open in another program."
                    else -> "The server said: ${t.status.name.removePrefix("STATUS_").lowercase().replace('_', ' ')}."
                }
            }
            t = t.cause
        }
        return e.message ?: "Something went wrong talking to $where."
    }
}
