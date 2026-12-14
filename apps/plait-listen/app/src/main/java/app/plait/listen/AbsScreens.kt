package app.plait.listen

import android.content.Intent
import android.net.Uri
import android.view.ViewStructure
import android.widget.FrameLayout
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalAutofillManager
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.plait.design.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun AbsServersScreen(view: AbsView, modifier: Modifier, add: () -> Unit, select: (ListenServer) -> Unit) {
    Column(modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PlaitFilledButton(onClick = add) { Text("Add server") }
        if (view.servers.isEmpty()) Text("Add a server to browse its books and podcasts.")
        else SettingsGroup(sidePadding = 0.dp) {
            view.servers.forEach { server ->
                row {
                    SettingsRow(server.name, subtitle = listOf(server.username, server.version,
                        if (server.signInAgain) "Sign in again" else itemCount(server.libraries.size)).joinToString(" · "),
                        icon = PlaitIcon.Server, onClick = { select(server) })
                }
            }
        }
    }
}

@Composable
internal fun AbsServerSheet(server: ListenServer, remembered: Boolean, dismiss: () -> Unit, toggle: (String, Boolean) -> Unit,
    signin: () -> Unit, forget: () -> Unit, signout: () -> Unit,
    certificate: AbsCertificate? = null, trust: (AbsCertificate) -> Unit = {},
    quality: (Boolean, StreamQuality) -> Unit = { _, _ -> }) {
    var confirm by remember { mutableStateOf(false) }
    PlaitScrollSheet(dismiss, title = server.name) {
        Text("${server.username} · ${server.type.label} ${server.version}")
        PlainHttpServerNotice(server.address)
        if (certificate != null) NoticeCard(Tone.Warning) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Check this certificate with your server admin before trusting it.")
                Text(certificate.subject)
                Text(certificate.fingerprint, style = MaterialTheme.typography.bodySmall)
                PlaitTonalButton(onClick = { trust(certificate) }) { Text("Trust this certificate") }
            }
        }
        SettingsGroup(sidePadding = 0.dp) {
            server.libraries.forEach { library ->
                row { SwitchRow(library.name, library.id in server.visible, { toggle(library.id, it) }) }
            }
        }
        if (server.type.music) {
            var wifi by remember { mutableStateOf<Boolean?>(null) }
            SettingsGroup(sidePadding = 0.dp) {
                row { SettingsRow("Wi-Fi quality", value = server.wifiQuality.label, onClick = { wifi = true }) }
                row { SettingsRow("Mobile quality", value = server.mobileQuality.label, onClick = { wifi = false }) }
            }
            wifi?.let { selected ->
                val current = if (selected) server.wifiQuality else server.mobileQuality
                PlaitScrollSheet({ wifi = null }, title = if (selected) "Wi-Fi quality" else "Mobile quality") {
                    SettingsGroup(sidePadding = 0.dp) {
                        StreamQuality.entries.filter { !it.opus || server.type == ServerType.Jellyfin || "transcoding" in server.extensions }
                            .forEach { option -> row {
                                SettingsRow(option.label, icon = PlaitIcon.Check.takeIf { option == current }, onClick = {
                                    quality(selected, option)
                                    wifi = null
                                })
                            } }
                    }
                }
            }
        }
        SettingsGroup(sidePadding = 0.dp) {
            if (server.signInAgain) row { SettingsRow("Sign in again", icon = PlaitIcon.Person, onClick = signin) }
            if (remembered) row { SettingsRow("Forget password", icon = PlaitIcon.Lock, onClick = forget) }
            row { SettingsRow("Sign out", icon = PlaitIcon.Back, onClick = { confirm = true }) }
        }
    }
    if (confirm) PlaitDialog("Sign out of ${server.name}?", "Sign out", { confirm = false; signout() }, { confirm = false }, destructive = true) {
        Text("Downloads from this server will be removed.")
    }
}

@Composable
internal fun AbsSignInSheet(repository: ServerRepository, previous: ListenServer?, dismiss: () -> Unit, saved: () -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf(previous?.address.orEmpty()) }
    var type by remember { mutableStateOf(previous?.type ?: ServerType.Audiobookshelf) }
    var quick by remember { mutableStateOf<QuickConnect?>(null) }
    var host by remember { mutableStateOf(absBase(address)) }
    var pin by remember { mutableStateOf(previous?.pin) }
    var certificate by remember { mutableStateOf<AbsCertificate?>(null) }
    var methods by remember { mutableStateOf<List<String>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var sso by remember { mutableStateOf<AbsSso?>(null) }
    val callback by AbsOAuthCallback.received.collectAsState()
    fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: AbsTlsFailure) {
                certificate = e.certificate
            } catch (e: AbsHttpError) {
                error = if (e.status == 401 || e.status == 403) "The server rejected the sign-in."
                    else "The server returned HTTP ${e.status}."
            } catch (_: Exception) {
                error = "Couldn’t connect. Check the server type and address, then try again."
            } finally {
                busy = false
            }
        }
    }
    fun discover() {
        val base = absBase(address)
        if (base == null) {
            error = "Enter an http or https server address."
            return
        }
        host = base
        run {
            methods = withContext(Dispatchers.IO) {
                val http = AbsHttp(base, pin)
                when (type) {
                    ServerType.Audiobookshelf -> {
                        val status = http.discoverStatus()
                        status.optJSONArray("authMethods").strings() + "apikey"
                    }
                    ServerType.Jellyfin -> {
                        val jelly = JellyfinProtocol(http, repository.device, android.os.Build.MODEL)
                        val info = jelly.discover()
                        if (!info.has("Version") || !info.optBoolean("StartupWizardCompleted")) {
                            throw java.io.IOException("Jellyfin setup is incomplete.")
                        }
                        listOf("local") + if (jelly.quickEnabled()) listOf("quick") else emptyList()
                    }
                    ServerType.Subsonic -> {
                        val sub = SubsonicProtocol(http, { null })
                        if (!sub.probe()) throw java.io.IOException("Subsonic is unavailable.")
                        listOf("local") + if ("apiKeyAuthentication" in sub.discoverExtensions()) listOf("apikey") else emptyList()
                    }
                }
            }
        }
    }

    LaunchedEffect(previous) { if (previous != null) discover() }
    DisposableEffect(sso) {
        val request = sso
        onDispose { request?.let { AbsOAuthCallback.clear(it.state) } }
    }
    LaunchedEffect(callback, busy, sso) {
        val code = callback ?: return@LaunchedEffect
        if (busy) return@LaunchedEffect
        AbsOAuthCallback.received.value = null
        val request = sso ?: return@LaunchedEffect
        val base = host ?: return@LaunchedEffect
        run {
            val http = AbsHttp(base, pin)
            val login = withContext(Dispatchers.IO) { absSsoFinish(http, request, request.state, code) }
            repository.add(http, login.username, "", false, previous = previous, sso = login, pin = pin)
            saved()
        }
    }

    LaunchedEffect(quick) {
        val request = quick ?: return@LaunchedEffect
        val base = host ?: return@LaunchedEffect
        try {
            for (attempt in 0 until 60) {
                kotlinx.coroutines.delay(4_000)
                val http = AbsHttp(base, pin)
                val login = withContext(Dispatchers.IO) {
                    JellyfinProtocol(http, repository.device, android.os.Build.MODEL).quickCheck(request)
                } ?: continue
                repository.addMusic(http, ServerType.Jellyfin, login.user, "", false, null, previous, pin, login)
                saved()
                return@LaunchedEffect
            }
            error = "The Quick Connect code expired."
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            error = "Quick Connect couldn’t finish. Try a new code."
        }
        quick = null
    }

    PlaitScrollSheet(dismiss, title = if (previous == null) "Add server" else "Sign in again") {
        val base = host
        PlainHttpServerNotice(address, debounce = previous == null)
        if (methods == null || base == null) {
            if (previous == null) SettingsGroup(sidePadding = 0.dp) {
                ServerType.entries.forEach { option -> row {
                    SettingsRow(option.label, icon = PlaitIcon.Check.takeIf { option == type }, onClick = if (busy) null else ({
                        type = option
                        certificate = null
                        pin = null
                    }))
                } }
            }
            PlaitTextField(address, { if (previous == null) { address = it.take(2000); pin = null; certificate = null } },
                "Server URL", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            PlaitFilledButton(onClick = ::discover, enabled = !busy) { Text(if (busy) "Connecting…" else "Continue") }
        } else {
            Text(base.toString(), style = MaterialTheme.typography.bodyMedium)
            if (quick != null) {
                Text("Enter this code in Jellyfin’s Quick Connect screen.")
                Text(quick?.code.orEmpty(), style = MaterialTheme.typography.headlineSmall)
                PlaitTonalButton(onClick = { quick = null }) { Text("Cancel Quick Connect") }
            } else AbsLoginForm(base.toString(), previous?.username.orEmpty(), methods.orEmpty(), busy, type,
                submit = { username, password, remember, apiKey, commit ->
                    run {
                        if (type.music) repository.addMusic(AbsHttp(base, pin), type, username, password, remember, apiKey, previous, pin)
                        else repository.add(AbsHttp(base, pin), username, password, remember, apiKey, previous, pin = pin)
                        if (apiKey == null) commit()
                        saved()
                    }
                },
                startSso = {
                    run {
                        val request = withContext(Dispatchers.IO) { absSsoStart(AbsHttp(base, pin)) }
                        AbsOAuthCallback.begin(request.state)
                        sso = request
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(request.browser)))
                    }
                },
                copyRedirect = { clipboard.setText(AnnotatedString(ABS_REDIRECT)) },
                startQuick = {
                    run {
                        quick = withContext(Dispatchers.IO) {
                            JellyfinProtocol(AbsHttp(base, pin), repository.device, android.os.Build.MODEL).quickStart()
                        }
                    }
                },
            )
        }
        certificate?.let { presented ->
            NoticeCard(Tone.Warning) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Check this certificate with your server admin before trusting it.")
                    Text(presented.subject)
                    Text(presented.fingerprint, style = MaterialTheme.typography.bodySmall)
                    PlaitTonalButton(onClick = {
                        pin = presented.fingerprint
                        certificate = null
                        discover()
                    }) { Text("Trust this certificate") }
                }
            }
        }
        error?.let { message -> NoticeCard(Tone.Warning) { Text(message, Modifier.padding(12.dp)) } }
    }
}

private fun AbsHttp.discoverStatus() = AbsClient(this).discover()

/** Put the Compose autofill nodes underneath a structure carrying the exact server origin. */
@Composable
private fun AbsLoginForm(domain: String, defaultUser: String, methods: List<String>, busy: Boolean, type: ServerType,
    submit: (String, String, Boolean, String?, () -> Unit) -> Unit, startSso: () -> Unit, copyRedirect: () -> Unit,
    startQuick: () -> Unit) {
    val form = rememberUpdatedState<@Composable () -> Unit> {
        val autofill = LocalAutofillManager.current
        var username by remember { mutableStateOf(defaultUser) }
        var password by remember { mutableStateOf("") }
        var apiKey by remember { mutableStateOf("") }
        var rememberPassword by remember { mutableStateOf(true) }
        var advanced by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if ("local" in methods && !advanced) {
                AbsTextField(username, { username = it }, "Username", ContentType.Username)
                AbsTextField(password, { password = it }, "Password", ContentType.Password, secret = true)
                if (type == ServerType.Subsonic) Text("Listen remembers your password to sign each Subsonic request.")
                else SettingsGroup(sidePadding = 0.dp) {
                    row { SwitchRow("Remember password", rememberPassword, { rememberPassword = it }) }
                }
            }
            if (advanced) {
                Text("API keys are made by your server admin and can be set to never expire.")
                AbsTextField(apiKey, { apiKey = it }, "API key", null, secret = true)
            }
            if (advanced || "local" in methods) {
                PlaitFilledButton(enabled = !busy && if (advanced) apiKey.isNotBlank() else username.isNotBlank() && password.isNotEmpty(),
                    onClick = {
                        submit(username.trim(), password, rememberPassword, apiKey.trim().takeIf { advanced }) { autofill?.commit() }
                    }) { Text(if (busy) "Signing in…" else "Sign in") }
            }
            if ("openid" in methods && !advanced) {
                PlaitTonalButton(onClick = startSso, enabled = !busy) { Text("Sign in with SSO") }
                SettingsRow("Redirect URI", subtitle = ABS_REDIRECT, icon = PlaitIcon.Copy, onClick = copyRedirect)
            }
            if ("quick" in methods && !advanced) PlaitTonalButton(onClick = startQuick, enabled = !busy) { Text("Quick Connect") }
            if ("apikey" in methods) PlaitTonalButton(onClick = { advanced = !advanced }, enabled = !busy) {
                Text(if (advanced) "Use account sign-in" else "Use an API key instead")
            }
        }
    }
    AndroidView(
        modifier = Modifier.fillMaxWidth(),
        factory = { ctx ->
            object : FrameLayout(ctx) {
                override fun onProvideAutofillStructure(structure: ViewStructure, flags: Int) {
                    super.onProvideAutofillStructure(structure, flags)
                    structure.setWebDomain(domain)
                }
            }.apply {
                importantForAutofill = android.view.View.IMPORTANT_FOR_AUTOFILL_YES
                addView(ComposeView(ctx).apply {
                    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
                    setContent { PlaitTheme { form.value() } }
                }, FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT))
            }
        },
    )
}

@Composable
private fun AbsTextField(value: String, onChange: (String) -> Unit, label: String, type: ContentType?, secret: Boolean = false) {
    PlaitTextField(value, { onChange(it.take(8192)) }, label,
        Modifier.semantics { if (type != null) contentType = type },
        visualTransformation = if (secret) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (secret) KeyboardType.Password else KeyboardType.Text))
}

@Composable
private fun PlainHttpServerNotice(address: String, debounce: Boolean = false) {
    key(address) {
        val show by produceState(false) {
            if (debounce) kotlinx.coroutines.delay(300)
            value = withContext(Dispatchers.IO) { needsPlainHttpWarning(address) }
        }
        if (show) NoticeCard(Tone.Warning) {
            Text("This server isn't using https. Your login travels with every song request. Use https, or connect over your home network or a VPN.",
                Modifier.padding(12.dp))
        }
    }
}

@Composable
internal fun MusicLyricsSheet(repository: ServerRepository, key: MusicKey, dismiss: () -> Unit) {
    val lyrics by produceState<String?>(null, key) {
        value = try { repository.lyrics(key) ?: "No lyrics available." }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { "Couldn’t load lyrics." }
    }
    PlaitScrollSheet(dismiss, title = "Lyrics") {
        Text(lyrics ?: "Loading lyrics…")
    }
}
