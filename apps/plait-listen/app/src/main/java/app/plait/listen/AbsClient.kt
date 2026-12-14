package app.plait.listen

import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.json.JSONArray
import org.json.JSONObject

internal const val ABS_REDIRECT = "plaitlisten://oauth"
internal val absMimeTypes = listOf("audio/mpeg", "audio/mp4", "audio/m4a", "audio/x-m4a", "audio/aac",
    "audio/flac", "audio/x-flac", "audio/ogg", "audio/opus", "audio/wav", "audio/x-wav", "audio/webm")
internal fun absEncode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
internal fun absBase(input: String): URI? = runCatching {
    URI(input.trim().trimEnd('/')).takeIf {
        it.scheme in setOf("https", "http") && !it.host.isNullOrBlank() && it.userInfo == null &&
            it.rawQuery == null && it.fragment == null && it.port in -1..65535
    }?.normalize()
}.getOrNull()

internal fun absEndpoint(base: URI, source: String): URI {
    val link = base.resolve(source)
    fun port(uri: URI) = if (uri.port >= 0) uri.port else if (uri.scheme == "https") 443 else 80
    if (link.scheme != base.scheme || !link.host.equals(base.host, true) || port(link) != port(base) ||
        link.userInfo != null || link.fragment != null || link.hasQueryName(setOf("token", "accesstoken", "refreshtoken", "access_token", "refresh_token"))
    ) throw IOException("The server returned an unexpected address.")
    return link
}

internal fun URI.hasQueryName(names: Set<String>): Boolean = rawQuery?.split('&')?.any {
    val key = try { java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") }
    catch (_: IllegalArgumentException) { return@any true }
    key.lowercase(java.util.Locale.ROOT) in names
} == true

internal data class AbsTokens(val access: String, val refresh: String) {
    override fun toString() = "AbsTokens(redacted)"
}
internal data class AbsLogin(val username: String, val version: String, val defaultLibrary: String?, val tokens: AbsTokens)
internal data class AbsCertificate(val subject: String, val fingerprint: String)
internal class AbsTlsFailure(val certificate: AbsCertificate) : IOException("The server’s certificate needs approval.")
internal class AbsHttpError(val status: Int) : IOException("The server returned HTTP $status.")
internal data class AbsResponse(val body: ByteArray, val headers: Map<String, List<String>>) {
    fun json(): JSONObject {
        if (!boundedJson(body)) throw IOException("Invalid server JSON")
        return JSONObject(body.toString(Charsets.UTF_8))
    }
    override fun toString() = "AbsResponse(${body.size} bytes)"
    fun header(name: String) = headers.entries.firstOrNull { it.key.equals(name, true) }?.value.orEmpty()
}
internal fun absFingerprint(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(":") { "%02X".format(it) }
internal fun acceptAbsPin(pinned: String?, presented: String): Boolean =
    pinned != null && MessageDigest.isEqual(pinned.toByteArray(), presented.toByteArray())

internal fun checkAbsCertificate(pin: String?, presented: ByteArray?, platformCheck: () -> Unit) {
    if (pin == null) platformCheck()
    else if (presented == null || !acceptAbsPin(pin, absFingerprint(presented))) {
        throw CertificateException("Certificate pin changed")
    }
}

internal class AbsHttp(val base: URI, private val pin: String? = null) {
    private val socketFactory by lazy {
        sslContext { chain, type ->
            checkAbsCertificate(pin, chain.firstOrNull()?.encoded) { platformTrust.checkServerTrusted(chain, type) }
        }.socketFactory
    }
    // Exact pins and the unpinned platform rejection are covered by AuditInputTest.
    @android.annotation.SuppressLint("CustomX509TrustManager")
    private fun sslContext(check: (Array<X509Certificate>, String) -> Unit): SSLContext =
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<X509TrustManager>(object : X509TrustManager {
                override fun getAcceptedIssuers() = platformTrust.acceptedIssuers
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
                    platformTrust.checkClientTrusted(chain, authType)
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = check(chain, authType)
            }), null)
        }

    fun url(path: String) = absEndpoint(base, base.toString() + path)
    fun connection(endpoint: URI): HttpURLConnection {
        val target = absEndpoint(base, endpoint.toString())
        if (!serverTransportAllowed(base)) throw IOException("Use HTTPS for a server outside the local network.")
        return (target.toURL().openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            useCaches = false
            setRequestProperty("User-Agent", "PlaitListen/${BuildConfig.VERSION_NAME}")
            if (this is HttpsURLConnection && pin != null) {
                sslSocketFactory = socketFactory
                hostnameVerifier = javax.net.ssl.HostnameVerifier { host, session ->
                    host.equals(base.host, true) && (session.peerCertificates.firstOrNull() as? X509Certificate)?.let {
                        acceptAbsPin(pin, absFingerprint(it.encoded))
                    } == true
                }
            }
        }
    }

    fun request(method: String, path: String, body: JSONObject? = null, headers: Map<String, String> = emptyMap(),
        acceptRedirect: Boolean = false, limit: Int = 16 * 1024 * 1024, form: String? = null): AbsResponse {
        val endpoint = url(path)
        val connection = connection(endpoint)
        var presented: X509Certificate? = null
        if (connection is HttpsURLConnection) {
            connection.sslSocketFactory = sslContext { chain, type ->
                presented = chain.firstOrNull()
                checkAbsCertificate(pin, presented?.encoded) { platformTrust.checkServerTrusted(chain, type) }
            }.socketFactory
        }
        try {
            prepare(connection, method, body, headers, form)
            val code = connection.responseCode
            if (code !in 200..299 && !(acceptRedirect && code in 300..399)) throw AbsHttpError(code)
            val data = if (code in 300..399) ByteArray(0) else connection.inputStream.use { it.readPodcastBytes(limit) }
            return AbsResponse(data, connection.headerFields.filterKeys { it != null })
        } catch (error: IOException) {
            if (error is SSLHandshakeException || error is SSLPeerUnverifiedException) {
                presented?.let { throw AbsTlsFailure(AbsCertificate(it.subjectX500Principal.name, absFingerprint(it.encoded))) }
            }
            if (error is AbsHttpError) throw error
            throw IOException("Couldn’t connect to the server.")
        } finally {
            connection.disconnect()
        }
    }

    private fun prepare(connection: HttpURLConnection, method: String, body: JSONObject?, headers: Map<String, String>, form: String?) {
        connection.requestMethod = method
        headers.forEach(connection::setRequestProperty)
        val text = form ?: body?.toString()
        if (text != null) {
            val data = text.toByteArray()
            connection.doOutput = true
            connection.setRequestProperty("Content-Type", if (form == null) "application/json" else "application/x-www-form-urlencoded")
            connection.setFixedLengthStreamingMode(data.size)
            connection.outputStream.use { it.write(data) }
        }
    }

    companion object {
        private val platformTrust by lazy {
            TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(null as java.security.KeyStore?)
            }.trustManagers.filterIsInstance<X509TrustManager>().single()
        }
    }
}

internal class AbsCredentialSession(
    initial: AbsTokens?,
    private val persist: (AbsTokens?) -> Unit,
    private val exchange: (String) -> AbsTokens,
    private val relogin: () -> AbsTokens? = { null },
    private val apiKey: () -> String? = { null },
    private val rejected: () -> Unit = {},
) {
    @Volatile private var tokens = initial
    @Volatile private var closed = false
    fun current(): AbsTokens? = tokens

    @Synchronized fun change(value: AbsTokens?) {
        if (closed && value != null) throw AbsHttpError(401)
        persist(value)
        tokens = value
    }

    @Synchronized fun refresh(previous: AbsTokens?): AbsTokens {
        if (closed) throw AbsHttpError(401)
        val active = tokens
        if (active != null && active != previous) return active
        val rotated = try {
            if (active != null) exchange(active.refresh) else relogin() ?: throw AbsHttpError(401)
        } catch (error: AbsHttpError) {
            if (error.status != 401 && error.status != 403) throw error
            if (active == null) {
                rejected()
                throw error
            }
            try {
                relogin() ?: throw error
            } catch (failure: AbsHttpError) {
                if (failure.status == 401 || failure.status == 403) {
                    change(null)
                    rejected()
                }
                throw failure
            }
        }
        change(rotated)
        return rotated
    }

    @Synchronized fun end(logout: (AbsTokens) -> Unit) {
        if (closed) return
        closed = true
        try { tokens?.let(logout) } finally { change(null) }
    }

    fun maintain(now: Long = System.currentTimeMillis()) {
        if (apiKey() != null) return
        val active = tokens
        if (active == null || absTokenExpiring(active.access, now)) refresh(active)
    }

    fun <T> authorized(send: (String) -> T): T {
        if (closed) throw AbsHttpError(401)
        val key = apiKey()
        if (key != null) {
            try {
                return send(key)
            } catch (error: AbsHttpError) {
                if (error.status == 401) rejected()
                throw error
            }
        }
        val active = tokens ?: refresh(null)
        return try {
            send(active.access)
        } catch (error: AbsHttpError) {
            if (error.status != 401) throw error
            send(refresh(active).access)
        }
    }

}

internal class AbsClient(
    val http: AbsHttp, tokens: AbsTokens? = null, persist: (AbsTokens?) -> Unit = {},
    password: () -> Pair<String, String>? = { null }, apiKey: () -> String? = { null }, rejected: () -> Unit = {},
) {
    val credentials = AbsCredentialSession(tokens, persist, exchange = { refresh ->
        loginPayload(http.request("POST", "/auth/refresh", headers = mapOf("x-refresh-token" to refresh)).json()).tokens
    }, relogin = { password()?.let { loginRequest(it.first, it.second).tokens } }, apiKey = apiKey, rejected = rejected)

    fun discover(): JSONObject {
        http.request("GET", "/ping")
        return http.request("GET", "/status").json().also {
            if (it.optString("app") != "audiobookshelf" || !it.optBoolean("isInit") ||
                it.optString("serverVersion").substringBefore('.') != "2") throw IOException("An initialized Audiobookshelf 2.x server is required.")
        }
    }

    private fun loginRequest(username: String, password: String): AbsLogin = loginPayload(
        http.request("POST", "/login", JSONObject().put("username", username).put("password", password),
            mapOf("x-return-tokens" to "true")).json()
    )

    fun login(username: String, password: String) = loginRequest(username, password).also { credentials.change(it.tokens) }

    fun logout() = credentials.end { tokens ->
        http.request("POST", "/logout", headers = mapOf("x-refresh-token" to tokens.refresh), acceptRedirect = true)
    }

    fun request(method: String, path: String, body: JSONObject? = null): AbsResponse = credentials.authorized { access ->
        http.request(method, path, body, mapOf("Authorization" to "Bearer $access"))
    }
    fun get(path: String) = request("GET", path).json()
    fun libraries() = get("/api/libraries").getJSONArray("libraries").objects()
    fun items(library: String, page: Int) =
        get("/api/libraries/${absEncode(library)}/items?limit=100&page=$page&sort=media.metadata.title&desc=0&minified=0").getJSONArray("results").objects()
    fun item(id: String) = get("/api/items/${absEncode(id)}?expanded=1&include=progress")
    fun play(item: String, episode: String?, device: String): JSONObject =
        request("POST", "/api/items/${absEncode(item)}/play" + (episode?.let { "/${absEncode(it)}" } ?: ""),
            JSONObject().put("deviceInfo", absDevice(device)).put("forceDirectPlay", true)
                .put("mediaPlayer", "Plait Listen").put("supportedMimeTypes", JSONArray(absMimeTypes))).json()
    fun sync(id: String, position: Long, duration: Long, listened: Long, close: Boolean) =
        request("POST", "/api/session/${absEncode(id)}/${if (close) "close" else "sync"}",
            JSONObject().put("currentTime", position / 1000.0).put("duration", duration / 1000.0).put("timeListened", listened / 1000.0))
    fun closeSession(id: String) = request("POST", "/api/session/${absEncode(id)}/close", JSONObject())
    fun progress(): List<JSONObject> = try {
        get("/api/me/progress").getJSONArray("mediaProgress").objects()
    } catch (e: AbsHttpError) {
        if (e.status != 404) throw e
        get("/api/me").optJSONArray("mediaProgress")?.objects().orEmpty()
    }
    fun updateProgress(item: String, episode: String?, body: JSONObject) = request("PATCH",
        "/api/me/progress/${absEncode(item)}" + (episode?.let { "/${absEncode(it)}" } ?: ""), body)
    fun localSession(body: JSONObject) = request("POST", "/api/session/local", body)

    fun openMedia(endpoint: URI, range: String?): HttpURLConnection = credentials.authorized { access ->
        val connection = http.connection(endpoint)
        try {
            connection.setRequestProperty("Authorization", "Bearer $access")
            range?.let { connection.setRequestProperty("Range", it) }
            val code = connection.responseCode
            if (code !in 200..299) {
                // The path (no host, no query, no token) and the server's own error text, for diagnosing failed streams
                val reason = runCatching { connection.errorStream?.use { it.readNBytes(300).decodeToString() } }.getOrNull()
                android.util.Log.w("ListenABS", "HTTP $code for ${endpoint.rawPath}: ${reason.orEmpty().replace('\n', ' ')}")
                throw AbsHttpError(code)
            }
            connection
        } catch (e: Exception) {
            connection.disconnect()
            throw e
        }
    }
}

internal fun absDevice(id: String) = JSONObject().put("deviceId", id).put("clientName", "Plait Listen")
    .put("clientVersion", BuildConfig.VERSION_NAME).put("manufacturer", "Android")

internal fun loginPayload(json: JSONObject): AbsLogin {
    val user = json.getJSONObject("user")
    return AbsLogin(user.getString("username"), json.optJSONObject("serverSettings")?.optString("version").orEmpty(),
        json.optString("userDefaultLibraryId").takeIf { it.isNotBlank() },
        AbsTokens(user.getString("accessToken"), user.getString("refreshToken")))
}

internal fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull(::optJSONObject)
internal fun absMillis(seconds: Double) = if (seconds.isFinite() && seconds >= 0 && seconds < Long.MAX_VALUE / 1000.0)
    kotlin.math.round(seconds * 1000).toLong() else 0L

internal data class AbsSso(val server: URI, val verifier: String, val state: String, val cookie: String, val browser: String) {
    override fun toString() = "AbsSso(redacted)"
}
internal fun absSsoStart(http: AbsHttp): AbsSso {
    val random = SecureRandom()
    fun nonce() = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))
    val verifier = nonce()
    val state = nonce()
    val challenge = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
    val start = http.request("GET", "/auth/openid?response_type=code&redirect_uri=${absEncode(ABS_REDIRECT)}" +
        "&state=${absEncode(state)}&code_challenge=$challenge&code_challenge_method=S256", acceptRedirect = true)
    val location = start.header("Location").singleOrNull()?.let(http.base::resolve)
        ?.takeIf { (it.scheme == "https" || http.base.scheme == "http" && serverTransportAllowed(it)) &&
            it.userInfo == null && it.host != null }
        ?: throw IOException("Audiobookshelf did not return an identity provider.")
    val cookie = start.header("Set-Cookie").joinToString("; ") { it.substringBefore(';') }
    if (cookie.isBlank()) throw IOException("Audiobookshelf did not return a sign-in session.")
    return AbsSso(http.base, verifier, state, cookie, location.toString())
}

internal fun absSsoFinish(http: AbsHttp, sso: AbsSso, state: String?, code: String?): AbsLogin {
    if (http.base != sso.server || state != sso.state || code.isNullOrBlank()) throw IOException("This sign-in request expired.")
    return loginPayload(http.request("GET", "/auth/openid/callback?state=${absEncode(state)}&code=${absEncode(code)}" +
        "&code_verifier=${absEncode(sso.verifier)}", headers = mapOf("Cookie" to sso.cookie)).json())
}

internal fun absTokenExpiring(jwt: String, now: Long): Boolean = runCatching {
    val payload = JSONObject(Base64.getUrlDecoder().decode(jwt.split('.')[1]).toString(Charsets.UTF_8))
    payload.getLong("exp") <= now / 1000 + 120
}.getOrDefault(false)
