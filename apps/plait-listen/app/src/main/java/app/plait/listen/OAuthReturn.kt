package app.plait.listen

import android.net.Uri
import java.net.URI
import java.net.URLDecoder
import kotlinx.coroutines.flow.MutableStateFlow

/** The custom scheme has no trustworthy browser referrer. An unpredictable state gates its one pending return. */
internal class OAuthReturn(private val clock: () -> Long = System::currentTimeMillis) {
    private var state: String? = null
    private var expires = 0L

    @Synchronized fun begin(state: String) {
        this.state = state
        expires = clock() + 5 * 60_000
    }

    @Synchronized fun clear(state: String) {
        if (state == this.state) this.state = null
    }

    @Synchronized fun accept(address: String): String? {
        if (address.length > 8192 || state == null || clock() >= expires) return null
        val uri = runCatching { URI(address) }.getOrNull() ?: return null
        if (uri.scheme != "plaitlisten" || uri.rawAuthority != "oauth" || !uri.rawPath.isNullOrEmpty() ||
            uri.rawFragment != null) return null
        val query = decode(uri.rawQuery ?: return null) ?: return null
        if (query.keys != setOf("state", "code") || query["state"] != state) return null
        val code = query.getValue("code").takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return null
        state = null
        return code
    }

    private fun decode(query: String): Map<String, String>? = runCatching {
        val parts = query.split('&', limit = 3)
        if (parts.size != 2) return null
        val pairs = parts.map {
            val equals = it.indexOf('=')
            if (equals <= 0) return null
            URLDecoder.decode(it.substring(0, equals), "UTF-8") to URLDecoder.decode(it.substring(equals + 1), "UTF-8")
        }
        pairs.toMap()
    }.getOrNull()
}

internal object AbsOAuthCallback {
    private val gate = OAuthReturn()
    val received = MutableStateFlow<String?>(null)

    fun begin(state: String) {
        received.value = null
        gate.begin(state)
    }

    fun clear(state: String) { gate.clear(state); received.value = null }

    fun accept(uri: Uri?): Boolean {
        if (uri?.scheme != "plaitlisten") return false
        gate.accept(uri.toString())?.let { received.value = it }
        return true
    }
}
