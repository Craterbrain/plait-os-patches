<!--
SPDX-FileCopyrightText: 2026 PlaitOS contributors
SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
-->

# Connect fork merge ledger

Baseline **upstream v1.37.6** (`46dcdb12`). Updated through M7. Keep upstream Kotlin packages, resource namespace, protocol identifiers and signing boundaries. The fork has its own Android sandbox, preferences and trust store. No changes to transports, pairing implementation, plugin packet formats, cryptography, keystore, COPYING or LICENSES.

## M2 upstream changes

Path | Reason
---|---
`build.gradle.kts` | Set app ID, version and minimum SDK. Build matching Design AARs and run unit tests on JDK 21.
`settings.gradle.kts` | Include the sibling Plait Design build.
`src/debug/res/values-en-rGB/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/debug/res/values/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/debug/res/xml/shortcuts.xml` | Target app.plait.connect.debug for the debug Quit shortcut.
`src/main/AndroidManifest.xml` | Use Connect launcher artwork for normal, round and banner entries.
`src/main/java/org/kde/kdeconnect/plugins/notifications/NotificationsPlugin.kt` | Filter the running package to avoid mirroring our own notifications.
`src/main/java/org/kde/kdeconnect/plugins/share/CompositeReceiveFileJob.kt` | Resolve auto-open URIs with the running package and .fileprovider suffix.
`src/main/java/org/kde/kdeconnect/ui/DeviceFragment.kt` | Return disconnected and unpaired detail to discovery for the Plait recovery sheet.
`src/main/java/org/kde/kdeconnect/ui/MainActivity.kt` | Host the overview, route notifications, toolbar/back and remaining legacy destinations.
`src/main/java/org/kde/kdeconnect/ui/PairingFragment.kt` | Adapt discovery lifecycle, permissions, saved state and network observation to the Plait UI.
`src/main/java/org/kde/kdeconnect/ui/SettingsFragment.kt` | Use Connect in the suggested log filename and exported header.
`src/main/res/layout-w820dp/activity_main.xml` | Remove the wide drawer override so the common host works at all widths.
`src/main/res/layout/activity_main.xml` | Replace the drawer with the fragment host and temporary legacy toolbar.
`src/main/res/values-ar/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-az/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-bg/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ca/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-cs/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-da/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-de/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-el/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-en-rGB/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-eo/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-es/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-et/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-eu/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-fi/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-fr/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-gl/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-hu/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ia/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-in/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-is/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-it/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-iw/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ja/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ka/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ko/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-lt/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-nl/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-nn/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-pl/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-pt-rBR/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-pt/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ro/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ru/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-sk/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-sl/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-sr/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-sv/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-ta/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-tg/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-tr/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-uk/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-zh-rCN/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values-zh-rTW/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.
`src/main/res/values/strings.xml` | Use Connect for self-branding and retain references to upstream software and authors.

## Fork additions

- `src/main/java/app/plait/connect/ui/ConnectBridge.kt` holds the current sheet, checks the peer, state and code before acting and detaches listeners on stop. PairingHandler owns the timeout and verification key.
- `src/main/java/app/plait/connect/ui/DiscoveryScreen.kt` renders PlaitTheme, grouped peers, recovery and pairing sheets, status and bottom actions. Existing paired detail, settings and About are still accessible. These migrate in M3 and M5.
- `src/test/java/app/plait/connect/ui/PairingTest.kt` covers stale or changed requests, missing codes, disconnection and starting a request before a code exists.
- `src/main/res/values/connect.xml` defines M2 copy and the pre-adaptive launcher fallback. `src/main/res/mipmap-anydpi-v26/connect.xml` uses ps_devices. `src/main/res/mipmap-anydpi-v31/connect.xml` and `src/main/res/mipmap-night-anydpi-v31/connect.xml` are Spool icons generated with Plait Design's tools/app_icons.py in a temporary copy using `app.plait.connect = devices`. Leave the shared app icon manifest untouched.
- `docs/PLAIT-UI-PLAN.md`, this ledger and [review images](shots/m2/) track delivery and the source inventory.

## Build notes

Keep `../plait-design` beside the checkout. The composite builds its matching debug or release AAR using a Gradle task dependency. No binary is checked in. The direct module substitution in plait-listen fails because the Android Gradle plugins differ (9.5.3 vs 9.0.1). Aligning Connect downwards also conflicts with AndroidX metadata, D8 Kotlin metadata and the licence report. The AAR boundary keeps the upstream compiler, dependency versions and generateLicenseReport. Recheck Design's dependency list on upgrades because file dependencies do not import its Gradle metadata. Connect already supplies Compose UI, Material 3 and AndroidX Core. Return to normal substitution when both builds and the report plugin support it.

Use SDK 37 and an installed JDK 21 test toolchain. Here the Gradle daemon runs on JDK 17. Its JAR index reader failed Robolectric package discovery with InvalidJarIndexError. The test task alone selects 21. No unit tests were excluded. No new external libraries or dependency removals in M2. The old UI dependencies remain until their last consumers migrate.

## M2 verification

- Both Gradle gates passed, including 146 tests with zero skipped. Installed `app.plait.connect.debug` (0.1.0-debug, min 24, target 37) on plait36, API 36, 1008 × 2244 px, 360 dpi. Confirmed `app.plait.connect.debug.fileprovider` in the installed package.
- The actual local KDE Connect daemon and the emulator paired in both directions. A temporary emulator UDP redirection forwarded the desktop's own discovery announcement through NAT. TCP, TLS, code comparison, pairing and reconnection used the real implementations. The forwarding rule was removed. Fresh discovery may need that relay again. The test peer remains paired.
- Exercised rejection on both devices, local cancellation, real 30-second timeout and retry, incoming notification open and reject, offline remembered device after process restart, reconnection, Settings, About and detail navigation. Captured a stale device ID via an explicit intent for the unavailable state. No simulated peer. The API 37 local network permission prompt cannot run on this API 36 AVD.
- Reviewed the light and dark PNGs in `docs/shots/m2/`. Drawer and launcher images show Android surfaces. Prompt images show the Android notification permission request. Remaining images show app states. No release signing or release install.

## M3 upstream changes

Paths below are relative to `src/main/java/org/kde/kdeconnect/`. This section supersedes the M2 detail routing notes.

Path | Reason
---|---
`ui/MainActivity.kt` | Hide the old toolbar for device detail, retain system Back to discovery and route clipboard feedback to the visible device.
`ui/DeviceFragment.kt` | Host the Plait screen in the existing ComposeView. Observe peer and plugin changes, resolve live actions and permissions, retain the screen through connection loss and return home on unpair.
`ui/AlertDialogFragment.kt` | Replace the shared alert renderer with a Plait sheet. Retain result launchers in the existing subclasses and resolve peer-specific consent again after recreation. The unused custom XML view builder was removed.
`ui/compose/components/DeviceDisconnectedOverlay.kt` | Keep the Compose and CoordinatorLayout entry points and lifecycle-aware reachability. Show Plait recovery over existing tools.
`plugins/clipboard/ClipboardPlugin.kt` | Route manual-send feedback through the invoking activity for a Plait snackbar. Clipboard reads, propagation and packet handling are unchanged.

### M3 fork files and merge checks

- Under `src/main/java/app/plait/connect/ui/`, `DeviceScreen.kt` renders detail, settings entry, access, encryption, unpair and reconnection. `DiscoveryScreen.kt` shares the device glyph mapping. `DeviceActions.kt` maps plugin classes to keys and original button resource IDs or per-plugin menu slots, then resolves the live callback at tap time. Resource IDs here identify upstream actions only. All displayed glyphs were checked against Design's `design/icons.txt`.
- `src/main/res/values/connect.xml` holds additional UI text. `src/test/java/app/plait/connect/ui/DeviceActionsTest.kt` covers duplicate captions, TV subsets, stale callbacks, disabled or missing plugins, one-way capabilities, clipboard placements and access grouping.
- On merge, compare all overrides of `getUiButtons` and `getUiMenuEntries` to the adapter. Ping, Ring and automatic-sync Clipboard currently have one menu action each at slot zero. Recheck any change in ordering, button IDs, capability declarations or permission builders. The tool activities and plugin settings still use their original entry points until M4 and M5. Remove unused upstream Compose screens in M7.

### M3 verification

- Both Gradle gates passed, 151 tests with no skips or failures. Installed the final debug APK on plait36. Reviewed 28 pairs of light and dark PNGs in `docs/shots/m3/`.
- The real desktop exposed eight default actions. Enabling Drawing tablet and disabling Find remote device exchanged the corresponding tiles. Restored both. Verified Android storage settings and return, contact permission followed by per-peer consent cancellation, optional notifications access, encryption and unpair. Re-paired with matching codes and confirmed the desktop reported paired. Restored notification access and revoked the temporary emulator contacts grant.
- Disabling Presenter and Ping on the desktop removed them from its loaded plugins but Android still reported compatible actions after reconnect. The UI can only use the capabilities and callbacks exposed by KDE Connect. Both desktop plugins were restored. Missing and receive-only cases are covered in unit tests.
- A temporary localhost relay carried the real encrypted emulator connection so it could be interrupted without stopping the desktop daemon. Detail and Run Command both showed recovery and returned to live controls on reconnect. Removed the relay and emulator UDP forwarding.
- Files prefixed `fixture-` used temporary presentation inputs for the pre-Android 11 folder setup, TV microphone rationale, battery and mobile signal with a reduced action set, no actions and clipboard feedback. No clipboard contents were sent for this check. Fixture code is absent from the source and final APK. The `runtime-` images show Android's own contacts prompt.

## M4 upstream changes

- `src/main/java/org/kde/kdeconnect/plugins/clipboard/ClipboardPlugin.kt` retains the Plait snackbar for ClipboardFeedback hosts and restores the upstream short confirmation toast for every other host.

Other paths below are relative to `src/main/java/org/kde/kdeconnect/plugins/` except where noted.

Path | Reason
---|---
`clipboard/ClipboardFloatingActivity.kt` | Replace the invisible XML button with a transparent Plait composition. Keep the focus callback, optional system toast and immediate finish.
`digitizer/DigitizerActivity.kt` | Host the app bar, finger modifier and loss overlay. Retain session dimensions, DPI, corner preferences, event forwarding and shutdown. Back exits fullscreen only while fullscreen is active.
`digitizer/DrawingPadView.kt` | Take grid and surface colours from Plait instead of Material view attributes. Stylus, finger, hover and pressure calculations are unchanged.
`src/main/res/layout/activity_digitizer.xml` (repository root) | Keep split motion dispatch between the drawing surface and button. Replace old toolbar and FAB with Compose hosts.
`findmyphone/FindMyPhoneActivity.kt` | Use the ringing screen with bottom dismissal. Retain the window flags, playback, flashlight and notification lifecycle.
`mousepad/BigscreenActivity.kt` | Render the TV control pad and conditional buttons. Reuse recognition, microphone permission and pad navigation.
`mousepad/ComposeSendActivity.kt` | Bind the editor to the existing cached draft, clear and send actions.
`mousepad/MousePadActivity.kt` | Embed the existing key connection and feed pad events into the original detectors. Keep gyro, preferences, pointer acceleration, drag and keyboard lifetimes.
`mousepad/SendKeystrokesToHostActivity.kt` | Replace the legacy list and editor. Retain MIME, preference, safety and single-device gates. Editing cancels pending auto-send. The confirmation omits the text.
`mpris/MprisActivity.kt` | Use a Plait bar, pager and segmented selector. The existing fragment adapter still routes volume keys to the selected page.
`mpris/MprisNowPlayingFragment.kt` | Present player callbacks, progress, artwork and capability-aware controls in Compose. Retain activity visibility, media session selection, time preference, browser handoff and handler removal.
`systemvolume/SystemVolumeFragment.kt` | Adapt sink callbacks to output cards, remove old sink listeners on replacement and teardown, preserve default-sink volume keys.
`presenter/PresenterActivity.kt` | Pass the existing sensor listener, preferences and media controls to Plait slides, timer and zoom. Release the pointer on up, cancellation or disposal.
`runcommand/RunCommandActivity.kt` | Host the command UI, preserve URI construction, clipboard and platform pin support. Use the Design terminal glyph for the shortcut.
`runcommand/RunCommandScreen.kt` | Retire the upstream Compose screen. The callback registration, output and menu UI now live in CommandTools.
`runcommand/RunCommandUrlActivity.kt` | Present invalid, missing, unpaired, unavailable or unsupported targets with a close action. Valid links still run by key, vibrate and finish.

### M4 fork files and merge checks

- In `src/main/java/app/plait/connect/ui/`, `ToolScreen.kt` hosts shared bars, menus, connection recovery and the alarm. `MediaTools.kt`, `InputTools.kt`, `DrawingTools.kt`, `PresenterTools.kt` and `CommandTools.kt` own tool presentation. Additional strings are in `src/main/res/values/tools.xml`. Checked glyphs against Design's icon list, including `volume_off` for muted outputs. No dependency or Design changes.
- At the next merge compare plugin callbacks, hardware volume routing, input lifetimes, shortcut URI and alarm flags. Keep the existing pager ID when removing unused layouts in M7. The old sink holder and other inactive views can be removed then. Tool settings still use the M5 destinations.

### M4 verification

- `./gradlew assembleDebug` and `./gradlew testDebugUnitTest` passed with 151 tests and zero failures, errors or skips. Installed the final debug APK on plait36. Reviewed 30 light/dark pairs at 1008 × 2244 in [shots/m4](shots/m4/).
- Used the installed KDE Connect desktop daemon in a separate D-Bus session, X display and temporary home paired as Studio. A temporary NAT relay forwarded discovery. VLC played silent local media on a temporary audio sink. Confirmed pause, resume, seek, player volume, hardware volume and system output volume and mute through desktop state. The normal output stayed selected.
- A desktop test window recorded pointer movement, all three mouse clicks, wheel and two-finger scroll events, keyboard input, composed text and the keystroke share target. Presenter advanced slide 1 to 2. A temporary Android instrumentation APK sent a two-finger gesture and opened the private TV activity against the real mouse plugin. The right arrow reached the desktop. The digitizer received emulated finger and stylus input in the AVD. Physical pen pressure and gyro motion were not measured.
- Used desktop command setup to run a harmless echo/sleep command from the list and again via its URL. Confirmed both completions in the desktop log. Verified the missing-device error. The desktop did not advertise command output, the launcher did not offer pinning and the emulator lacked speech recognition. The eight `fixture-` PNGs show running output, the pin menu, hidden mouse buttons and the microphone rationale using temporary inputs. No real pin, voice transcription or remote stop was verified. The transparent clipboard focus window has no screen to capture. No personal clipboard content was sent manually.
- Rang the emulator from the desktop in the foreground and with the screen asleep. Found it dismissed the alarm and Android recorded stopped playback. Dropped the relayed connection with the player sheet open and while holding the presenter pointer. The sheet closed, controls were covered, and playback worked again on reconnect. Checked sensor and presenter session cleanup after leaving.
- Removed the instrumentation APK, temporary peer, relay, audio sink and isolated test session. Restored the AVD keyboard setting, reconnected the original desktop and removed UDP forwarding. No fixture hooks or test credentials ship.

## M5 upstream changes

Paths below are relative to `src/main/java/org/kde/kdeconnect/` except the root build script.

| File | Reason |
| --- | --- |
| `build.gradle.kts` | Track COPYING and the existing GPLv3 and KDE licence files as inputs to the offline licence report, followed by the generated dependency notices. |
| `ui/MainActivity.kt` | Retire the activity toolbar and retain the existing Back dispatcher for all destinations. |
| `ui/SettingsFragment.kt` | Group the existing preference objects, keep name, theme, notification and log callbacks and route permission and picker feedback to Plait. |
| `ui/CustomDevicesActivity.kt` | Host the Plait list and editor with the upstream saved-state view model. Keep the LAN address parser and storage format. |
| `ui/TrustedNetworksActivity.kt` | Host the network controls backed by TrustedNetworkHelper. |
| `ui/PluginSettingsActivity.kt` | Replace the toolbar layout with an edge-to-edge fragment host. Keep direct intents and fragment back stack. |
| `ui/PluginSettingsListFragment.kt` | Route the device to Plait plugin toggles, detail actions and selectable stats. |
| `ui/PluginSettingsFragment.kt` | Use the common renderer and label the scope while preserving XML inflation and plugin.sharedPreferencesName. |
| `plugins/findmyphone/FindMyPhoneSettingsFragment.kt` | Show Plait camera denial and app settings sheets. Keep the ringtone result and camera checks. |
| `plugins/notifications/NotificationsSettingsFragment.kt` | Supply installed and work-profile apps to searchable Plait rows and AppDatabase privacy controls. |
| `plugins/sftp/SftpSettingsFragment.kt` | Bind Plait tree editing and selection to the existing peer JSON and plugin reload. Retain getStorageInfoList for the service. |
| `ui/about/AboutFragment.kt` | Present Connect, KDE credits and upstream links. Remove the easter egg entry. |
| `ui/about/AboutKDEActivity.kt` | Render the existing KDE community and support text with links. |
| `ui/about/LicensesActivity.kt` | Show selectable offline licence text with top and end navigation. |

### M5 fork files and merge checks

- `app/plait/connect/ui/Preferences.kt` renders the AndroidX preference objects in a ComposeView. The framework initializes a detached list for preference dependency and adapter callbacks. Only Plait controls join the window. Check change listeners, XML types and scopes again when merging. The descriptions are on the plugin list. The detail heading identifies the plugin and the scope label identifies the peer or all devices.
- `NetworkSettings.kt`, `PluginOptions.kt` and `About.kt` implement discovery settings, specialist controls and credits. Compare the URI checks against Plugin.sharedPreferencesName and the share destination key on upgrades. Keep grants used by another peer or by Share.
- `src/test/java/app/plait/connect/ui/PreferenceXmlTest.kt` flags new XML control types. All 14 preference XMLs and the Share and ringtone picker contracts remain in place. No new dependencies or glyphs. The six explicit PlaitIcon names were checked against the design catalogue.
- M7 removed the unused layouts, preference view holders, old Compose routes and easter egg activity. No temporary capture hooks belong in production.

### M5 verification

- `assembleDebug` and `testDebugUnitTest` passed with 152 tests. Light and dark captures from plait36 are in [shots/m5](shots/m5/). The TV rows combine the two upstream XMLs in a temporary fixture. The SFTP folder screens use the actual SAF fragment opened directly on API 36. The no-picker sheets simulate ActivityNotFoundException. Temporary routes and test overrides were removed before the final build.
- The paired desktop saw the renamed emulator after a cold start. The dark preference overrode a light system. Confirmed the manually added host after undo and restart, SSID restriction after restart, and denied Bluetooth, camera and location requests. Verified Android notification settings and exported a log through the system picker.
- Checked per-peer clipboard protection separately from the global presenter switch and sensitivity, the plugin-wide screen-off flag and per-package privacy. Cold launches reloaded the changed controls. The desktop sent a test file to the chosen share folder after restart. Verified the file content.
- On Android 16, all-files access removed the Filesystem access warning. Revocation and cold reconnection brought it back. The SAF test saved and reloaded a peer folder, then deleted it. Android dropped its persisted URI grant while retaining the distinct Share grant. No pre-30 OS or managed profile was available for a native run.
- Restored the original identity, theme, discovery, plugin settings, permissions and share defaults. Removed temporary grants and test files. The emulator remains paired.

## M6 upstream changes

The M5 follow-up in `app/plait/connect/ui/About.kt` reflows the offline licences and dependency notices at paragraph boundaries. The packaged report remains unchanged. About retains KDE’s website, source and donation links. It omits Report Bug so issues with the fork do not go to KDE. There is no replacement tracker. Nothing in the app sends bug reports to KDE: `ui/about/ApplicationAboutData.kt` drops KDE's `bugURL`, and the About KDE page leaves out KDE's "Report Bugs or Wishes" section (`about_kde_report_bugs_or_wishes` stays in the string resources, unused, so translations merge cleanly). About's authors and KDE links are on the Acknowledgements page (`ui/about/AcknowledgementsActivity.kt`), with a line saying Connect is not affiliated with KDE.

### M6 path ledger

Paths below are relative to `src/main/java/org/kde/kdeconnect/` unless prefixed by `src/`.

| Files | Merge guidance |
|---|---|
| `src/main/AndroidManifest.xml`, `src/debug/res/xml/shortcuts.xml` | Keep the Plait service, tile, controls and debug shortcut icons. The widget configuration activity accepts launcher requests for owned IDs. Keep the widget receiver private and the service binding permissions intact. |
| `plugins/share/ShareActivity.kt`, `plugins/share/SendFileActivity.kt` | Plait destination picker and refresh, existing shortcut IDs, offline URL store, system picker restoration and URI grant lifetime. |
| `plugins/share/ShareChooserTargetService.kt`, `plugins/share/SharePlugin.kt` | Use the peer glyph for legacy targets and dynamic shortcuts. Keep transport and queue handling upstream. |
| `BackgroundService.kt`, `plugins/runcommand/RunCommandPlugin.kt` | Connection and action icons. Refresh widgets on device changes throughout the service lifetime. Rebuild the notification when commands arrive after connection. Keep the command decoder unchanged. |
| `Device.kt`, `helpers/IntentHelper.kt`, `plugins/ping/PingPlugin.kt`, `plugins/receivenotifications/ReceiveNotificationsPlugin.kt` | Pairing, background launches, ping and mirrored notification icons. |
| `plugins/findmyphone/FindMyPhonePlugin.kt` | Alarm icon and content intent. A tap uses the same pending intent as the full-screen path. |
| `plugins/mpris/MprisMediaSession.kt`, `plugins/mpris/MprisPlugin.kt` | Transport, media and continue-watching glyphs. Preserve session actions, URL transforms and timeout. |
| `plugins/share/ReceiveNotification.kt`, `plugins/share/UploadNotification.kt` | Progress, success, error, cancel and reshare icons. Keep job IDs and grants. |
| `src/main/res/values/strings.xml` | English channel labels and pairing code. Keep NotificationHelper channel IDs, importance and user choices. |
| `plugins/remotekeyboardime/RemoteKeyboardService.kt` | Compose input view with service lifecycle and saved state. Finish the framework input view before destroying its lifecycle. |
| `KdeConnectAccessibilityService.kt`, `src/main/res/layout/mouse_receiver_cursor.xml` | Pressed state and Plait arrow selector. Keep overlay positioning and gesture dispatch. |
| `plugins/runcommand/RunCommandControlsProviderService.kt` | Terminal glyph and matching routine type in discovery and live controls. |
| `plugins/runcommand/RunCommandWidgetConfigActivity.kt`, `plugins/runcommand/RunCommandWidgetProvider.kt`, `plugins/runcommand/RunCommandWidgetDataProvider.kt` | Plait peer selection, per-widget state, live rows, explicit empty states and validation of cached launcher taps against the current peer and command. |
| `src/main/res/xml/remotecommandplugin_widget.xml`, `src/main/res/layout/widget_remotecommandplugin.xml`, `src/main/res/layout/list_item_entry.xml` | Reconfiguration, resize, preview and RemoteViews for the title and commands. |

Fork additions include `src/main/java/app/plait/connect/ui/ExternalTools.kt` for the picker and IME strip, `src/test/java/app/plait/connect/ui/LicenseTextTest.kt` for reflow, and `src/main/res/` resources `color/connect_cursor.xml`, `drawable/connect_command.xml`, `drawable/connect_widget.xml` and `connect_remote.xml` in `values`, `values-night`, `values-v31` and `values-night-v31`. RemoteViews use Plait palette roles and system wallpaper colours where available. Android owns the notification templates, tile chrome, controls and document picker.

### M6 verification

- `assembleDebug` and `testDebugUnitTest` passed with 154 tests. [Light and dark captures](shots/m6/) use plait36 at 448 dp. Studio was a real KDE Connect daemon in an isolated D-Bus session. The physical phone was not used.
- A separate sender granted temporary read access to one URI and then two. All three desktop files matched the generated bytes. The received PNG matched SHA-256 and opened in Gallery. Share launched Android’s chooser. The offline URL appeared in the target peer’s queue and cleared on reconnection. Browser display on the headless peer was not verified.
- Exercised `persistent` clipboard, files and commands, `default` reject, accept and ping, `highpriority` URL and alarm dismissal, `media_control` previous, play, pause and next with VLC, and `continuewatching` opening the browser. Verified `filetransfer` and `filetransfer_upload` cancellation, `filetransfer_complete` open and share, and `filetransfer_error` with an unavailable transfer port. The `receive` notification and tap used a synthetic mirrored packet. A temporary debug receiver invoked Android pending intents and positioned the cursor. It and its manifest entry were removed before the final build.
- The clipboard tile opened the clipboard activity. The remote IME entered desktop text and switched back to LatinIME without restarting Connect. Resized and reconfigured the Launcher3 widget, verified offline rows cleared and confirmed command execution by a desktop marker file.

- Saved a command in Android device controls and verified the marker changed on tap after a cold boot. SystemUI uses a dark picker in both themes and renders the terminal glyph at low contrast even with explicit tinting. Restored the original launcher, keyboard, tiles, accessibility state and desktop connection. The installed APK matched the final build by SHA-256.

## M7 cleanup and final checks

The [surface register](PLAIT-UI-PLAN.md#surface-register) now records a check for each of 150 rows. Of these, 148 have a replacement or retained Android boundary and two were deliberately removed. The review used source, previous milestone tests and captures, and a fresh release walkthrough. Conditional errors and platform-specific branches with only a source check are marked in the register. The M6 mirrored notification used a fixture. No app-owned screen with the upstream look was found. Android still draws permissions, pickers, notification and tile chrome, text toasts, controls and launcher widgets. SystemUI’s low-contrast terminal icon on the controls picker remains a known limitation.

### Cleanup rationale

- Checked Kotlin and Java references, generated binding names, XML references and the manifest before removing the hidden About activity, legacy screens and lists, old SFTP dialog and view holder code, volume row helpers, toolbar, menus, keyboard XML, artwork and styles. Removed the unused strings for the easter egg and the old keystroke confirmation. The current confirmation uses `tool_sent`.
- `ui/MainActivity.kt` and `layout/activity_main.xml` use a single fragment container. `values/connect.xml` preserves the programmatic fragment and pager IDs. The seven remaining layouts serve the main container, discovery and device Compose hosts, digitizer pointer dispatch, cursor, widget and widget rows. The four slide animations remain referenced by `PluginSettingsActivity`.
- `ui/ThemeUtil.kt` retains AppCompat night-mode selection. `values/styles.xml` supplies the AppCompat window and transparent focus host. PlaitTheme supplies wallpaper colours. Under `ui/compose`, only the discovery and custom-device models, device mapping and Plait disconnect overlay remain. The digitizer still calls the overlay. Its obsolete view-based app-bar attachment is gone.
- `plugins/sftp/StoragePreference.kt` remains an XML-inflated preference. `xml/sftpplugin_preferences.xml` uses the Design add glyph. Folder management lives in StorageFolders. No tree grants, settings keys or serializers changed.
- Kept upstream device and plugin action resource names as drawable aliases to Design glyphs in `values/connect.xml`. The adapter compares resource IDs when resolving actions. The only remaining local drawable files are the two widget backgrounds. No backend file changed in M7.
- Checked both launcher variants, service and notification labels, shortcuts and localized resources. Replaced translated app names in Esperanto, Icelandic, Norwegian Nynorsk, Swedish and Traditional Chinese, including nonbreaking spaces and zero-width characters. Remaining product references identify the desktop, peer software, contributors or compatibility. About keeps “Works with KDE Connect” and the KDE credits. Bluetooth service identifiers and certificate organization fields stay upstream.

### Runtime dependencies

Reviewed `./gradlew dependencies --configuration debugRuntimeClasspath` and the matching `releaseRuntimeClasspath` report. Removed these direct declarations from `build.gradle.kts` and their catalogue entries from `gradle/libs.versions.toml`. None of the eight removed modules survived transitively in either runtime graph.

- `androidx.compose.material:material-icons-core`, `androidx.constraintlayout:constraintlayout-compose`, `com.google.android.material:material`
- `androidx.compose.ui:ui-tooling-preview`, debug `androidx.compose.ui:ui-tooling`, `androidx.lifecycle:lifecycle-viewmodel-compose`
- `androidx.gridlayout:gridlayout`, `androidx.swiperefreshlayout:swiperefreshlayout`

Compose Material 3 stays direct for Plait. Its transitive `androidx.compose.material:material-ripple` remains. The media pager now depends explicitly on `androidx.viewpager2:viewpager2`, previously supplied by Material Views. Both graphs resolve the inherited 1.0.0 request to 1.1.0-beta02. RecyclerView still serves the AndroidX preference adapter.

The local Design AAR carries no Gradle metadata. Mirror Design’s Compose BOM (2026.03.01) when updating the sibling. Removing preview tooling initially let Compose UI fall to 1.9.2 and caused a runtime NoSuchMethodError in PlaitTopBar. Both graphs now resolve UI and Foundation 1.10.6. Both variants launched after alignment.

### Release evidence

- `assembleDebug`, `assembleRelease` and `testDebugUnitTest --rerun-tasks` passed. All 154 tests ran with zero skips. Both merged manifests use ConnectTheme, the Connect label and icon, variant-specific provider authorities, nine services and eight receivers. Release has 20 activities. Debug adds QuitActivity. Neither declares the easter egg.
- Release ran R8 and resource shrinking. The upstream keep rule covers PluginFactory and the KDE package. Compared the release KSP index against `dexdump -l xml` of the final APK. All 24 indexed classes retained public zero-argument constructors and PluginFactory survived. Logcat reported 24 loaded on startup. The SFTP desugaring lookup below API 24 is unreachable at minSdk 24. Added a field keep rule in `proguard-rules.pro` for the media adapter’s reflective access to `FragmentStateAdapter.mFragments`. Checked the R8 seeds and exercised the output tab and volume key.
- `build/outputs/apk/release/kdeconnect-android-release-unsigned.apk` remained unsigned. Used the workstation’s existing Android SDK debug certificate to sign a separate temporary copy for Android installation. No repository key or release signing configuration was used for this copy. The installed APK matched that copy by SHA-256.
- On plait36, paired the release with an isolated real KDE Connect desktop named Studio. Sent a 43-byte test document through Android’s picker and compared SHA-256 on both ends (`1a4213c97ffdf4ef26f2d36426be3a9464ce932df0154ceb8040164056c43ef2`). Tapping Check connection created the expected marker on the desktop. Reviewed [nine light and dark pairs](shots/m7/). Removed the test pairing and temporary installation so it cannot block a production-signed install. Restored the debug connection to the original desktop.

## Merging the next upstream tag

1. Start from a clean, reviewed fork. Run `git fetch upstream --tags`, identify the new tag, inspect its commit and verify its signature if available. Create a fresh integration branch from `plait` with `git switch -c merge-connect-<version> plait`.
2. Review `git diff --name-status v1.37.6 <new-tag>` and the upstream release notes. Compare plugin registration, permissions, intent filters, notification IDs, settings keys and defaults, tool callbacks, signing, SDK levels and build plugins. Add new UI surfaces to the register.
3. Run `git merge --no-commit --no-ff <new-tag>`. Preserve upstream transport, security, protocol and packet fixes. Resolve modified/deleted UI files individually. Port new functionality into Plait hosts before retiring upstream presentation. Preserve the Connect identity, variant-specific authorities, self filter, action IDs, plugin index and GPL notices.
4. Check the Design composite and BOM together. Compare both runtime dependency graphs, generated licence notices and merged manifests. Scan translated names including Unicode spacing, legacy icons, newly added Android entry points and preference types. Check for references to deleted resources and regenerated files.
5. Run `./gradlew assembleDebug testDebugUnitTest assembleRelease`. Verify the release is unsigned, inspect R8 seeds and DEX constructors against the generated index and compare the plugin count at startup. Use an independently test-signed copy on plait36. Repeat pairing, file transfer, a desktop command, disconnect and the register checks. Capture and inspect changed surfaces in both themes.
6. Run `git diff --check`, `git diff --cached --check`, `git diff --name-status <new-tag>` and `git ls-files --others --exclude-standard`. Reconcile the paths below, update the baseline tag and record exceptions. Submit the integration branch for review before committing.

## Reconciled paths

Compared with `git diff --name-status 46dcdb12` plus `git ls-files --others --exclude-standard`. Untracked captures count as additions. Each directory is followed by literal basenames. Git detected the cursor colour selector as a 50% rename of an obsolete drawer selector due to similar XML. The cursor uses new pressed-state roles.

### Modified (117)

- `build.gradle.kts`, `proguard-rules.pro`, `settings.gradle.kts`

**`gradle/`**

- `libs.versions.toml`

**`src/debug/res/values/`**

- `strings.xml`

**`src/debug/res/values-en-rGB/`**

- `strings.xml`

**`src/debug/res/xml/`**

- `shortcuts.xml`

**`src/main/`**

- `AndroidManifest.xml`

**`src/main/java/org/kde/kdeconnect/`**

- `BackgroundService.kt`, `Device.kt`, `KdeConnectAccessibilityService.kt`

**`src/main/java/org/kde/kdeconnect/helpers/`**

- `IntentHelper.kt`

**`src/main/java/org/kde/kdeconnect/plugins/clipboard/`**

- `ClipboardFloatingActivity.kt`, `ClipboardPlugin.kt`

**`src/main/java/org/kde/kdeconnect/plugins/digitizer/`**

- `DigitizerActivity.kt`, `DrawingPadView.kt`

**`src/main/java/org/kde/kdeconnect/plugins/findmyphone/`**

- `FindMyPhoneActivity.kt`, `FindMyPhonePlugin.kt`, `FindMyPhoneSettingsFragment.kt`

**`src/main/java/org/kde/kdeconnect/plugins/mousepad/`**

- `BigscreenActivity.kt`, `ComposeSendActivity.kt`, `MousePadActivity.kt`, `SendKeystrokesToHostActivity.kt`

**`src/main/java/org/kde/kdeconnect/plugins/mpris/`**

- `MprisActivity.kt`, `MprisMediaSession.kt`, `MprisNowPlayingFragment.kt`, `MprisPlugin.kt`

**`src/main/java/org/kde/kdeconnect/plugins/notifications/`**

- `NotificationsPlugin.kt`, `NotificationsSettingsFragment.kt`

**`src/main/java/org/kde/kdeconnect/plugins/ping/`**

- `PingPlugin.kt`

**`src/main/java/org/kde/kdeconnect/plugins/presenter/`**

- `PresenterActivity.kt`

**`src/main/java/org/kde/kdeconnect/plugins/receivenotifications/`**

- `ReceiveNotificationsPlugin.kt`

**`src/main/java/org/kde/kdeconnect/plugins/remotekeyboardime/`**

- `RemoteKeyboardService.kt`

**`src/main/java/org/kde/kdeconnect/plugins/runcommand/`**

- `RunCommandActivity.kt`, `RunCommandControlsProviderService.kt`, `RunCommandPlugin.kt`, `RunCommandUrlActivity.kt`, `RunCommandWidgetConfigActivity.kt`, `RunCommandWidgetDataProvider.kt`
- `RunCommandWidgetProvider.kt`

**`src/main/java/org/kde/kdeconnect/plugins/sftp/`**

- `SftpSettingsFragment.kt`, `StoragePreference.kt`

**`src/main/java/org/kde/kdeconnect/plugins/share/`**

- `CompositeReceiveFileJob.kt`, `ReceiveNotification.kt`, `SendFileActivity.kt`, `ShareActivity.kt`, `ShareChooserTargetService.kt`, `SharePlugin.kt`
- `UploadNotification.kt`

**`src/main/java/org/kde/kdeconnect/plugins/systemvolume/`**

- `SystemVolumeFragment.kt`

**`src/main/java/org/kde/kdeconnect/ui/`**

- `AlertDialogFragment.kt`, `CustomDevicesActivity.kt`, `DeviceFragment.kt`, `MainActivity.kt`, `PairingFragment.kt`, `PluginSettingsActivity.kt`
- `PluginSettingsFragment.kt`, `PluginSettingsListFragment.kt`, `SettingsFragment.kt`, `ThemeUtil.kt`, `TrustedNetworksActivity.kt`

**`src/main/java/org/kde/kdeconnect/ui/about/`**

- `AboutFragment.kt`, `AboutKDEActivity.kt`, `LicensesActivity.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/components/`**

- `DeviceDisconnectedOverlay.kt`

**`src/main/res/layout/`**

- `activity_digitizer.xml`, `activity_main.xml`, `list_item_entry.xml`, `mouse_receiver_cursor.xml`, `widget_remotecommandplugin.xml`

**`src/main/res/values/`**

- `strings.xml`, `styles.xml`

**`src/main/res/values-ar/`**

- `strings.xml`

**`src/main/res/values-az/`**

- `strings.xml`

**`src/main/res/values-bg/`**

- `strings.xml`

**`src/main/res/values-ca/`**

- `strings.xml`

**`src/main/res/values-cs/`**

- `strings.xml`

**`src/main/res/values-da/`**

- `strings.xml`

**`src/main/res/values-de/`**

- `strings.xml`

**`src/main/res/values-el/`**

- `strings.xml`

**`src/main/res/values-en-rGB/`**

- `strings.xml`

**`src/main/res/values-eo/`**

- `strings.xml`

**`src/main/res/values-es/`**

- `strings.xml`

**`src/main/res/values-et/`**

- `strings.xml`

**`src/main/res/values-eu/`**

- `strings.xml`

**`src/main/res/values-fi/`**

- `strings.xml`

**`src/main/res/values-fr/`**

- `strings.xml`

**`src/main/res/values-gl/`**

- `strings.xml`

**`src/main/res/values-hu/`**

- `strings.xml`

**`src/main/res/values-ia/`**

- `strings.xml`

**`src/main/res/values-in/`**

- `strings.xml`

**`src/main/res/values-is/`**

- `strings.xml`

**`src/main/res/values-it/`**

- `strings.xml`

**`src/main/res/values-iw/`**

- `strings.xml`

**`src/main/res/values-ja/`**

- `strings.xml`

**`src/main/res/values-ka/`**

- `strings.xml`

**`src/main/res/values-ko/`**

- `strings.xml`

**`src/main/res/values-lt/`**

- `strings.xml`

**`src/main/res/values-nl/`**

- `strings.xml`

**`src/main/res/values-nn/`**

- `strings.xml`

**`src/main/res/values-pl/`**

- `strings.xml`

**`src/main/res/values-pt/`**

- `strings.xml`

**`src/main/res/values-pt-rBR/`**

- `strings.xml`

**`src/main/res/values-ro/`**

- `strings.xml`

**`src/main/res/values-ru/`**

- `strings.xml`

**`src/main/res/values-sk/`**

- `strings.xml`

**`src/main/res/values-sl/`**

- `strings.xml`

**`src/main/res/values-sr/`**

- `strings.xml`

**`src/main/res/values-sv/`**

- `strings.xml`

**`src/main/res/values-ta/`**

- `strings.xml`

**`src/main/res/values-tg/`**

- `strings.xml`

**`src/main/res/values-tr/`**

- `strings.xml`

**`src/main/res/values-uk/`**

- `strings.xml`

**`src/main/res/values-zh-rCN/`**

- `strings.xml`

**`src/main/res/values-zh-rTW/`**

- `strings.xml`

**`src/main/res/xml/`**

- `remotecommandplugin_widget.xml`, `sftpplugin_preferences.xml`

### Removed (212)

**`src/debug/res/drawable/`**

- `ic_quit_shortcut.xml`

**`src/debug/res/mipmap-anydpi-v26/`**

- `ic_launcher.xml`, `ic_launcher_banner.xml`, `ic_launcher_round.xml`

**`src/main/java/org/kde/kdeconnect/plugins/runcommand/`**

- `RunCommandScreen.kt`

**`src/main/java/org/kde/kdeconnect/plugins/sftp/`**

- `StoragePreferenceDialogFragment.kt`

**`src/main/java/org/kde/kdeconnect/plugins/systemvolume/`**

- `ItemGapDecoration.kt`, `SinkItemCallback.kt`, `SinkItemHolder.kt`

**`src/main/java/org/kde/kdeconnect/ui/`**

- `PluginPreference.kt`

**`src/main/java/org/kde/kdeconnect/ui/about/`**

- `EasterEggActivity.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/`**

- `Buttons.kt`, `KdeTheme.kt`, `KdeTopAppBar.kt`, `Menus.kt`, `TextFields.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/components/`**

- `Cards.kt`, `KdePreviews.kt`, `SectionHeader.kt`, `Texts.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/about/`**

- `AboutScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/aboutkde/`**

- `AboutKDEScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/customdevices/`**

- `CustomDevicesScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/device/`**

- `DeviceErrorScreen.kt`, `DevicePairingScreen.kt`, `DeviceViewModel.kt`, `PluginsScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/easteregg/`**

- `EasterEggScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/licenses/`**

- `LicensesEvent.kt`, `LicensesScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/pairing/`**

- `PairingScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/share/`**

- `ShareScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/list/`**

- `DeviceItem.kt`, `ListAdapter.kt`, `SectionItem.kt`

**`src/main/res/drawable/`**

- `button_round.xml`, `ic_accept_pairing_24dp.xml`, `ic_action_content_add_circle_outline_32dp.xml`, `ic_action_image_edit_24dp.xml`, `ic_action_keyboard_24dp.xml`, `ic_action_refresh_24dp.xml`
- `ic_add.xml`, `ic_album_art_placeholder.xml`, `ic_arrow_back_black_24dp.xml`, `ic_arrow_black.xml`, `ic_arrow_downward_black_24dp.xml`, `ic_arrow_drop_down_24px.xml`
- `ic_arrow_forward_black_24dp.xml`, `ic_arrow_upward_black_24dp.xml`, `ic_baseline_attach_money_24.xml`, `ic_baseline_bug_report_24.xml`, `ic_baseline_code_24.xml`, `ic_baseline_content_paste_24.xml`
- `ic_baseline_gavel_24.xml`, `ic_baseline_info_24.xml`, `ic_baseline_send_24.xml`, `ic_baseline_sms_24.xml`, `ic_baseline_web_24.xml`, `ic_close.xml`
- `ic_delete.xml`, `ic_device_desktop_32dp.xml`, `ic_device_desktop_shortcut.xml`, `ic_device_desktop_shortcut_foreground.xml`, `ic_device_laptop_32dp.xml`, `ic_device_laptop_shortcut.xml`
- `ic_device_laptop_shortcut_foreground.xml`, `ic_device_phone_32dp.xml`, `ic_device_phone_shortcut.xml`, `ic_device_phone_shortcut_foreground.xml`, `ic_device_tablet_32dp.xml`, `ic_device_tablet_shortcut.xml`
- `ic_device_tablet_shortcut_foreground.xml`, `ic_device_tv_32dp.xml`, `ic_device_tv_shortcut.xml`, `ic_device_tv_shortcut_foreground.xml`, `ic_draw_24dp.xml`, `ic_edit_note_24dp.xml`
- `ic_error_outline_48dp.xml`, `ic_fast_forward_black.xml`, `ic_finger_24dp.xml`, `ic_home_black_24dp.xml`, `ic_kde_24dp.xml`, `ic_kde_48dp.xml`
- `ic_key.xml`, `ic_keyboard_hide_36dp.xml`, `ic_keyboard_return_black_24dp.xml`, `ic_loop_none_black.xml`, `ic_loop_playlist_black.xml`, `ic_loop_track_black.xml`
- `ic_mic_black.xml`, `ic_next_black.xml`, `ic_next_white.xml`, `ic_open_in_full_24dp.xml`, `ic_pause_black.xml`, `ic_pause_white.xml`
- `ic_phonelink_36dp.xml`, `ic_phonelink_off_36dp.xml`, `ic_play_black.xml`, `ic_play_white.xml`, `ic_presenter_24dp.xml`, `ic_previous_black.xml`
- `ic_previous_white.xml`, `ic_reject_pairing_24dp.xml`, `ic_rewind_black.xml`, `ic_search_24.xml`, `ic_settings_24dp.xml`, `ic_settings_white_32dp.xml`
- `ic_share_white.xml`, `ic_shuffle_off_black.xml`, `ic_shuffle_on_black.xml`, `ic_stop.xml`, `ic_volume.xml`, `ic_volume_mute.xml`
- `ic_warning.xml`, `ic_wifi.xml`, `konqi.png`, `left_click_48dp.xml`, `list_divider.xml`, `mouse_pointer.xml`
- `mouse_pointer_clicked.xml`, `mpris_plugin_action_24dp.xml`, `outline_arrow_drop_down_24.xml`, `outline_arrow_drop_up_24.xml`, `outline_arrow_left_24.xml`, `outline_arrow_right_24.xml`
- `remotecommand_widget_preview.png`, `right_click_48dp.xml`, `run_command_plugin_icon_24dp.xml`, `share_plugin_action_24dp.xml`, `sink_item_background.xml`, `touchpad_plugin_action_24dp.xml`
- `tv_remote_24px.xml`

**`src/main/res/drawable-anydpi-v26/`**

- `ic_device_desktop_shortcut.xml`, `ic_device_laptop_shortcut.xml`, `ic_device_phone_shortcut.xml`, `ic_device_tablet_shortcut.xml`, `ic_device_tv_shortcut.xml`

**`src/main/res/drawable-hdpi/`**

- `drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-mdpi/`**

- `drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-v24/`**

- `ic_launcher_background.xml`, `ic_launcher_banner_background.xml`, `ic_launcher_banner_foreground.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`

**`src/main/res/drawable-xhdpi/`**

- `drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-xxhdpi/`**

- `drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-xxxhdpi/`**

- `ic_notification.png`

**`src/main/res/layout/`**

- `activity_bigscreen.xml`, `activity_clipboard_floating.xml`, `activity_find_my_phone.xml`, `activity_mousepad.xml`, `activity_mpris.xml`, `activity_plugin_settings.xml`
- `activity_sendkeystrokes.xml`, `activity_share.xml`, `fragment_notification_filter.xml`, `fragment_storage_preference_dialog.xml`, `list_item_category.xml`, `list_item_device_entry.xml`
- `list_item_plugin_header.xml`, `list_item_systemvolume.xml`, `mpris_control.xml`, `mpris_now_playing.xml`, `nav_header.xml`, `popup_notificationsfilter.xml`
- `preference_checkbox.xml`, `preference_widget_material_switch.xml`, `preference_with_button.xml`, `privacy_options.xml`, `system_volume_fragment.xml`, `toolbar.xml`
- `trusted_network_list.xml`, `widget_remote_command_plugin_dialog.xml`

**`src/main/res/layout-w820dp/`**

- `activity_main.xml`

**`src/main/res/menu/`**

- `menu_bigscreen.xml`, `menu_digitizer.xml`, `menu_mousepad.xml`, `pairing.xml`, `refresh.xml`, `sftp_settings_action_mode.xml`

**`src/main/res/mipmap-anydpi-v26/`**

- `ic_launcher.xml`, `ic_launcher_banner.xml`, `ic_launcher_round.xml`

**`src/main/res/mipmap-hdpi/`**

- `ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-mdpi/`**

- `ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-xhdpi/`**

- `ic_launcher.png`, `ic_launcher_banner.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-xxhdpi/`**

- `ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-xxxhdpi/`**

- `ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/values/`**

- `attrs.xml`, `colors.xml`, `consts.xml`, `dimens.xml`

**`src/main/res/values-land/`**

- `consts.xml`

**`src/main/res/values-sw360dp-v13/`**

- `bools.xml`

**`src/main/res/values-v27/`**

- `styles.xml`

**`src/main/res/values-w820dp/`**

- `consts.xml`, `dimens.xml`

**`src/main/res/xml/`**

- `remotekeyboardplugin_keyboard.xml`

### Rename detected by Git (1)

- `src/main/res/color/state_list_drawer_text.xml → src/main/res/color/connect_cursor.xml`

### Added (362)

**`docs/`**

- `PLAIT-UI-PLAN.md`, `UPSTREAM-DIFF.md`

**`docs/shots/m2/`**

- `connected-dark.png`, `connected-light.png`, `drawer-dark.png`, `drawer-light.png`, `empty-dark.png`, `empty-light.png`
- `incoming-dark.png`, `incoming-light.png`, `launcher-dark.png`, `launcher-light.png`, `nearby-dark.png`, `nearby-light.png`
- `offline-dark.png`, `offline-light.png`, `pair-dark.png`, `pair-light.png`, `permission-dark.png`, `permission-light.png`
- `prompt-dark.png`, `prompt-light.png`, `rejected-dark.png`, `rejected-light.png`, `remembered-dark.png`, `remembered-light.png`
- `searching-dark.png`, `searching-light.png`, `timeout-dark.png`, `timeout-light.png`, `unavailable-dark.png`, `unavailable-light.png`
- `waiting-dark.png`, `waiting-light.png`

**`docs/shots/m3/`**

- `accessibility-dark.png`, `accessibility-light.png`, `connectivity-dark.png`, `connectivity-light.png`, `consent-dark.png`, `consent-light.png`
- `contacts-dark.png`, `contacts-light.png`, `device-dark.png`, `device-light.png`, `encryption-dark.png`, `encryption-light.png`
- `filesystem-dark.png`, `filesystem-light.png`, `fixture-empty-dark.png`, `fixture-empty-light.png`, `fixture-feedback-dark.png`, `fixture-feedback-light.png`
- `fixture-folders-dark.png`, `fixture-folders-light.png`, `fixture-mic-dark.png`, `fixture-mic-light.png`, `fixture-status-dark.png`, `fixture-status-light.png`
- `ime-dark.png`, `ime-light.png`, `media-access-dark.png`, `media-access-light.png`, `media-optional-dark.png`, `media-optional-light.png`
- `menu-dark.png`, `menu-light.png`, `mouse-access-dark.png`, `mouse-access-light.png`, `notifications-dark.png`, `notifications-light.png`
- `offline-dark.png`, `offline-light.png`, `optional-dark.png`, `optional-light.png`, `permissions-dark.png`, `permissions-light.png`
- `runtime-dark.png`, `runtime-light.png`, `sharing-optional-dark.png`, `sharing-optional-light.png`, `sms-dark.png`, `sms-light.png`
- `subset-dark.png`, `subset-light.png`, `telephony-dark.png`, `telephony-light.png`, `tool-offline-dark.png`, `tool-offline-light.png`
- `unpair-dark.png`, `unpair-light.png`

**`docs/shots/m4/`**

- `command-menu-dark.png`, `command-menu-light.png`, `commands-dark.png`, `commands-empty-dark.png`, `commands-empty-light.png`, `commands-light.png`
- `compose-dark.png`, `compose-light.png`, `disconnected-dark.png`, `disconnected-light.png`, `fixture-clicks-dark.png`, `fixture-clicks-light.png`
- `fixture-output-dark.png`, `fixture-output-light.png`, `fixture-pin-dark.png`, `fixture-pin-light.png`, `fixture-voice-dark.png`, `fixture-voice-light.png`
- `gestures-dark.png`, `gestures-light.png`, `keyboard-dark.png`, `keyboard-light.png`, `keystrokes-dark.png`, `keystrokes-light.png`
- `link-error-dark.png`, `link-error-light.png`, `media-empty-dark.png`, `media-empty-light.png`, `muted-dark.png`, `muted-light.png`
- `output-detail-dark.png`, `output-detail-light.png`, `outputs-dark.png`, `outputs-light.png`, `pad-dark.png`, `pad-light.png`
- `paused-dark.png`, `paused-light.png`, `player-dark.png`, `player-light.png`, `players-dark.png`, `players-light.png`
- `presenter-dark.png`, `presenter-light.png`, `presenter-menu-dark.png`, `presenter-menu-light.png`, `ring-dark.png`, `ring-light.png`
- `setup-dark.png`, `setup-light.png`, `tablet-dark.png`, `tablet-full-dark.png`, `tablet-full-light.png`, `tablet-light.png`
- `timer-dark.png`, `timer-light.png`, `tv-dark.png`, `tv-light.png`, `zoom-dark.png`, `zoom-light.png`

**`docs/shots/m5/`**

- `Clipboard-dark.png`, `Clipboard-light.png`, `Digitizer-dark.png`, `Digitizer-light.png`, `FindMyPhone-dark.png`, `FindMyPhone-light.png`
- `MousePad-dark.png`, `MousePad-end-dark.png`, `MousePad-end-light.png`, `MousePad-light.png`, `Mpris-dark.png`, `Mpris-light.png`
- `Notifications-dark.png`, `Notifications-light.png`, `Presenter-dark.png`, `Presenter-light.png`, `RemoteKeyboardIME-dark.png`, `RemoteKeyboardIME-light.png`
- `RunCommand-dark.png`, `RunCommand-light.png`, `SMS-dark.png`, `SMS-light.png`, `Sftp-dark.png`, `Sftp-light.png`
- `Share-dark.png`, `Share-light.png`, `TV-dark.png`, `TV-end-dark.png`, `TV-end-light.png`, `TV-light.png`
- `Telephony-dark.png`, `Telephony-light.png`, `about-dark.png`, `about-light.png`, `acceleration-dark.png`, `acceleration-light.png`
- `add-dark.png`, `add-light.png`, `authors-dark.png`, `authors-light.png`, `blocked-dark.png`, `blocked-light.png`
- `bluetooth-dark.png`, `bluetooth-light.png`, `camera-dark.png`, `camera-light.png`, `camera-settings-dark.png`, `camera-settings-light.png`
- `channels-dark.png`, `channels-light.png`, `devices-dark.png`, `devices-light.png`, `double-dark.png`, `double-light.png`
- `duplicate-dark.png`, `duplicate-light.png`, `edit-dark.png`, `edit-light.png`, `empty-networks-dark.png`, `empty-networks-light.png`
- `export-dark.png`, `export-light.png`, `folder-add-dark.png`, `folder-add-light.png`, `folder-delete-dark.png`, `folder-delete-light.png`
- `folder-edit-dark.png`, `folder-edit-light.png`, `invalid-name-dark.png`, `invalid-name-light.png`, `kde-dark.png`, `kde-light.png`
- `licenses-dark.png`, `licenses-light.png`, `location-dark.png`, `location-light.png`, `name-dark.png`, `name-light.png`
- `networks-dark.png`, `networks-light.png`, `no-picker-dark.png`, `no-picker-light.png`, `notices-dark.png`, `notices-light.png`
- `plugins-dark.png`, `plugins-light.png`, `position-dark.png`, `position-light.png`, `privacy-dark.png`, `privacy-light.png`
- `remove-dark.png`, `remove-light.png`, `restart-dark.png`, `restart-light.png`, `ringtone-dark.png`, `ringtone-light.png`
- `seek-dark.png`, `seek-light.png`, `sensitivity-dark.png`, `sensitivity-light.png`, `settings-dark.png`, `settings-light.png`
- `share-picker-dark.png`, `share-picker-light.png`, `single-dark.png`, `single-light.png`, `stats-dark.png`, `stats-light.png`
- `theme-dark.png`, `theme-light.png`, `threshold-dark.png`, `threshold-light.png`, `triple-dark.png`, `triple-light.png`
- `trusted-dark.png`, `trusted-light.png`, `undo-dark.png`, `undo-light.png`

**`docs/shots/m6/`**

- `about-dark.png`, `about-light.png`, `continue-dark.png`, `continue-light.png`, `control-dark.png`, `control-light.png`
- `controls-dark.png`, `controls-light.png`, `cursor-dark.png`, `cursor-light.png`, `failed-dark.png`, `failed-light.png`
- `ime-dark.png`, `ime-light.png`, `ime-offline-dark.png`, `ime-offline-light.png`, `licenses-dark.png`, `licenses-light.png`
- `notices-dark.png`, `notices-light.png`, `offline-dark.png`, `offline-light.png`, `pair-dark.png`, `pair-light.png`
- `received-dark.png`, `received-light.png`, `resize-dark.png`, `resize-light.png`, `sent-dark.png`, `sent-light.png`
- `shade-dark.png`, `shade-light.png`, `share-dark.png`, `share-light.png`, `switch-dark.png`, `switch-light.png`
- `upload-dark.png`, `upload-light.png`, `widget-config-dark.png`, `widget-config-light.png`, `widget-dark.png`, `widget-light.png`
- `widget-offline-dark.png`, `widget-offline-light.png`, `widget-preview-dark.png`, `widget-preview-light.png`

**`docs/shots/m7/`**

- `about-dark.png`, `about-light.png`, `commands-dark.png`, `commands-light.png`, `device-dark.png`, `device-light.png`
- `discovery-dark.png`, `discovery-light.png`, `nearby-dark.png`, `nearby-light.png`, `pairing-dark.png`, `pairing-light.png`
- `plugin-dark.png`, `plugin-light.png`, `plugins-dark.png`, `plugins-light.png`, `settings-dark.png`, `settings-light.png`

**`src/main/java/app/plait/connect/ui/`**

- `About.kt`, `CommandTools.kt`, `ConnectBridge.kt`, `DeviceActions.kt`, `DeviceScreen.kt`, `DiscoveryScreen.kt`
- `DrawingTools.kt`, `ExternalTools.kt`, `InputTools.kt`, `MediaTools.kt`, `NetworkSettings.kt`, `PluginOptions.kt`
- `Preferences.kt`, `PresenterTools.kt`, `ToolScreen.kt`

**`src/main/res/drawable/`**

- `connect_command.xml`, `connect_widget.xml`

**`src/main/res/mipmap-anydpi-v26/`**

- `connect.xml`

**`src/main/res/mipmap-anydpi-v31/`**

- `connect.xml`

**`src/main/res/mipmap-night-anydpi-v31/`**

- `connect.xml`

**`src/main/res/values/`**

- `connect.xml`, `connect_remote.xml`, `tools.xml`

**`src/main/res/values-night/`**

- `connect_remote.xml`

**`src/main/res/values-night-v31/`**

- `connect_remote.xml`

**`src/main/res/values-v31/`**

- `connect_remote.xml`

**`src/test/java/app/plait/connect/ui/`**

- `DeviceActionsTest.kt`, `LicenseTextTest.kt`, `PairingTest.kt`, `PreferenceXmlTest.kt`
