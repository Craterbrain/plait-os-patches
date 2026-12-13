package app.plait.shares

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * How to sign in. SMB: as a guest, or with an account (the domain is empty for most home servers). NFS has no
 * sign-in: the server trusts the user and group ID the phone says it is ([uid], [gid]), like a Linux computer would.
 */
data class Login(val user: String = "", val password: String = "", val domain: String = "", val uid: Int = 1000, val gid: Int = 1000) {
    val guest get() = user.isBlank()
}

enum class Protocol(val title: String, val defaultPort: Int) {
    SMB("SMB", 445), NFS("NFS", 2049), SFTP("SFTP", 22), FTP("FTP", 21), WEBDAV("WebDAV", 443)
}

/** A server on the network: an address, an optional port (the protocol's own when 0), and how to sign in. */
data class Server(
    val host: String,
    val port: Int = 0,
    val login: Login = Login(),
    val protocol: Protocol = Protocol.SMB,
    /** NFS without a portmapper: where its mount service listens (0: ask the portmapper). */
    val mountPort: Int = 0,
    /** FTP: FTPS (explicit TLS); WebDAV: https. */
    val tls: Boolean = true,
    /** SFTP: the server's host key fingerprint, kept when the share was added; another key is refused. */
    val hostKey: String = "",
) {
    /** The port used: the one typed, else the protocol's (WebDAV: 443 or 80). */
    val effectivePort get() = when {
        port > 0 -> port
        protocol == Protocol.WEBDAV && !tls -> 80
        else -> protocol.defaultPort
    }
    /** "nas.local" or "192.168.1.251:4450" */
    val address get() = if (port > 0 && port != protocol.defaultPort) "$host:$port" else host

    companion object {
        /** "host", "host:port", "smb://host/…" or "\\host\…" as typed; the host and port only. */
        fun parseAddress(text: String): Pair<String, Int>? {
            var t = text.trim().removePrefix("smb://").removePrefix("\\\\").removePrefix("//")
            t = t.substringBefore('/').substringBefore('\\')
            if (t.isBlank() || t.any { it.isWhitespace() || it.isISOControl() }) return null
            // [v6]:port, v6 alone, or host:port
            if (t.startsWith("[")) {
                val end = t.indexOf(']')
                if (end <= 1) return null
                val host = t.substring(1, end)
                val rest = t.substring(end + 1)
                if (':' !in host) return null
                if (rest.isEmpty()) return host to 0
                if (!rest.startsWith(':')) return null
                return host to (parsePort(rest.drop(1)) ?: return null)
            }
            if (t.count { it == ':' } == 1) {
                val host = t.substringBefore(':').takeIf { it.isNotEmpty() } ?: return null
                return host to (parsePort(t.substringAfter(':')) ?: return null)
            }
            return t to 0
        }

        private fun parsePort(text: String) = text.toIntOrNull()?.takeIf { it in 1..65535 }
    }
}

/** A share on a server, saved by the user: one storage root in Files. */
data class Share(
    val id: String,
    val server: Server,
    /** The share's name on the server ("Media", "Public"). */
    val name: String,
    /** What Files calls it; the share's name unless renamed. */
    val label: String = name,
) {
    val title get() = label.ifBlank { name }
    val summary get() = when (server.protocol) {
        Protocol.NFS -> "${server.address} · NFS · user ID ${server.login.uid}"
        Protocol.SMB -> "${server.address} · " + if (server.login.guest) "Guest" else server.login.user
        else -> "${server.address} · ${server.protocol.title}" + if (server.login.guest) "" else " · ${server.login.user}"
    }
}

/**
 * The saved shares, in the app's private preferences. Passwords are encrypted with a key that never leaves the
 * phone's keystore, so a copy of the preferences file alone doesn't give them away.
 */
object ShareStore {
    const val AUTHORITY = "app.plait.shares.documents"
    private const val PREFS = "shares"
    private const val KEY_ALIAS = "plait-shares-passwords"

    @Volatile private var cache: List<Share>? = null
    private val unreadablePasswords = mutableMapOf<String, String>()

    fun all(context: Context): List<Share> = cache ?: synchronized(this) {
        cache ?: load(context).also { cache = it }
    }

    fun get(context: Context, id: String) = all(context).firstOrNull { it.id == id }

    fun newId() = UUID.randomUUID().toString().substring(0, 8)

    /** Adds or replaces (by id), keeping the order shares were added in. */
    fun save(context: Context, share: Share) = save(context, listOf(share))

    fun save(context: Context, shares: List<Share>) = update(context) { list ->
        list.associateByTo(LinkedHashMap()) { it.id }.apply {
            shares.forEach { put(it.id, it) }
        }.values.toList()
    }

    fun remove(context: Context, id: String) = update(context) { list -> list.filterNot { it.id == id } }

    private fun update(context: Context, change: (List<Share>) -> List<Share>) = synchronized(this) {
        val previous = all(context)
        val next = change(previous)
        val json = JSONArray()
        val oldShares = previous.associateBy { it.id }
        val retainedPasswords = mutableMapOf<String, String>()
        next.forEach { s ->
            val password = s.server.login.password
            val retained = unreadablePasswords[s.id]?.takeIf {
                password.isEmpty() && oldShares[s.id]?.server?.login == s.server.login
            }
            if (retained != null) retainedPasswords[s.id] = retained
            json.put(JSONObject()
                .put("id", s.id).put("host", s.server.host).put("port", s.server.port)
                .put("user", s.server.login.user).put("domain", s.server.login.domain)
                .put("password", retained ?: if (password.isEmpty()) "" else encrypt(password))
                .put("share", s.name).put("label", s.label)
                .put("protocol", s.server.protocol.name).put("mountPort", s.server.mountPort)
                .put("uid", s.server.login.uid).put("gid", s.server.login.gid)
                .put("tls", s.server.tls).put("hostKey", s.server.hostKey))
        }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit {
            putString("shares", json.toString())
        }
        unreadablePasswords.clear()
        unreadablePasswords.putAll(retainedPasswords)
        cache = next
        Remotes.retire(previous.filter { it !in next })
        // Files shows the new list of roots
        context.contentResolver.notifyChange(DocumentsContract.buildRootsUri(AUTHORITY), null)
    }

    private fun load(context: Context): List<Share> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("shares", null) ?: return emptyList()
        return runCatching {
            val json = JSONArray(text)
            List(json.length()) { i ->
                val o = json.getJSONObject(i)
                val id = o.getString("id")
                val sealed = o.optString("password")
                val password = if (sealed.isEmpty()) "" else try {
                    decrypt(sealed)
                } catch (e: Exception) {
                    unreadablePasswords[id] = sealed
                    android.util.Log.w("PlaitShares", "Could not read saved credentials")
                    ""
                }
                Share(
                    id,
                    Server(o.getString("host"), o.optInt("port"),
                        Login(o.optString("user"), password, o.optString("domain"), o.optInt("uid", 1000), o.optInt("gid", 1000)),
                        runCatching { Protocol.valueOf(o.optString("protocol", "SMB")) }.getOrDefault(Protocol.SMB),
                        o.optInt("mountPort"), o.optBoolean("tls", true), o.optString("hostKey")),
                    o.getString("share"), o.optString("label"),
                )
            }
        }.getOrElse {
            android.util.Log.w("PlaitShares", "Could not read saved shares")
            emptyList()
        }
    }

    /** Files opens a share's root with this. */
    fun rootUri(share: Share): Uri = DocumentsContract.buildRootUri(AUTHORITY, share.id)

    // ------------------------------------------------------------------ passwords

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        if (!create) throw java.security.KeyStoreException("Password key unavailable")
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build())
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key(create = true)) }
        val sealed = cipher.iv + cipher.doFinal(plain.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun decrypt(text: String): String {
        val sealed = Base64.decode(text, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(128, sealed, 0, 12))
        return String(cipher.doFinal(sealed, 12, sealed.size - 12))
    }
}
