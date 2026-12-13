package app.plait.calendar

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.plait.calendar.CalendarAccounts.Provider
import app.plait.design.*
import app.plait.design.ButtonKind
import app.plait.design.NoticeCard
import app.plait.design.PlaitButton
import app.plait.design.PlaitFilledButton
import app.plait.design.PlaitIcon
import app.plait.design.PlaitSheet
import app.plait.design.PlaitTextField
import app.plait.design.SettingsGroup
import app.plait.design.SettingsRow
import app.plait.design.Tone

/**
 * Adding a calendar account in one place: the common providers go straight to DAVx⁵ (PlaitOS's CalDAV sync) with the
 * server filled in, so only signing in is left; Nextcloud and "Other" ask for the one thing DAVx⁵ needs first.
 * An account already on the phone goes through Android's picker; other account types through Android's Add account.
 */
@Composable
fun AddAccountSheet(
    onDismiss: () -> Unit,
    chooseExisting: () -> Unit,
    addOtherType: () -> Unit,
    fail: (String) -> Unit,
) {
    val context = LocalContext.current
    val davx5 = remember { CalendarAccounts.davx5Installed(context) }
    var asking by remember { mutableStateOf<Provider?>(null) }

    fun open(provider: Provider, input: String = "") {
        try {
            context.startActivity(CalendarAccounts.davx5Login(provider, input))
            onDismiss()
        } catch (_: ActivityNotFoundException) {
            fail("DAVx⁵ couldn't be opened.")
        } catch (_: SecurityException) {
            fail("DAVx⁵ couldn't be opened.")
        }
    }

    PlaitSheet(onDismiss, title = asking?.let { "Add ${it.title}" } ?: "Add a calendar account") {
        val provider = asking
        if (provider != null) {
            AskForAddress(provider, onBack = { asking = null }) { open(provider, it) }
            return@PlaitSheet
        }
        if (davx5) {
            Text(
                "Your calendars sync through DAVx⁵, built into PlaitOS. Pick where they live: DAVx⁵ opens with the server " +
                    "filled in, you sign in, and tick the calendars to show. They appear here after the first sync.",
                Modifier.padding(horizontal = 4.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SettingsGroup(sidePadding = 0.dp) {
                Provider.entries.forEach { p ->
                    row {
                        SettingsRow(p.title, subtitle = p.hint, icon = PlaitIcon.Calendar, onClick = {
                            if (p == Provider.Nextcloud || p == Provider.Other) asking = p else open(p)
                        })
                    }
                }
            }
        } else {
            NoticeCard(Tone.Warning, Modifier.fillMaxWidth()) {
                Text(
                    "DAVx⁵ isn't installed, so Google, iCloud, Nextcloud and other CalDAV calendars can't sync. It's " +
                        "part of PlaitOS builds after 2026-11-28; on this phone, install it from F-Droid.",
                    Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        SettingsGroup(sidePadding = 0.dp) {
            row {
                SettingsRow("Account already on this phone", subtitle = "Turn calendar sync on for it",
                    icon = PlaitIcon.Person, onClick = { onDismiss(); chooseExisting() })
            }
            row {
                SettingsRow("Other account types", subtitle = "Exchange and others, through Android's Add account",
                    icon = PlaitIcon.Add, onClick = { onDismiss(); addOtherType() })
            }
        }
    }
}

@Composable
private fun AskForAddress(provider: Provider, onBack: () -> Unit, go: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    val nextcloud = provider == Provider.Nextcloud
    val ok = text.isNotBlank() && !text.contains(' ')
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            if (nextcloud) "Your Nextcloud server's address. DAVx⁵ then opens the sign-in page in the browser."
            else "Your email address (DAVx⁵ finds the server), or your CalDAV server's address.",
            Modifier.padding(horizontal = 4.dp),
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PlaitTextField(
            text, { text = it }, if (nextcloud) "Server, e.g. cloud.example.com" else "Email or server address",
            keyboardOptions = KeyboardOptions(
                keyboardType = if (nextcloud) KeyboardType.Uri else KeyboardType.Email, imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions(onGo = { if (ok) go(text) }),
        )
        PlaitFilledButton(onClick = { go(text) }, enabled = ok, modifier = Modifier.fillMaxWidth()) { Text("Continue in DAVx⁵") }
        PlaitButton("Back", onClick = onBack, kind = ButtonKind.Text)
    }
}

/** Opens [intent], or reports [failure]. */
fun Context.tryStart(intent: Intent, failure: () -> Unit) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        failure()
    } catch (_: SecurityException) {
        failure()
    }
}
