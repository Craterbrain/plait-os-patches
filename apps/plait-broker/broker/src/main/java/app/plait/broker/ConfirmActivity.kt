package app.plait.broker

import android.content.pm.ApplicationInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.core.content.IntentCompat
import app.plait.broker.server.CapGroups
import app.plait.design.PlaitCard
import app.plait.design.PlaitDialog
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitSwitch
import app.plait.design.PlaitTextButton
import moe.shizuku.server.IShizukuService
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuApiConstants

/** Asks the user whether an app may use the broker, and in which mode. Shown over whatever is on screen. */
class ConfirmActivity : ComponentActivity() {

    private var replied = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No other app's overlay may cover this decision (tapjacking)
        window.setHideOverlayWindows(true)
        val uid = intent.getIntExtra("uid", -1)
        val pid = intent.getIntExtra("pid", -1)
        val requestCode = intent.getIntExtra("requestCode", -1)
        val ai = IntentCompat.getParcelableExtra(intent, "applicationInfo", ApplicationInfo::class.java)
        if (uid < 0 || ai == null) {
            finish()
            return
        }
        val pm = packageManager
        val label = ai.loadLabel(pm).toString()
        val icon = runCatching { ai.loadIcon(pm).toBitmap(96, 96).asImageBitmap() }.getOrNull()
        val declared = declaredBy(pm, ai.packageName)

        setContent {
            BrokerTheme {
                if (declared.isNotEmpty()) {
                    DeclaredReview(label, ai.packageName, icon, declared,
                        onAuthorize = { chosen -> reply(uid, pid, requestCode, true, "restricted", chosen) },
                        onDeny = { reply(uid, pid, requestCode, false, "denied") })
                    return@BrokerTheme
                }
                var confirmPermissive by remember { mutableStateOf(false) }
                if (!confirmPermissive) {
                    PlaitDialog(
                        title = "Allow $label?",
                        onDismissRequest = { reply(uid, pid, requestCode, false, "denied") },
                        icon = { icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(48.dp)) } },
                        confirmButton = {
                            Column {
                                PlaitTextButton("Allow (restricted)", { reply(uid, pid, requestCode, true, "restricted") })
                                PlaitTextButton("Permissive…", { confirmPermissive = true })
                            }
                        },
                        dismissButton = { PlaitTextButton("Deny", { reply(uid, pid, requestCode, false, "denied") }) },
                    ) {
                            Column(Modifier.verticalScroll(rememberScrollState())) {
                                Text(ai.packageName, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "\nRestricted: it may only run the commands you approve (for example reading the LAN neighbor table). Anything else is refused and listed for you.\n\n" +
                                        "Permissive: everything works while the broker records what the app uses. Switch items off later, then set the app to Restricted."
                                )
                            }
                    }
                } else {
                    PlaitDialog(
                        title = "Let $label do anything, and record it?",
                        confirm = "Allow permissive",
                        onConfirm = { reply(uid, pid, requestCode, true, "permissive") },
                        onDismiss = { confirmPermissive = false },
                        dismiss = "Back",
                    ) { Text("The app will be able to run any shell command and make system calls as the shell user until you restrict it. Only for apps you trust.") }
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    /**
     * For an app that declares what it uses (never Permissive): a short question, then the full list with a switch per
     * item, all on, and Authorize only at the end of the list, after everything it asks for has been seen.
     */
    @Composable
    private fun DeclaredReview(
        label: String,
        pkg: String,
        icon: ImageBitmap?,
        declared: List<Declared>,
        onAuthorize: (List<Declared>) -> Unit,
        onDeny: () -> Unit
    ) {
        var reviewing by remember { mutableStateOf(false) }
        var off by remember { mutableStateOf(setOf<Int>()) }
        if (!reviewing) {
            PlaitDialog(
                title = "Allow $label?",
                onDismissRequest = onDeny,
                icon = { icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(48.dp)) } },
                confirmButton = { PlaitTextButton("View", { reviewing = true }) },
                dismissButton = { PlaitTextButton("Deny", onDeny) },
            ) {
                Text(
                    "$pkg\n\n$label declares ${declared.size} things it will use through Broker. View them, switch off " +
                        "any you do not want, then authorize. Anything else it tries is refused and listed for you."
                )
            }
            return
        }
        BackHandler { reviewing = false }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            LazyColumn(
                Modifier.fillMaxSize().systemBarsPadding(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(bottom = 8.dp)) {
                        icon?.let { Image(it, contentDescription = null, modifier = Modifier.size(48.dp)) }
                        Spacer(Modifier.width(16.dp))
                        Column {
                            Text(label, style = MaterialTheme.typography.titleLarge)
                            Text(pkg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text(
                        "What $label will use. Switch off anything you do not want it to have.",
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                itemsIndexed(declared) { i, d ->
                    val on = i !in off
                    PlaitCard {
                        Row(
                            Modifier.fillMaxWidth().clickable { off = if (on) off + i else off - i }
                                .padding(start = 20.dp, end = 16.dp, top = 14.dp, bottom = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                if (d.type == "ask") Text(CapGroups.title("ask", d.key), style = MaterialTheme.typography.titleMedium)
                                else Text(d.key, style = MaterialTheme.typography.bodyLarge, fontFamily = FontFamily.Monospace, fontSize = 14.sp)
                                Text(
                                    d.reason.ifEmpty { "No reason given" },
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            PlaitSwitch(on, { off = if (it) off - i else off + i })
                        }
                    }
                }
                item {
                    val chosen = declared.filterIndexed { i, _ -> i !in off }
                    Column(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "${chosen.size} of ${declared.size} switched on. You can change these later on $label's page in Broker.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.size(12.dp))
                        PlaitFilledButton(onClick = { onAuthorize(chosen) }, modifier = Modifier.fillMaxWidth()) { Text("Authorize") }
                        PlaitTextButton("Deny", onDeny)
                    }
                }
            }
        }
    }

    private fun reply(uid: Int, pid: Int, requestCode: Int, allowed: Boolean, mode: String, declared: List<Declared> = emptyList()) {
        if (replied) return
        replied = true
        try {
            val data = Bundle().apply {
                putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_ALLOWED, allowed)
                putBoolean(ShizukuApiConstants.REQUEST_PERMISSION_REPLY_IS_ONETIME, false)
                putString("permissionToken", intent.getStringExtra("permissionToken"))
                putString("plait:mode", mode)
                if (allowed) putStringArray("plait:declared", declared.map { it.type + "\n" + it.key }.toTypedArray())
            }
            IShizukuService.Stub.asInterface(Shizuku.getBinder()).dispatchPermissionConfirmationResult(uid, pid, requestCode, data)
        } catch (e: Exception) {
            android.util.Log.w("PlaitBroker", "could not send consent result", e)
        }
        finish()
    }
}
