# plait-design

PlaitOS's shared look ("Graphite, refined") as an Android library, so every PlaitOS app follows the same system without
each one re-deciding it. Mocks and the reasoning are in `plait-os/mocks/graphite-refined`. Broker, Shield, Scan and
Backup are built with it; this document describes what they actually do, so a new app can copy it.

## Principles
- **Within thumb reach.** Whatever you use every day sits in the bottom of the screen, where the thumb rests: the
  bottom bar, a FAB, controls just above the bar, and sheets that open from the bottom with their confirm button at
  the bottom. The top bar carries the title, back, and actions used rarely (Settings, an overflow for occasional
  things). A search field, filter chips, a primary button or an item's actions that people use daily must not live only
  at the top. Check landscape too.
- **Colours are roles.** The theme uses the system's wallpaper colours (Material You). Ask for
  `MaterialTheme.colorScheme.surfaceContainer`, never a hex value. A wallpaper with too little colour falls back to the
  Graphite blue (the ROM patches that; this library carries the same scheme for previews and for a system without dynamic colour).
- **Tone, not outlines.** Depth is `surface < surfaceContainer < ...High < ...Highest`: no borders, no shadows. A hairline
  only separates rows inside a group.
- **One accent.** `primary` is solid on the one action and on what is switched on; a selection is a tint of it, never a
  second solid colour.
- **Tonal icons.** Every system icon sits on a `TonalTile` (`primaryContainer` / `onPrimaryContainer`). Colour beyond that
  means a state.
- **Floors.** Text is at least 12 sp, touch targets at least 48 dp.
- **Layout is the app's.** This library styles; it does not decide what an app's screens contain. Restyling an app changes
  its components, not its layout.

## Theme
`PlaitTheme { … }` sets colours, type and shapes; dark or light follows the system. `PlaitTheme(dynamicColor = false)`
uses the Graphite-blue fallback scheme (previews).

**State colours.** Material 3 only has `error`. Success and warning come from `PlaitTheme.extras` (`success`,
`successContainer`, `warning`, `warningContainer`), fixed per mode and readable on any surface. Prefer the components
that use them (`StateChip`, `NoticeCard`) over reading them directly.

**Shapes** (`PlaitShapes`): modest corners. Nothing is a pill except chips and switches.

| Role | Radius | Used by |
|---|---|---|
| `extraSmall` / `small` | 6 / 8 dp | small elements |
| `medium` | 10 dp | buttons and controls |
| `large` | 14 dp | cards and groups |
| `extraLarge` | 28 dp | sheets |
| (fixed) | 12 dp | `TonalTile` |

**Type** (`PlaitTypography`): the system font, nothing bundled. Titles are semibold, body regular, and nothing is
smaller than 12 sp (Material's own scale goes down to 11).

| Style | Size | Use |
|---|---|---|
| `headlineSmall` | 24 sp semibold | screen title (`PlaitTopBar`, `PlaitAppTitle`) |
| `titleLarge` / `titleMedium` / `titleSmall` | 22 / 16 / 14 sp semibold | a card's title (`titleMedium` is the usual one) |
| `bodyLarge` / `bodyMedium` | 16 / 14 sp | row titles / second lines and values |
| `bodySmall` | 13 sp | explanations under a section label or a card title |
| `labelLarge` / `labelMedium` | 14 / 12 sp medium | buttons, chips, section labels / version, state chips |
| `PlaitDisplay` | 56 sp light | big numerals only (launcher clock, Boost & EQ's gain) |

## Screens
How the apps lay out a screen. Follow it unless the app's layout already says otherwise.

**Frame.** A `Scaffold` with a top bar, and a bottom `NavigationBar` only when the app has top-level sections (Broker:
Apps / Activity; Scan). The content is a `LazyColumn` with `contentPadding = PaddingValues(12.dp)` and
`verticalArrangement = Arrangement.spacedBy(8.dp)` between items.

**App header.**
- On the root screen of every Plait app, show the installed version name inline after the app name in muted label text.
  Use `PlaitAppTitle("App name")` inside a Material top bar, or set `showAppVersion = true` on `PlaitTopBar`.
- Put the Settings gear at the top right of the app bar. Use `PlaitIcon.Settings` with the accessible label "Settings".
  The gear opens the app's settings. Keep Settings out of the bottom navigation.
- A screen below the root shows its own name (no version) and a back arrow on the left (`PlaitIcon.Back`, label "Back").

**Sections.** A `SectionLabel("Blocklists")` over each group. When a section needs explaining, one or two short sentences
follow in `bodySmall`, `onSurfaceVariant`, inset `8.dp` horizontally to line up with the label.

**Cards.** Content goes in `PlaitCard`, with `16.dp` padding inside (`20.dp` for a status card) and `4.dp`–`8.dp`
between the lines in it. A card that is a choice or a toggle is tappable as a whole (`onClick`), with its `PlaitSwitch`
or selection state on the right. Where an app has one overall state, a status card leads the root screen (Shield:
Broker connected, DNS provider, blocklist size, VPN).

**States and notices.** A short state is a `StateChip(text, Tone)`: Permissive, Restricted, Denied, Protected. Something
the person must read (a problem, a warning, good news) is a `NoticeCard(tone)`: `Danger` for failures, `Warning` for
risks, `Success` for done, `Accent` for information. Both tint the surface; neither uses a solid state colour.

**Actions.** One `PlaitFilledButton` per screen, for its main action. Every other action is a `PlaitTonalButton`. A
row of buttons uses `spacedBy(12.dp)`. Small inline actions are `PlaitActionChip`s, and choices among a few options are
a row of `PlaitFilterChip`s (selected = an accent tint).

**Dialogs.** A Material `AlertDialog` for confirmations, with `TextButton`s for its confirm and dismiss actions. Say
what will happen in the confirm button's label ("Remove", not "OK").

**Lists.** Every list is one `SettingsGroup`: `SettingsRow` / `SwitchRow` for settings, `ListRow` for everything else
(apps, devices, people, conversations), with a tonal tile, a `PlaitAvatar` or an app icon on the left and hairlines
between rows. A searchable list opens with a `PlaitSearchField` under the header. People are always `PlaitAvatar`s.

**Words.** Sentence case for titles, labels and buttons ("Apply blocklists"). Explanations are short and plain, and
say what happens rather than how it works.

**Section lists within thumb reach.** This is the layout for an app's top-level lists (for example Listen's Music,
Books, Podcasts and Playlists). The mock is `mocks/thumb-reach/index.html`, option B2.

| Part | Spec |
|---|---|
| Top | Title row 56 dp: `PlaitAppTitle` (or the section name plus a muted app name and version) and the Settings tile at the right. Under it is a 40 dp row of `PlaitFilterChip`s (32 dp visible, 48 dp touch via `minimumInteractiveComponentSize`), 12 dp side padding, 8 dp gaps, scrolling sideways. Actions that used to sit in the top area go **into this row**: creation (Subscribe, Import, New playlist…) becomes one **New** chip that opens a sheet, and sorting or filter options become a trailing chip with the sort icon. |
| Bottom | Mini player 64 dp (40 dp art, title and subtitle, 40 dp play tile), then the bottom bar 80 dp. The bar has the sections plus a **Search** item (`PlaitIcon.Search`, label "Search") as the last item. |
| Scrolling down | The chip row collapses 40 → 0. The bottom gives up the **same 40**: the bar's labels hide (80 → 56), and the mini player compacts 64 → 48 (32 dp art, title only, 40 dp play tile, still a 48 dp touch row). The title row and the mini player **never hide**. **With no mini player** (nothing playing), the bottom can't give up 40, so neither edge collapses: equal or nothing. |
| Quick-return | The collapse follows scroll *direction*, 1:1 in pixels (like `enterAlwaysScrollBehavior`): scrolling up by any amount, anywhere in the list, starts bringing it back. It is always expanded at the top of the list. When a scroll or fling ends part-way, it settles to the nearer end in 150 ms. Top and bottom always move together by the same pixel amount. |
| Search | Tapping Search opens a full-screen search. Results scroll above. The query field is docked at the bottom above the keyboard (`imePadding`), in a `surfaceContainerLow` strip: a 40 dp close tile at the start, then a 48 dp `PlaitSearchField`, then (when there are no source or token chips to show) the Filter-options chip. A lone control never gets a row of its own at the top: it goes in the dock. Scrolling the results hides the keyboard, so they get the full height. |
| Search results | One `SectionLabel` + `SettingsGroup` per category. **The tab you came from comes first**, labelled "<Tab> · from this tab". The other categories follow, ordered by their best result's match score. Each shows at most 4 rows (`ListRow`). If there are more, the last row of the group is a text action, "See more <category> (<n>)", in `primary` `labelLarge`. That opens the category alone (back arrow, title "<Category> · “<query>”"), same query. Empty categories are left out. |

**Player and detail screens within thumb reach.** Now Playing, and a single item's page (an episode, a book).

| Part | Spec |
|---|---|
| Top | Only the back tile, the title and ⋮ (rare actions: details, save to file, share). |
| Now Playing | Art, then title and subtitle, then the progress bar, then the transport controls. Then **one action row, 56 dp**: 44×36 dp tonal tiles (48 dp touch column), a 4 dp gap, and a 12 sp label on its natural 16 dp line, spread evenly. In order: Queue, Chapters (only when the item has chapters), Rate (music only), Sleep, Speed. That's it: nothing else in the top bar. The controls are anchored to the bottom (thumb reach). The art is as wide as the screen allows (up to 440 dp) and **centred in the space above the controls**, never pinned to the top with a dead band under it (`Arrangement.SpaceBetween` is wrong here). |
| Item page | The main action is the `PlaitFab` at the bottom right, above the mini player (long-press opens the queue sheet). The item's other daily actions (Notes, Download / Remove download, Mark as played) are 40 dp tonal tiles with labels, **in the FAB's row**, to the left of it, so they add no height. Rare actions stay in the top ⋮. |

**Checking a screen.** Plait screens are checked against these numbers on the real display, not by eye.
- **The target display:** the reference phone (Pixel 8 Pro, PlaitOS) runs at **1008 × 2244 px, 360 dpi**, so **2.25 px per dp**, **448 × 997 dp**. Design and preview at 448 × 997 dp (`@Preview(widthDp = 448, heightDp = 997)`) and landscape 997 × 448. Height is the scarce side: the top and bottom chrome of a list must leave about 700 dp for content in portrait. A screenshot's pixels divide by 2.25.
- **Measurable layouts:** tag the parts a spec names (`Modifier.testTag`, with `testTagsAsResourceId = true` at the root). Then `adb shell uiautomator dump` gives their bounds, and a script compares them with the spec (±2 dp), expanded and scrolled, portrait and landscape, keyboard up and down.
- **No phone at hand:** an emulator with the same display stands in (an AVD at 1008 × 2244, density 360). For apps that can't run there, a Robolectric/Roborazzi renderer draws the real views to PNGs, dark and light (`plait-os/scripts/render-files.sh` is the example).
- **Text gets its natural line.** Never shrink a line height or clamp a text box to hit a container height. Grow the container (a 12 sp label takes a 16 dp line). Clipped descenders or labels touching their tile are a failure.
- **Every state, both themes:** empty, loading, error, long text, large font scale, dark and light. Colours are roles: check that secondary text stays readable on each surface in both themes.

**Bottom bars.** Every bar at the bottom of a screen looks the same, whether it holds sections or actions. One
bar per screen; a screen never shows two bars with the same choices.

| | Spec |
|---|---|
| Container | `surfaceContainerLow`, 80 dp tall, no divider line, no shadow. The system navigation bar takes the same colour. |
| Section item (`PlaitNavItem`) | 24 dp icon centred in a 64 x 32 dp pill (16 dp corners); 12 sp `labelMedium` under it. |
| Selected section | pill `primary` at 16 %, icon `primary`, label `onSurface`. Unselected: no pill, icon and label `onSurfaceVariant`. |
| Action item | a 40 dp `TonalTile` (12 dp corners, `primaryContainer` / `onPrimaryContainer`) in a 48 dp touch target, no label (the content description names it). |
| Main action | the one action that finishes the screen (apply, send): the same tile in solid `primary` / `onPrimary`. At most one per bar. |
| Order | sections spread evenly; actions: dismiss (close) at the start, the main action at the end, the rest centred. |

A section bar, in Compose:

```kotlin
Scaffold(
    bottomBar = {
        PlaitNavigationBar {
            PlaitNavItem(tab == 0, { tab = 0 }, PlaitIcon.Image, "Photos")
            PlaitNavItem(tab == 1, { tab = 1 }, PlaitIcon.Folder, "Albums")
            PlaitNavItem(tab == 2, { tab = 2 }, PlaitIcon.Search, "Explore")
        }
    },
) { padding -> /* … */ }
```

An action bar, in Compose:

```kotlin
@Composable
fun ActionTile(icon: Int, label: String, main: Boolean = false, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    IconButton(onClick, Modifier.size(48.dp)) {          // 48 dp touch target
        Box(
            Modifier.size(40.dp).background(if (main) c.primary else c.primaryContainer, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center,
        ) { PlaitIcon(icon, label, tint = if (main) c.onPrimary else c.onPrimaryContainer) }
    }
}

Row(
    Modifier.fillMaxWidth().height(80.dp).background(MaterialTheme.colorScheme.surfaceContainerLow)
        .padding(horizontal = 12.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    ActionTile(PlaitIcon.Close, "Cancel") { cancel() }
    Spacer(Modifier.weight(1f))
    ActionTile(PlaitIcon.Edit, "Edit") { edit() }
    ActionTile(PlaitIcon.Share, "Share") { share() }
    Spacer(Modifier.weight(1f))
    ActionTile(PlaitIcon.Check, "Apply", main = true) { apply() }
}
```

Apps built on Android views (the AOSP forks) use the same spec; the Gallery's `com.android.gallery3d.util.PlaitBars`
is the reference to copy:

```java
LinearLayout bar = new LinearLayout(context);
PlaitBars.styleBar(bar);                                   // surfaceContainerLow, no divider
bar.addView(PlaitBars.navItem(context, R.drawable.ps_image, "Photos", selected, v -> show(0)),
        new LinearLayout.LayoutParams(0, dp(PlaitBars.BAR_HEIGHT_DP), 1));
ImageButton apply = PlaitBars.actionTile(context, R.drawable.ps_check, "Apply", /* main */ true, v -> apply());
bar.addView(apply, PlaitBars.tileParams(context));          // 48 dp touch target around a 40 dp tile
getWindow().setNavigationBarColor(PlaitBars.barColor(context));
```

**Sheets in view-based apps.** Pickers, details and quick settings are a `PlaitSheet` there too; the Gallery's
`com.android.gallery3d.util.PlaitSheet` is the view version (28 dp top corners, handle, `surfaceContainerHigh`, an
optional title) with the guide's rows: `row(icon, title, subtitle, onClick)` (a tonal tile), `switchRow(...)`,
`detail(label, value)` (a muted label over the value), `section(label)` and `buttons(...)` (one filled, the rest
tonal). Confirmations stay `AlertDialog`s whose buttons say what happens ("Discard" / "Save copy").

## Components

| Component | Use it for |
|---|---|
| `PlaitTopBar(title, subtitle?, showAppVersion, actions)` | a screen title without a Material top bar |
| `PlaitAppTitle(name)` | app name + installed version, inside a Material `TopAppBar` on the root screen |
| `SectionLabel(text)` | the heading over a group |
| `PlaitSearchField(query, onQueryChange, placeholder)` | the 48 dp search field under the header of every searchable list |
| `ListRow(title, subtitle?, lead?, meta?, emphasized, onClick?, trailing?)` | a row of any list (apps, devices, people, conversations) inside a `SettingsGroup` |
| `PlaitAvatar(name, key = name)` | a person: their initial on one of three tones, the same person always the same tone |
| `PlaitAppBar(title, root?, onBack?, actions)` | a Scaffold's top bar: the app's name and version, or a page's name with back |
| `PlaitTextCard(title?) { … }`, `PlaitFact(label, value)` | a card of text with a title; a muted label beside its value |
| `PlaitCard(onClick?, color?) { … }` | any card: one tonal surface, no outline, no shadow |
| `NoticeCard(tone) { … }` | a message about a state: a tint of the state colour over the surface |
| `SettingsGroup { row { … } }` | a card of settings rows with hairlines between them |
| `SettingsRow(title, subtitle?, icon?, value?, onClick?, trailing?)` | one row: tonal tile, title, second line, value, chevron |
| `SwitchRow(title, checked, onCheckedChange, …)` | a row with a switch; the whole row toggles it |
| `TonalTile(icon, size = 40.dp)` | the tinted square behind every system icon |
| `PlaitIcon(icon, contentDescription)` | an icon from `PlaitIcon.*` in the current content colour |
| `PlaitSwitch(checked, onCheckedChange)` | the switch: primary when on, an outlined thumb when off |
| `StateChip(text, Tone)` | a short status label (`Tone.Neutral`, `Success`, `Warning`, `Danger`, `Accent`) |
| `PlaitFilterChip(label, selected, onClick)` | one of a few options; selected is an accent tint |
| `PlaitActionChip(label, onClick)` | a small inline action with a 48 dp touch area |
| `PlaitFilledButton { … }` / `PlaitTonalButton { … }` | the screen's main action / every other action, 48 dp tall |
| `PlaitButton(text, onClick, kind)` | the same buttons with a plain text label (`Primary`, `Tonal`, `Text`) |
| `PlaitFab(icon, onClick, text?)`, or with a long press | the floating button: 56 dp, 16 dp corners, primary container; extended with a label |
| `PlaitNavigationBar { PlaitNavItem(...) }` | the bottom bar for an app's top-level sections, with a tinted indicator |
| `PlaitSheet(onDismiss, title?) { … }`, `PlaitScrollSheet` (the body scrolls) | pickers and quick choices: 28 dp top corners, handle, raised surface |
| `PlaitBadge(count)`, `PlaitNavItem(badge = …)` | an unread or missed count |
| `PlaitActionTile(icon, label, onClick, main, enabled, size)`, `PlaitIconButton` | an icon action in a bar or a row (72 dp for a player's Play); a quiet one without a tile |
| `PlaitLabelTile(label, icon, onClick)` | a tile with its name under it (a player's action row, a page's actions) |
| `PlaitSectionTitle`, `PlaitChipStrip` with `PlaitStripChip` / `PlaitStripNewChip` / `PlaitStripIcon`, `PlaitCollapse`, `PlaitPageBar` | the parts of the thumb-reach screens |
| `PlaitGroupedRow(index, lastIndex)` | a `SettingsGroup` row inside a lazy list |
| `PlaitMessageDialog`, `PlaitTextButton` | something to read and close; a text-only action (dialogs, the end of a card) |
| `PlaitSegmented`, `PlaitChoiceRow(radio = …)` | two or three choices always in view; a row to tick or pick |
| `PlaitBottomStrip`, `PlaitDivider`, `PlaitProgressRing` | the daily action above a bottom bar; a hairline outside a group; a job's state |
| `PlaitDialog`, `PlaitMenu` / `PlaitMenuItem`, `PlaitSnackbar` | confirmations, overflow menus, brief messages |
| `PlaitTextField`, `PlaitSlider`, `PlaitCheckbox`, `PlaitRadioButton` | input |
| `PlaitProgressBar`, `PlaitSpinner`, `PlaitEmptyState` | waiting, and nothing to show |

**Apps built on Android views** use `views/` (`PlaitViews`, and one set of `plait_*` colours): plain Java on the platform only.
Phone, Contacts, Clock, Calculator, Gallery, Slim Recents, Settings and Boost & EQ use it. Parts an XML layout needs are
drawables there: `plait_card`, `plait_fab`, `plait_menu`, `plait_dialog`, `plait_nav_pill`, `plait_switch_track` / `plait_switch_thumb`.
A screen that is dark in both themes (a ringing alarm) uses the `plait_always_dark_*` roles.

**A fork with hundreds of Material call sites** (Messages) imports `app.plait.design.m3.*` instead of `androidx.compose.material3.*`:
the same controls and parameters with this look as the default. Its icons come from `PlaitVector`, the guide's icons as ImageVectors.

**How each app links it.** Our own apps: Gradle `includeBuild`. Messages: `lib/plait-design`, which compiles this source with its newer
tools. The AOSP forks: `plait-os/scripts/stage-design.sh` copies it to `vendor/plait/design` as `plait-design-res` (colours, sizes,
drawables), `-icons`, `-views` and `-compose` (Files).

`./gradlew :sample:installDebug` puts every component on a phone. `./gradlew :sample:assembleDebug && tools/contrast.py` opens every
page of it on an emulator, dark and light on seven colour sets, and fails if text is under 4.5:1 or an icon or outline under 3:1. Run it after
changing a component or a colour, and add a new component to `sample`'s `Pages.kt` so that it is checked too.

## PlaitSheet in Gallery

Gallery implements `PlaitSheet` in Java with Android Views. It follows the same visual pattern as the [Compose PlaitSheet](design/src/main/java/app/plait/design/Patterns.kt#L186). The dialog opens at the bottom at full width, with 28 dp top corners, a handle, an optional title, and a 50% scrim. Its surface and navigation bar use the system's raised surface color for the current light or dark theme. Short sheets open at their content height. Long sheets are capped at 85% of the screen height, with a scrolling body below the title. The handle is visual, and the dialog has no drag gesture. Gallery sheet implementation: `packages/apps/Gallery2/src/com/android/gallery3d/util/PlaitSheet.java` (from the PlaitOS `packages_apps_Gallery2` patches)

Gallery uses the sheet for three kinds of interaction.

- **Settings** opens from the library gear. Tapping anywhere on the group-by-date row toggles it, saves the preference, and refreshes the grid. The sheet stays open. Settings call site: `packages/apps/Gallery2/src/com/android/gallery3d/app/PlaitGalleryActivity.java` (from the PlaitOS `packages_apps_Gallery2` patches)
- **Add to album** puts **New album** first, followed by destination rows with tonal folder icons, album names, and paths. A row dismisses the sheet before running its action. Choosing an existing album copies the photo there. Creating an album opens an alert dialog for the name. Album picker and name dialog: `packages/apps/Gallery2/src/com/android/gallery3d/app/PlaitGalleryActivity.java` (from the PlaitOS `packages_apps_Gallery2` patches)
- **Photo details** uses the filename as its title and presents each field as a muted label above a selectable value. When EXIF data is available, it appears in its own section. Details call site: `packages/apps/Gallery2/src/com/android/gallery3d/app/PlaitGalleryActivity.java` (from the PlaitOS `packages_apps_Gallery2` patches)

The Settings call site shows how the activity supplies the current value and owns the update, while the sheet supplies the row and handles the tap.

```java
boolean enabled = getPreferences(MODE_PRIVATE).getBoolean(GROUP_DATES, true);
com.android.gallery3d.util.PlaitSheet sheet = new com.android.gallery3d.util.PlaitSheet(
        this, getText(R.string.plait_gallery_settings));
sheet.add(sheet.switchRow(getText(R.string.plait_gallery_group_dates), null, enabled, checked -> {
    getPreferences(MODE_PRIVATE).edit().putBoolean(GROUP_DATES, checked).apply();
    updateTiles();
}));
sheet.show();
```

## Use
In an app's `settings.gradle.kts` (the repo sits next to the apps):
```kotlin
includeBuild("../plait-design") { dependencySubstitution { substitute(module("app.plait:design")).using(project(":design")) } }
```
and `implementation("app.plait:design")`. A root screen then looks like this:
```kotlin
PlaitTheme {
    Scaffold(topBar = {
        TopAppBar(
            title = { PlaitAppTitle("Shield") },
            actions = { IconButton(onClick = onSettings) { PlaitIcon(PlaitIcon.Settings, "Settings") } },
        )
    }) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item { SectionLabel("Blocklists") }
            item {
                PlaitCard(Modifier.fillMaxWidth(), onClick = { on = !on }) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("HaGeZi Light", style = MaterialTheme.typography.titleMedium)
                            Text("Ads, tracking, metrics", style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        PlaitSwitch(on, { on = it })
                    }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    PlaitFilledButton(onClick = apply) { Text("Apply blocklists") }
                    PlaitTonalButton(onClick = turnOff) { Text("Turn off") }
                }
            }
        }
    }
}
```

## App examples

These mockups use illustrative data and Graphite fallback colors. Version labels and layouts reflect the design previews. The snippets come from the app implementations and ROM patches.

### Broker

The app list puts search above the access groups. Each group uses the same row layout and state chips.

![Broker app list showing search, access groups, and the Apps and Activity tabs](docs/app-mockups/broker.webp)

Implementation in [plait-broker/MainActivity.kt](../plait-broker/broker/src/main/java/app/plait/broker/MainActivity.kt#L477).

```kotlin
val accessModes = listOf(MODE_PERMISSIVE, MODE_RESTRICTED, MODE_DENIED, MODE_BLOCKED)
val groups = shown.groupBy { if (it.mode in accessModes) it.mode else MODE_DENIED }
Column(Modifier.fillMaxSize()) {
    PlaitSearchField(query, onQuery, "Search apps", Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
    // Access groups follow.
}
```

### Shield

Three sections in the bottom bar: DNS, Blocklists and VPN. The status card (Broker, DNS provider, blocklist size, VPN)
leads the first section only. Each section's daily action sits in a strip just above the bar, in thumb reach: "Turn off"
and "Apply blocklists" for Blocklists, the VPN state and one Connect / Disconnect for VPN. The VPN section holds the
built-in Tailscale (sign in, connected switch, exit node sheet, devices) and WireGuard tunnels (one group, a switch per
tunnel, "Add tunnel" opens a sheet; the editor's Save is at the bottom).

![Shield's DNS, Blocklists and VPN sections](docs/app-mockups/shield.webp)

Implementation in [plait-broker/MainActivity.kt](../plait-broker/shield/src/main/java/app/plait/shield/MainActivity.kt) and
[VpnScreen.kt](../plait-broker/shield/src/main/java/app/plait/shield/VpnScreen.kt).

```kotlin
bottomBar = {
    Column {
        when {
            tab == TAB_LISTS && allowed -> BottomStrip {
                PlaitTonalButton(onClick = { applyLists(true) }) { Text("Turn off") }
                Spacer(Modifier.weight(1f))
                PlaitFilledButton(onClick = { applyLists(false) }) { Text("Apply blocklists") }
            }
            tab == TAB_VPN -> VpnActions(vpn, ts, vpnActs)
        }
        PlaitNavigationBar {
            PlaitNavItem(tab == TAB_DNS, { show(TAB_DNS) }, PlaitIcon.Language, "DNS")
            PlaitNavItem(tab == TAB_LISTS, { show(TAB_LISTS) }, PlaitIcon.Block, "Blocklists")
            PlaitNavItem(tab == TAB_VPN, { show(TAB_VPN) }, PlaitIcon.Lock, "VPN")
        }
    }
}
```

### Scan

Search appears once the first scan has results. The visible rows determine where the rounded ends of the device group appear.

![Scan network overview, device search, and grouped device results](docs/app-mockups/scan.webp)

Implementation in [plait-broker/MainActivity.kt](../plait-broker/scanner/src/main/java/app/plait/scan/MainActivity.kt#L226).

```kotlin
if (hosts.isNotEmpty()) item { PlaitSearchField(query, { query = it }, "Search devices", Modifier.padding(bottom = 8.dp)) }
if (hosts.isNotEmpty() && shown.isEmpty()) item {
    Text("No devices match", Modifier.padding(8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}
itemsIndexed(shown, key = { _, h -> h.ip }) { i, h -> HostRow(h, first = i == 0, last = i == shown.lastIndex) { selected = h.ip } }
```

### Backup

The dashboard leads with a tonal overview card. This excerpt shows how its first row pairs a quiet label with a more prominent value.

![Backup dashboard concept showing a backup status card and grouped actions](docs/app-mockups/backup.webp)

Implementation in [plait-backup/DashboardScreen.kt](../plait-backup/app/src/main/java/app/plait/backup/DashboardScreen.kt#L158).

```kotlin
Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(painterResource(PlaitIcon.Archive), null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(10.dp))
            Text("Last backup", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.weight(1f))
            Text(if (at == 0L) "Never" else DateFormat.format("MMM d, h:mm a", at).toString(), style = MaterialTheme.typography.titleSmall)
        }
        // Storage and broker session rows follow.
    }
}
```

### Phone

The call log rounds the first and last rows in each day group. Interior corners use a smaller radius.

![Phone favorites above the call log with a floating Dial button](docs/app-mockups/phone.webp)

Implementation in [plait-os/0009-PlaitOS-group-call-log-card-corners-by-day.patch](../plait-os/rom-overlay/patches/packages_apps_Dialer/0009-PlaitOS-group-call-log-card-corners-by-day.patch#L29).

```java
private void styleCallLogGroup(View row, boolean first, boolean last) {
  float density = row.getResources().getDisplayMetrics().density;
  float top = (first ? 14f : 6f) * density;
  float bottom = (last ? 14f : 6f) * density;
  GradientDrawable background = (GradientDrawable) row.getBackground().mutate();
  background.setCornerRadii(new float[] {top, top, top, top, bottom, bottom, bottom, bottom});
}
```

### Contacts

The main list adds the version to its title. The mockup also shows the tonal avatars and New contact action.

![Contacts search and grouped initials with a New contact button](docs/app-mockups/contacts.webp)

Implementation in [plait-os/0003-PlaitOS-Contacts-title-with-its-version-soft-avatar-.patch](../plait-os/rom-overlay/patches/packages_apps_Contacts/0003-PlaitOS-Contacts-title-with-its-version-soft-avatar-.patch#L212).

```java
@Override
public void setTitle(CharSequence title) {
    if (title != null && TextUtils.equals(title.toString(), getString(R.string.contactsList))) {
        title = com.android.contacts.util.PlaitTitle.withVersion(this, title);
    }
    super.setTitle(title);
}
```

### Messages

The attachment popup uses a raised surface with 28 dp top corners and four equally sized tiles per row.

![Messages conversation list with pinned and recent groups](docs/app-mockups/messages.webp)
![Messages conversation with the attachment sheet open](docs/app-mockups/messages-attach.webp)

Implementation in [plait-messaging/ConversationAttachSheet.kt](../plait-messaging/src/com/android/messaging/ui/conversation/composer/ui/ConversationAttachSheet.kt#L235).

```kotlin
Surface(
    modifier = Modifier.fillMaxWidth(),
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    color = MaterialTheme.colorScheme.surfaceContainerHigh,
    shadowElevation = 6.dp,
) {
    Column(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.align(Alignment.CenterHorizontally).size(width = 36.dp, height = 4.dp)
                .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f), RoundedCornerShape(2.dp)),
        )
        tiles.chunked(4).forEach { row ->
            Row(Modifier.fillMaxWidth()) {
                row.forEach { tile ->
                    AttachTileView(
                        tile = tile,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onDismiss()
                            onAction(tile.action)
                        },
                    )
                }
                repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}
```

### Clock

Bottom tabs use a custom icon-and-label view. Each tab also gets an accessible description from its label resource.

![Clock mockup with bottom tabs](docs/app-mockups/clock.webp)

Implementation in [plait-os/0001-PlaitOS-Give-Clock-a-Monet-theme-and-bottom-tabs.patch](../plait-os/rom-overlay/patches/packages_apps_DeskClock/0001-PlaitOS-Give-Clock-a-Monet-theme-and-bottom-tabs.patch#L831).

```java
final UiDataModel.Tab model = UiDataModel.getUiDataModel().getTab(i);
final TabLayout.Tab tab = mTabLayout.newTab()
        .setTag(model)
        .setText(model.getLabelResId())
        .setContentDescription(model.getLabelResId())
        .setCustomView(R.layout.tab_item);
final View item = tab.getCustomView();
((ImageView) item.findViewById(R.id.clock_tab_icon)).setImageResource(model.getIconResId());
mTabLayout.addTab(tab);
```

## Icons
Material Symbols Rounded (weight 400, Apache License 2.0), never hand-drawn. Add a line to `design/icons.txt`
(`timer = timer`, or `home = home, fill` for a filled variant too), run `python3 tools/icons.py`, use `PlaitIcon.Timer`.
It fetches the SVG, writes `ps_timer.xml` (an Android vector drawable) and updates `PlaitIcon.kt`; a wrong name fails
loudly. The SVGs are cached in `tools/icon-cache/`, so a rebuild needs no network. Names: https://fonts.google.com/icons

Every icon a PlaitOS app shows comes from here, including the AOSP forks that don't use this library: they copy the
`ps_*.xml` files they need (the Gallery's `plait-os/scripts/gallery-icons.py` copies a fixed list and fails when one is
missing from `icons.txt`). No app fetches icons itself or keeps bitmap icons; the drawables are black, so tint them
with the content colour.

## Regenerating the fallback scheme
`tools/fallback_scheme.py` (needs `materialyoucolor`) rewrites `GraphiteScheme.kt` from the Graphite-blue seed, using the same
Tonal Spot algorithm Android runs for a wallpaper.
