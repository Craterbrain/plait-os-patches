package app.plait.design.sample

import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import app.plait.design.*
import app.plait.design.views.PlaitViews

val PAGES: Map<String, @Composable () -> Unit> = linkedMapOf(
    "text" to { TextPage() }, "buttons" to { ButtonsPage() }, "bars" to { BarsPage() }, "lists" to { ListsPage() },
    "people" to { PeoplePage() }, "states" to { StatesPage() }, "inputs" to { InputsPage() }, "feedback" to { FeedbackPage() },
    "reach" to { ReachPage() }, "facts" to { FactsPage() }, "dialog" to { DialogPage(false) }, "dialog-remove" to { DialogPage(true) }, "menu" to { MenuPage() }, "sheet" to { SheetPage() },
    "icons-1" to { IconsPage(0) }, "icons-2" to { IconsPage(1) }, "views" to { ViewsPage() },
)

@Composable
private fun Pad(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Flow(content: @Composable () -> Unit) = FlowRow(Modifier.padding(horizontal = 16.dp),
    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun TextPage() {
    PlaitTopBar("Text", subtitle = "Every style on every surface", showAppVersion = true)
    val t = MaterialTheme.typography
    val c = MaterialTheme.colorScheme
    Pad {
        listOf("Headline small" to t.headlineSmall, "Title large" to t.titleLarge, "Title medium" to t.titleMedium, "Title small" to t.titleSmall,
            "Body large" to t.bodyLarge, "Body medium" to t.bodyMedium, "Body small" to t.bodySmall, "Label large" to t.labelLarge,
            "Label medium" to t.labelMedium).forEach { (n, s) -> Text(n, style = s, color = c.onSurface) }
        listOf("surface" to c.surface, "low" to c.surfaceContainerLow, "container" to c.surfaceContainer, "high" to c.surfaceContainerHigh,
            "highest" to c.surfaceContainerHighest).forEach { (n, s) ->
            PlaitCard(Modifier.fillMaxWidth(), color = s) {
                Column(Modifier.padding(12.dp)) {
                    Text("Main text on $n", style = t.bodyLarge, color = c.onSurface)
                    Text("Second line on $n", style = t.bodyMedium, color = c.onSurfaceVariant)
                    Text("Accent on $n", style = t.labelLarge, color = c.primary)
                    Text("Error on $n", style = t.labelMedium, color = c.error)
                }
            }
        }
    }
}

@Composable
private fun ButtonsPage() {
    PlaitTopBar("Buttons")
    SectionLabel("Buttons")
    Flow {
        PlaitButton("Apply", {}, kind = ButtonKind.Primary); PlaitButton("Turn off", {}); PlaitButton("Cancel", {}, kind = ButtonKind.Text)
        PlaitFilledButton({}) { Text("Filled") }; PlaitTonalButton({}) { Text("Tonal") }
    }
    SectionLabel("Disabled")
    Flow {
        PlaitButton("off: apply", {}, kind = ButtonKind.Primary, enabled = false); PlaitButton("off: turn off", {}, enabled = false)
        PlaitButton("off: cancel", {}, kind = ButtonKind.Text, enabled = false)
    }
    SectionLabel("Text buttons")
    Flow { PlaitTextButton("Open page", {}); PlaitTextButton("Forget page", {}, destructive = true) }
    SectionLabel("Segments")
    Pad { PlaitSegmented(listOf("Denied", "Restricted", "Permissive"), 1, {}) }
    SectionLabel("Chips")
    Flow {
        PlaitFilterChip("Selected", true, {}); PlaitFilterChip("Not selected", false, {}); PlaitActionChip("Action chip", {})
    }
    SectionLabel("Chips on a card")
    Pad { PlaitCard(Modifier.fillMaxWidth()) { Row(Modifier.padding(12.dp)) {
        PlaitFilterChip("Chosen", true, {}); PlaitFilterChip("Not chosen", false, {}); PlaitActionChip("Act", {}) } } }
    SectionLabel("Floating buttons")
    Flow {
        PlaitFab(PlaitIcon.Dialpad, {}, contentDescription = "Dial"); PlaitFab(PlaitIcon.Add, {}, text = "New contact")
        PlaitFab(PlaitIcon.Delete, {}, text = "Delete (3)", destructive = true)
    }
    SectionLabel("Tiles")
    Flow {
        TonalTile(PlaitIcon.Wifi); TonalTile(PlaitIcon.Call, size = 56.dp)
        PlaitActionTile(PlaitIcon.Edit, "Edit", {}); PlaitActionTile(PlaitIcon.Check, "Apply", {}, main = true)
        PlaitActionTile(PlaitIcon.Play, "Play", {}, main = true, size = 72.dp); PlaitIconButton(PlaitIcon.Close, "Remove", {})
    }
    SectionLabel("Tiles with labels")
    Flow {
        PlaitLabelTile("Queue", PlaitIcon.QueueMusic, {}); PlaitLabelTile("Sleep", PlaitIcon.Bedtime, {}, active = true)
        PlaitLabelTile("Mark as played", PlaitIcon.Check, {}, width = 40.dp, height = 40.dp)
    }
}

@Composable
private fun BarsPage() {
    PlaitTopBar("Bars", subtitle = "Top bar with actions", showAppVersion = true, actions = { PlaitActionTile(PlaitIcon.Settings, "Settings", {}) })
    SectionLabel("Sections, with badges")
    PlaitNavigationBar {
        PlaitNavItem(true, {}, PlaitIcon.Home, "Home"); PlaitNavItem(false, {}, PlaitIcon.Record, "Recordings")
        PlaitNavItem(false, {}, PlaitIcon.Contacts, "Contacts"); PlaitNavItem(false, {}, PlaitIcon.Voicemail, "Voicemail", badge = 4)
        PlaitNavItem(false, {}, PlaitIcon.Search, "Search")
    }
    SectionLabel("Badge on the selected section")
    PlaitNavigationBar {
        PlaitNavItem(true, {}, PlaitIcon.Voicemail, "Voicemail", badge = 12); PlaitNavItem(false, {}, PlaitIcon.Message, "Messages", badge = 120)
    }
    SectionLabel("Badges")
    Flow { PlaitBadge(1); PlaitBadge(27); PlaitBadge(300) }
    SectionLabel("Action strip")
    PlaitBottomStrip { Text("Strip text", Modifier.weight(1f)); PlaitTonalButton({}) { Text("Strip off") } }
    SectionLabel("Actions")
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        PlaitActionTile(PlaitIcon.Close, "Cancel", {}); PlaitActionTile(PlaitIcon.Share, "Share", {}); PlaitActionTile(PlaitIcon.Check, "Apply", {}, main = true)
    }
}

@Composable
private fun ReachPage() {
    PlaitSectionTitle("Music", "Sample") { PlaitActionTile(PlaitIcon.Settings, "Settings", {}) }
    PlaitChipStrip(40.dp, trailing = { PlaitStripIcon(PlaitIcon.Sort, "Sort", {}) }) {
        PlaitStripNewChip {}; PlaitStripChip("Songs", true, {}); PlaitStripChip("Albums", false, {})
    }
    SectionLabel("Rows of a lazy list")
    Pad { Column {
        PlaitGroupedRow(0, 2) { ListRow("First song", subtitle = "Artist one", lead = { TonalTile(PlaitIcon.Music) }) }
        PlaitGroupedRow(1, 2, selected = true) { ListRow("Playing song", subtitle = "Artist two", lead = { TonalTile(PlaitIcon.Play) }, emphasized = true, meta = "3:04") }
        PlaitGroupedRow(2, 2) { ListRow("Last song", subtitle = "Artist three", lead = { TonalTile(PlaitIcon.Music) }) }
    } }
    SectionLabel("Page actions")
    PlaitPageBar(actions = {
        PlaitLabelTile("Notes", PlaitIcon.Info, {}, width = 40.dp, height = 40.dp); PlaitLabelTile("Download", PlaitIcon.Download, {}, width = 40.dp, height = 40.dp)
    }) { PlaitFab(PlaitIcon.Play, "Play", {}, {}, "Queue options") }
}

@Composable
private fun ListsPage() {
    PlaitTopBar("Lists")
    SectionLabel("Settings")
    SettingsGroup {
        row { SettingsRow("Clock position", icon = PlaitIcon.Clock, subtitle = "Left", onClick = {}) }
        row { SwitchRow("Switch on", true, {}, icon = PlaitIcon.Timer) }
        row { SwitchRow("Switch off", false, {}, icon = PlaitIcon.LockOpen, subtitle = "Second line") }
        row { SettingsRow("Reset", icon = PlaitIcon.Restart, value = "Stock", onClick = {}) }
    }
    SectionLabel("Choices")
    SettingsGroup {
        row { SettingsRow("Checked", trailing = { PlaitCheckbox(true, {}) }) }
        row { SettingsRow("Unchecked", trailing = { PlaitCheckbox(false, {}) }) }
        row { SettingsRow("Radio on", trailing = { PlaitRadioButton(true, {}) }) }
        row { SettingsRow("Radio off", trailing = { PlaitRadioButton(false, {}) }) }
    }
    SectionLabel("Choice rows")
    Pad {
        PlaitChoiceRow("Ticked row", true, {}); PlaitChoiceRow("Unticked row", false, {}, subtitle = "Choice second line")
        PlaitChoiceRow("Picked row", true, {}, radio = true); PlaitDivider(); PlaitChoiceRow("Unpicked row", false, {}, radio = true)
    }
    SectionLabel("List rows")
    SettingsGroup {
        row { ListRow("Unread conversation", subtitle = "New message", lead = { PlaitAvatar("Alex") }, meta = "9:02", emphasized = true, onClick = {}) }
        row { ListRow("Read conversation", subtitle = "Old message", lead = { PlaitAvatar("Sam") }, meta = "Yesterday", onClick = {}) }
    }
}

@Composable
private fun PeoplePage() {
    PlaitTopBar("People")
    val names = listOf("Alex", "Bo", "Cleo", "Dana", "Eli", "Fran").distinctBy { avatarTone(it) }
    Pad { names.forEach { n -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { PlaitAvatar(n); PlaitAvatar(n, size = 64.dp) } } }
    SectionLabel("On a card")
    SettingsGroup {
        names.forEach { n -> row { ListRow("Person $n", subtitle = "Mobile", lead = { PlaitAvatar(n) }) } }
        row { ListRow("Unknown number", subtitle = "Tennessee", lead = { PlaitAvatar("") }) }
    }
}

@Composable
private fun FactsPage() {
    PlaitAppBar("Device page", onBack = {})
    Pad {
        PlaitTextCard("A card of facts") { PlaitFact("IP address", "192.0.2.7"); PlaitFact("Vendor", "Example Corp"); PlaitFact("Serial", "00:11:22:33", small = true) }
    }
    SectionLabel("Rows, one gone")
    Pad { Column {
        PlaitGroupedRow(0, 1) { ListRow("Here now", lead = { TonalTile(PlaitIcon.Wifi) }) }
        PlaitGroupedRow(1, 1) { ListRow("Gone device", lead = { TonalTile(PlaitIcon.Bluetooth, active = false) }) }
    } }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StatesPage() {
    PlaitTopBar("States")
    SectionLabel("State chips")
    Flow { Tone.entries.forEach { StateChip("$it", it) } }
    SectionLabel("State chips on a card")
    Pad { PlaitCard(Modifier.fillMaxWidth()) { FlowRow(Modifier.padding(12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) { Tone.entries.forEach { StateChip("on $it", it) } } } }
    SectionLabel("Notices")
    Pad { Tone.entries.forEach { tone ->
        NoticeCard(tone, Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text("$tone notice", style = MaterialTheme.typography.titleMedium)
                Text("What happened, for $tone", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    } }
}

@Composable
private fun InputsPage() {
    PlaitTopBar("Inputs")
    var q by remember { mutableStateOf("") }
    Pad {
        PlaitSearchField(q, { q = it }, "Search people"); PlaitSearchField("Typed query", {}, "Search")
        PlaitTextField("", {}, "Empty field"); PlaitTextField("Typed text", {}, "Filled field", help = "Help under a field")
        PlaitTextField("Wrong", {}, "Error field", error = "What is wrong"); PlaitTextField("off: text", {}, "off: field", enabled = false)
        PlaitSlider(0.4f, {}); PlaitSlider(0.4f, {}, enabled = false)
    }
}

@Composable
private fun FeedbackPage() {
    PlaitTopBar("Feedback")
    Pad {
        PlaitProgressBar(0.4f); PlaitSpinner(); PlaitSpinner(size = 24.dp); PlaitProgressRing(0.6f, PlaitIcon.Hourglass, size = 96.dp)
        PlaitSnackbar("Message archived", "Undo")
        PlaitEmptyState(PlaitIcon.Voicemail, "No voicemail", text = "New messages show up here.", action = "Call voicemail")
    }
}

@Composable
private fun DialogPage(destructive: Boolean) {
    PlaitTopBar("Behind the dialog")
    PlaitDialog(if (destructive) "Remove this recording?" else "Switch mobile data?", if (destructive) "Remove" else "Switch", {}, {}, destructive = destructive) {
        Text("What will happen, in a sentence.")
        if (!destructive) PlaitTextField("Typed text", {}, "Field in a dialog")
    }
}

@Composable
private fun MenuPage() {
    PlaitTopBar("Menu")
    Box(Modifier.padding(24.dp).size(1.dp)) {
        PlaitMenu(true, {}) {
            PlaitMenuItem("Rename", {}, PlaitIcon.Rename); PlaitMenuItem("No icon", {})
            PlaitMenuItem("off: disabled", {}, PlaitIcon.Share, enabled = false); PlaitMenuItem("Delete", {}, PlaitIcon.Delete, destructive = true)
        }
    }
}

@Composable
private fun SheetPage() {
    PlaitTopBar("Behind the sheet")
    PlaitSheet({}, title = "Sheet title") {
        SettingsGroup(sidePadding = 0.dp) {
            row { SettingsRow("Later today", icon = PlaitIcon.Clock, subtitle = "6:00 PM", onClick = {}) }
            row { SwitchRow("Switch in a sheet", false, {}, icon = PlaitIcon.Bedtime) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlaitFilterChip("Sheet chip on", true, {}); PlaitFilterChip("Sheet chip off", false, {}); PlaitActionChip("Sheet action", {})
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { PlaitFilledButton({}) { Text("Save") }; PlaitTonalButton({}) { Text("Discard") } }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IconsPage(half: Int) {
    val all = remember { app.plait.design.R.drawable::class.java.fields.filter { it.name.startsWith("ps_") }.sortedBy { it.name }.map { it.getInt(null) } }
    val shown = if (half == 0) all.take((all.size + 1) / 2) else all.drop((all.size + 1) / 2)
    PlaitTopBar("Icons ${half + 1}", subtitle = "${shown.size} of ${all.size}")
    FlowRow(Modifier.padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 9) {
        shown.forEach { TonalTile(it) }
    }
}

/** The Android-views half of the library, as the AOSP forks would use it. */
@Composable
private fun ViewsPage() {
    PlaitTopBar("Views", subtitle = "For the apps not built on Compose")
    AndroidView(modifier = Modifier.fillMaxWidth(), factory = { ctx ->
        fun dp(v: Int) = PlaitViews.dp(ctx, v)
        fun line(vararg v: android.view.View) = LinearLayout(ctx).apply {
            setPadding(0, dp(6), 0, dp(6)); gravity = android.view.Gravity.CENTER_VERTICAL
            v.forEach { addView(it); (it.layoutParams as ViewGroup.MarginLayoutParams).marginEnd = dp(8) }
        }
        LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            val inner = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, dp(12), dp(12))
                addView(PlaitViews.searchField(ctx, "View search", PlaitIcon.Search), LinearLayout.LayoutParams(-1, -2))
                addView(PlaitViews.sectionLabel(ctx, "View section"))
                addView(PlaitViews.group(ctx,
                    PlaitViews.row(ctx, PlaitViews.avatar(ctx, "Alex", "Alex"), "View person", "Mobile", null, {}),
                    PlaitViews.row(ctx, PlaitViews.avatar(ctx, "Bo", "Bo"), "View person two", "Work", null, {}),
                    PlaitViews.row(ctx, PlaitViews.avatar(ctx, "Cleo", "Cleo"), "View person three", "Home", null, {}),
                    PlaitViews.row(ctx, PlaitViews.tonalTile(ctx, PlaitIcon.Timer), "View switch on", null, PlaitViews.toggle(ctx, true), {}),
                    PlaitViews.row(ctx, PlaitViews.tonalTile(ctx, PlaitIcon.Lock), "View switch off", "Second line", PlaitViews.toggle(ctx, false), {})))
                addView(line(PlaitViews.button(ctx, "View apply", PlaitViews.ButtonKind.PRIMARY, {}), PlaitViews.button(ctx, "View tonal", PlaitViews.ButtonKind.TONAL, {}),
                    PlaitViews.button(ctx, "View text", PlaitViews.ButtonKind.TEXT, {})))
                addView(line(PlaitViews.filterChip(ctx, "View chip on", true, {}), PlaitViews.filterChip(ctx, "View chip off", false, {})))
                addView(line(*PlaitViews.Tone.entries.map { PlaitViews.stateChip(ctx, "v${it.ordinal} state", it) }.toTypedArray()))
                addView(line(PlaitViews.fab(ctx, PlaitIcon.Dialpad, "View dial", {}), PlaitViews.actionTile(ctx, PlaitIcon.Edit, "View edit", false, {}),
                    PlaitViews.actionTile(ctx, PlaitIcon.Check, "View apply tile", true, {}), PlaitViews.badge(ctx, 4), PlaitViews.badge(ctx, 120)))
            }
            addView(inner)
            addView(PlaitViews.bar(ctx).apply {
                addView(PlaitViews.navItem(ctx, PlaitIcon.Home, "V Home", true, 0, {}))
                addView(PlaitViews.navItem(ctx, PlaitIcon.Contacts, "V Contacts", false, 0, {}))
                addView(PlaitViews.navItem(ctx, PlaitIcon.Voicemail, "V Voicemail", false, 4, {}))
            }, LinearLayout.LayoutParams(-1, -2))
        }
    })
    Spacer(Modifier.height(8.dp))
}
