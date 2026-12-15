<!--
SPDX-FileCopyrightText: 2026 PlaitOS contributors
SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
-->

# Connect · Android UI migration

Review baseline · upstream v1.37.6 (`46dcdb12`). M1 is a static source inventory. M2.01–M2.10, M3.01–M3.16, M4.01–M4.25, M5.01–M5.52 and M6.01–M6.45 implemented. M7.01–M7.02 removed. See [the merge ledger](UPSTREAM-DIFF.md) for verification and exceptions. M7 reviewed all 150 rows. [M6 captures](shots/m6/) include system-hosted surfaces. Rows marked M4 retain that implementation.

## Surface register

IDs are stable acceptance checks. The first digit after M is the delivery milestone. Class names identify source files under `src/main/java/org/kde/kdeconnect` unless noted. Layout, menu and XML stems resolve under `src/main/res`. Compose screen names resolve under `ui/compose/screen` or the named plugin. Android owns permission prompts, pickers, system settings, notification chrome, toasts, controls and chooser chrome. Replace our content, actions, icons and surrounding explanations. Keep received artwork and user data as content. Names describe the v1.37.6 baseline, including deleted files. The last column records the final review. Linked captures show the replacement or its host. They do not imply that every failure branch was reproduced. Source checks identify conditional branches without a separate screenshot. See the [merge ledger](UPSTREAM-DIFF.md) for fixtures, desktop checks and limitations.

### Entry, discovery and pairing

ID | Upstream surface | Entry and visible behavior | Backend or platform boundary | M7 review
---|---|---|---|---
M2.01 | AndroidManifest, mipmap/ic_launcher, ic_launcher_round, ic_launcher_banner and debug overrides | Launcher, overview, splash, app info and large-screen branding | Application label, theme and icon resources only | [launcher](shots/m2/launcher-light.png) · [dark](shots/m2/launcher-dark.png)
M2.02 | MainActivity, activity_main (default and w820dp), nav_header, toolbar | Launcher, tile preferences, device intents and restored task. Drawer, selected peer, add, settings, about and back behavior | DeviceHelper.initializeDeviceId, KdeConnect.devices and list callbacks, BackgroundService.ForceRefreshConnections, saved selection and intent extras | [discovery](shots/m7/discovery-light.png) · [dark](shots/m7/discovery-dark.png)
M2.03 | MainActivity upfront permission launcher | First launch, OS notification and local network grants by API | RequestMultiplePermissions, refresh connections and update permission state | [permission](shots/m2/permission-light.png) · [dark](shots/m2/permission-dark.png)
M2.04 | PairingFragment, devices_list, PairingScreen, PairingViewModel | Add device or overview. Connected, discovered and remembered peers, protocol warnings, duplicate names and empty state | Device list callback, Device.compareProtocolVersion, connectivity observable and TrustedNetworkHelper.isTrustedNetwork | [nearby](shots/m2/nearby-light.png) · [dark](shots/m2/nearby-dark.png)
M2.05 | PairingScreen explanation rows | Missing permission, no Wi-Fi or untrusted network. Retry or open app details | POST_NOTIFICATIONS and ACCESS_LOCAL_NETWORK launchers, reloadAllDevicePlugins or ForceRefreshConnections | [unavailable](shots/m2/unavailable-light.png) · [dark](shots/m2/unavailable-dark.png)
M2.06 | PairingFragment, menu/pairing | Refresh, custom addresses and trusted networks | onRefresh, CustomDevicesActivity and TrustedNetworksActivity results | [settings](shots/m5/settings-light.png) · [dark](shots/m5/settings-dark.png)
M2.07 | DeviceFragment, activity_device, DevicePairingScreen | Select unpaired peer. Request, verification code, pending, cancel, incoming accept or reject, timeout/error and success announcement | Device pairing callbacks, requestPairing, acceptPairing, cancelPairing, hidePairingNotification and backend verification key | [pair](shots/m2/pair-light.png) · [dark](shots/m2/pair-dark.png)
M2.08 | MainActivity.onPairResultFromNotification | Cold or warm notification action, missing peer fallback | Resolve device ID and pair status, acceptPairing or cancelPairing once | [pair](shots/m6/pair-light.png) · [dark](shots/m6/pair-dark.png)
M2.09 | DeviceFragment, DeviceErrorScreen | Lost paired/unpaired peer or missing ID, retry or return | getDevice, isReachable, isPaired, ForceRefreshConnections | [offline](shots/m2/offline-light.png) · [dark](shots/m2/offline-dark.png)
M2.10 | ThemeUtil, KdeTheme, KdeTopAppBar, Buttons, Menus, TextFields and compose/components | Shared window, toolbar, menu, fields, cards, headers and text on migrated screens | Read theme_pref and system appearance, no protocol calls | [settings](shots/m7/settings-light.png) · [dark](shots/m7/settings-dark.png)

### Device and permission routes

M3.01–M3.16 complete. [Light and dark captures](shots/m3/) include labelled fixtures for platform and peer variants. See [M3 verification](UPSTREAM-DIFF.md#m3-verification) for the live desktop checks and the distinction between advertised support and desktop plugin enablement. Device detail keeps the active peer during a disconnect. Opening a previously offline peer from discovery still uses the M2 sheet.

ID | Upstream surface | Entry and visible behavior | Backend or platform boundary | M7 review
---|---|---|---|---
M3.01 | DeviceFragment, PluginsScreen, DeviceViewModel | Paired peer, name, connection, battery charge and mobile signal | Device plugin listener, BatteryPlugin and ConnectivityReportPlugin state | [device](shots/m7/device-light.png) · [dark](shots/m7/device-dark.png)
M3.02 | PluginsScreen and DeviceFragment menu | Enabled media, remote input, TV, presenter, digitizer, commands and file actions. Plugin configuration and unpair | loadedPlugins, getUiButtons, getUiMenuEntries, onClick(Activity), PluginSettingsActivity.createIntent, Device.unpair | [subset](shots/m3/subset-light.png) · [dark](shots/m3/subset-dark.png)
M3.03 | ClipboardPlugin button/menu | Send clipboard when available, one placement per OS version | Existing clipboard action callback and listener | [fixture-feedback](shots/m3/fixture-feedback-light.png) · [dark](shots/m3/fixture-feedback-dark.png)
M3.04 | PingPlugin menu | Send ping | Invoke plugin menu callback | Checked · DeviceAction.Ping resolves the live menu callback
M3.05 | FindRemoteDevicePlugin menu | Ring the other device | Invoke ring callback, distinct from local alarm | Checked · DeviceAction.Ring invokes FindRemoteDevicePlugin
M3.06 | DeviceFragment encryption dialog | Device overflow, local and peer fingerprints and protocol version | SslHelper.getCertificateHash on existing certificates, Device protocol version | [encryption](shots/m3/encryption-light.png) · [dark](shots/m3/encryption-dark.png)
M3.07 | PluginsScreen permission sections | Required and optional gaps for enabled plugins | Device missing-permission collections, isPluginEnabled, permissionExplanationDialog and optionalPermissionExplanationDialog | [permissions](shots/m3/permissions-light.png) · [dark](shots/m3/permissions-dark.png)
M3.08 | AlertDialogFragment, ContactsPlugin | Per-peer contact transfer consent, OK or cancel | Existing callback writes acceptedToTransferContacts and reloads plugins only on consent | [consent](shots/m3/consent-light.png) · [dark](shots/m3/consent-dark.png)
M3.09 | PermissionsAlertDialogFragment, Plugin | Runtime rationale and grant/deny for required or optional grants including contacts, SMS, phone, sharing, notifications and microphone | Plugin permission checks, request launcher and configured reload flag | [runtime](shots/m3/runtime-light.png) · [dark](shots/m3/runtime-dark.png)
M3.10 | StartActivityAlertDialogFragment, NotificationsPlugin, MprisReceiverPlugin | Notification forwarding or local media access missing | Launch notification listener settings, recheck on return | [notifications](shots/m3/notifications-light.png) · [dark](shots/m3/notifications-dark.png)
M3.11 | StartActivityAlertDialogFragment, MouseReceiverPlugin, RemoteKeyboardPlugin | Receive input via accessibility | ACTION_ACCESSIBILITY_SETTINGS and plugin reload | [accessibility](shots/m3/accessibility-light.png) · [dark](shots/m3/accessibility-dark.png)
M3.12 | StartActivityAlertDialogFragment, RemoteKeyboardIMEPlugin | Activate remote keyboard | Input method settings and plugin reload | [ime](shots/m3/ime-light.png) · [dark](shots/m3/ime-dark.png)
M3.13 | StartActivityAlertDialogFragment, SftpPlugin | Native storage access explanation | ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION with package URI | [filesystem](shots/m3/filesystem-light.png) · [dark](shots/m3/filesystem-dark.png)
M3.14 | DeviceSettingsAlertDialogFragment, SftpPlugin | No shared folders configured | PluginSettingsActivity.createIntent with peer and plugin key | [fixture-folders](shots/m3/fixture-folders-light.png) · [dark](shots/m3/fixture-folders-dark.png)
M3.15 | DeviceDisconnectedOverlay | Active tool loses its peer, block unavailable controls and offer recovery | Collect Device.isReachableFlow with lifecycle | [tool-offline](shots/m3/tool-offline-light.png) · [dark](shots/m3/tool-offline-dark.png)

### Remote tools

M4.01–M4.25 complete. Send Keystrokes and Clipboard Floating moved forward from M6 with their original IDs preserved. See the [M4 captures](shots/m4/) and [verification notes](UPSTREAM-DIFF.md#m4-verification) for device coverage and fixture limits. The QS tile, notification actions and widget remain in M6.

ID | Upstream surface | Entry and visible behavior | Backend or platform boundary | M7 review
---|---|---|---|---
M4.01 | MprisActivity, activity_mpris, ExtendedFragmentAdapter | Device media or media notification. Player and output tabs, settings, hardware volume | Resolve device, route VolumeKeyListener to active tab and open plugin settings | [player](shots/m4/player-light.png) · [dark](shots/m4/player-dark.png)
M4.02 | MprisNowPlayingFragment, mpris_now_playing | Player picker, no players, artwork, metadata and elapsed/remaining time | MprisPlugin player list/status handlers, playingPlayer, getPlayerStatus, getAlbumArt and isControlActivityVisible | [players](shots/m4/players-light.png) · [dark](shots/m4/players-dark.png)
M4.03 | MprisNowPlayingFragment, mpris_control | Transport, stop, shuffle, repeat, skip, seek and player volume | MprisPlayer sendPlayPause, sendStop, sendPrevious/Next, sendSetShuffle, sendSetLoopStatus, sendSeek, sendSetPosition, sendSetVolume | [paused](shots/m4/paused-light.png) · [dark](shots/m4/paused-dark.png)
M4.04 | MprisNowPlayingFragment URL menu | Open current media locally at position | getHttpUrl, VideoUrlsHelper.formatUriWithSeek, ACTION_VIEW, sendPause | Checked · MPRIS URL action uses the Android handler
M4.05 | SystemVolumeFragment, system_volume_fragment, SinkItemHolder, list_item_systemvolume | Outputs tab. Select default, mute and adjust each sink | SystemVolumePlugin.requestSinkList, sink listener, sendEnable, sendMute and sendVolume | [outputs](shots/m4/outputs-light.png) · [dark](shots/m4/outputs-dark.png)
M4.06 | MousePadActivity, activity_mousepad, MousePadGestureDetector | Remote input pad, gesture help, clicks, drag, scroll and gyro | MousePadPlugin sendMouseDelta, sendScroll, click, hold/release methods, sensor and preference listeners | [pad](shots/m4/pad-light.png) · [dark](shots/m4/pad-dark.png)
M4.07 | MousePadActivity, menu_mousepad, KeyListenerView, KeyInputConnection | Keyboard, compose, secondary clicks and settings | isKeyboardEnabled, device-bound key connection, Android IME and PluginSettingsActivity | [keyboard](shots/m4/keyboard-light.png) · [dark](shots/m4/keyboard-dark.png)
M4.08 | ComposeSendActivity, ComposeSendScreen | Pad menu, draft text, clear or send | Cached draft preference and MousePadPlugin.sendText | [compose](shots/m4/compose-light.png) · [dark](shots/m4/compose-dark.png)
M4.09 | BigscreenActivity, activity_bigscreen, menu_bigscreen | TV remote, arrows, select, home, back, close and switch to pad | MousePadPlugin directional methods, sendSelect/Home/Back/Close and TV preferences | [tv](shots/m4/tv-light.png) · [dark](shots/m4/tv-dark.png)
M4.10 | BigscreenActivity microphone rationale | Voice action when recognition is available | hasMicPermission, RECORD_AUDIO, RecognizerIntent result to sendText | [fixture-voice](shots/m4/fixture-voice-light.png) · [dark](shots/m4/fixture-voice-dark.png)
M4.11 | PresenterActivity, PresenterScreen, PresenterAppBar | Slides, pointer, fullscreen, exit and hardware key hint | PresenterPlugin.sendPrevious/Next, sendPointer, sendFullscreen, sendEsc, sensors and media session | [presenter](shots/m4/presenter-light.png) · [dark](shots/m4/presenter-dark.png)
M4.12 | PresenterActivity.PresentationTimer | Presenter menu, play, pause, reset and dismiss | Local timer only | [timer](shots/m4/timer-light.png) · [dark](shots/m4/timer-dark.png)
M4.13 | PresenterActivity.ZoomControls | Presenter menu, zoom and dismiss | sendZoomIn and sendZoomOut | [zoom](shots/m4/zoom-light.png) · [dark](shots/m4/zoom-dark.png)
M4.14 | DigitizerActivity, activity_digitizer, DrawingPadView, menu_digitizer | Drawing area, stylus/touch, draw button, fullscreen and settings | DigitizerPlugin.startSession, reportEvent(ToolEvent), endSession and plugin preferences | [tablet](shots/m4/tablet-light.png) · [dark](shots/m4/tablet-dark.png)
M4.15 | RunCommandActivity, RunCommandScreen | Device or foreground action. Commands, empty/setup help and execute | RunCommandPlugin.commandList, add/removeCommandsUpdatedCallback, runCommand | [commands](shots/m7/commands-light.png) · [dark](shots/m7/commands-dark.png)
M4.16 | RunCommandScreen add dialog | Supported peer, request setup and acknowledge instructions | canAddCommand and sendSetupPacket | [setup](shots/m4/setup-light.png) · [dark](shots/m4/setup-dark.png)
M4.17 | RunCommandScreen.OutputCard | Output, no output, stop and clear | Device.canSendPacketType, plugin output state, sendStop and clearOutput | [fixture-output](shots/m4/fixture-output-light.png) · [dark](shots/m4/fixture-output-dark.png)
M4.18 | RunCommandScreen command menu | Copy command URL or pin launcher shortcut | ClipboardManager, ShortcutManagerCompat, commandUrl and Plait terminal shortcut icon | [command-menu](shots/m4/command-menu-light.png) · [dark](shots/m4/command-menu-dark.png)
M4.19 | RunCommandUrlActivity, programmatic TextView | Pinned shortcut, VIEW or NFC NDEF kdeconnect://runcommand. Error for missing, unpaired, offline or disabled peer | Resolve peer and plugin, runCommand by key, success vibration and finish | [link-error](shots/m4/link-error-light.png) · [dark](shots/m4/link-error-dark.png)
M4.20 | FindMyPhoneActivity, activity_find_my_phone | Incoming ring, lock-screen alarm and Found it | FindMyPhonePlugin.startPlaying/startFlashing, hideNotification, stopPlaying/stopFlashing on exit | [ring](shots/m4/ring-light.png) · [dark](shots/m4/ring-dark.png)

### Settings and credits

ID | Upstream surface | Entry and visible behavior | Backend or platform boundary | M7 review
---|---|---|---|---
M5.01 | SettingsFragment, programmatic PreferenceScreen | Main settings, name, appearance, notification, discovery, Bluetooth, logs and plugin guidance | Default SharedPreferences, activity results and summaries | [settings](shots/m7/settings-light.png) · [dark](shots/m7/settings-dark.png)
M5.02 | SettingsFragment deviceNamePref edit dialog | Rename this device, reject blank or invalid input | DeviceHelper.filterDeviceNameInput, persist name and refresh identity via BackgroundService | [name](shots/m5/name-light.png) · [dark](shots/m5/name-dark.png)
M5.03 | SettingsFragment themePref list dialog | System, light or dark | theme_pref, ThemeUtil and PlaitTheme | [theme](shots/m5/theme-light.png) · [dark](shots/m5/theme-dark.png)
M5.04 | SettingsFragment persistentNotificationPref | Persistent visibility or Android channel settings | NotificationHelper and BackgroundService.changePersistentNotificationVisibility before O, channel intent on O+ | [channels](shots/m5/channels-light.png) · [dark](shots/m5/channels-dark.png)
M5.05 | SettingsFragment Bluetooth dialog | Enable switch, rationale, grant or deny | KEY_BLUETOOTH_ENABLED, multiple permission result, ForceRefreshConnections | [bluetooth](shots/m5/bluetooth-light.png) · [dark](shots/m5/bluetooth-dark.png)
M5.06 | SettingsFragment exportLogsPref | Export logs through document picker | CreateFileResultContract, logcat -d and ContentResolver output | [export](shots/m5/export-light.png) · [dark](shots/m5/export-dark.png)
M5.07 | CustomDevicesActivity, CustomDevicesScreen, CustomDevicesViewModel | Discovery settings, saved hosts, latency, delete and undo | getCustomDeviceList, DeviceHost.checkReachable, ping state, persisted delimited addresses and LAN preference listener | [devices](shots/m5/devices-light.png) · [dark](shots/m5/devices-dark.png)
M5.08 | CustomDevicesScreen.AddEditDeviceDialog | Add/edit address, invalid and duplicate errors | DeviceHost.toDeviceHostOrNull and view model save | [duplicate](shots/m5/duplicate-light.png) · [dark](shots/m5/duplicate-dark.png)
M5.09 | TrustedNetworksActivity, trusted_network_list | Discovery settings, allow all, empty/list, add current SSID | TrustedNetworkHelper.allNetworksAllowed, trustedNetworks, getCurrentSSID and refresh on return | [networks](shots/m5/networks-light.png) · [dark](shots/m5/networks-dark.png)
M5.10 | TrustedNetworksActivity location dialog | SSID unavailable without location permission | ACCESS_FINE_LOCATION result and retry | [location](shots/m5/location-light.png) · [dark](shots/m5/location-dark.png)
M5.11 | TrustedNetworksActivity delete dialog | Select network and confirm removal | Update trustedNetworks | [remove](shots/m5/remove-light.png) · [dark](shots/m5/remove-dark.png)
M5.12 | PluginSettingsActivity, activity_plugin_settings, PluginSettingsListFragment, PluginPreference, preference_with_button, preference_widget_material_switch | Device plugins, sorted switches and separate settings affordance | PluginFactory.sortPluginList(supportedPlugins), isPluginEnabled, setPluginEnabled, getPluginIncludingWithoutPermissions | [plugins](shots/m7/plugins-light.png) · [dark](shots/m7/plugins-dark.png)
M5.13 | PluginSettingsListFragment stats dialog | Plugin list info action, selectable stats | DeviceStats.getStatsForDevice | [stats](shots/m5/stats-light.png) · [dark](shots/m5/stats-dark.png)
M5.14 | PluginSettingsFragment | Plugin detail from list, IME or tool, scope and options with descriptions on the list | Plugin.getSettingsFragment, hasSettings, sharedPreferencesName and existing preference defaults | [Clipboard](shots/m5/Clipboard-light.png) · [dark](shots/m5/Clipboard-dark.png)
M5.15 | ClipboardPlugin, clipboardplugin_preferences | Clipboard settings, skip sensitive content | Per-device plugin.preferences | [Clipboard](shots/m5/Clipboard-light.png) · [dark](shots/m5/Clipboard-dark.png)
M5.16 | DigitizerPlugin, digitizer_preferences | Draw button visibility and side choice | App-wide preferences read by DigitizerActivity | [Digitizer](shots/m5/Digitizer-light.png) · [dark](shots/m5/Digitizer-dark.png)
M5.17 | FindMyPhoneSettingsFragment, findmyphoneplugin_preferences | Ringtone summary, picker and flashlight switch | RingtoneManager picker URI, CAMERA permission and app-wide preferences | [FindMyPhone](shots/m5/FindMyPhone-light.png) · [dark](shots/m5/FindMyPhone-dark.png)
M5.18 | MousePadPlugin, mousepadplugin_preferences | Tap mappings, sensitivity, acceleration, direction, scroll, gyro, buttons, drag, keystrokes, safe auto-send and keyboard | App-wide choice, slider and switch values consumed by pad and share target | [MousePad](shots/m5/MousePad-light.png) · [dark](shots/m5/MousePad-dark.png)
M5.19 | MousePadPlugin, mousepadplugin_preferences_tv | TV back, home, close and hide mouse switches | App-wide preferences, TV-specific options | [TV](shots/m5/TV-light.png) · [dark](shots/m5/TV-dark.png)
M5.20 | MprisPlugin, mprisplugin_preferences | Seek interval choice, notification, continue watching and volume keys | App-wide preferences used by player and media session | [Mpris](shots/m5/Mpris-light.png) · [dark](shots/m5/Mpris-dark.png)
M5.21 | NotificationsSettingsFragment, notificationsplugin_preferences | Screen-off only switch | NotificationsPlugin preferences | [Notifications](shots/m5/Notifications-light.png) · [dark](shots/m5/Notifications-dark.png)
M5.22 | NotificationsSettingsFragment, fragment_notification_filter | Search installed/profile apps, toggle all or individual | PackageManager, LauncherApps, AppDatabase.allEnabled and setEnabled | [Notifications](shots/m5/Notifications-light.png) · [dark](shots/m5/Notifications-dark.png)
M5.23 | NotificationsSettingsFragment, popup_notificationsfilter | Tap the app row for privacy options | Select package for privacy, collapse redundant one-item menu into direct sheet | [privacy](shots/m5/privacy-light.png) · [dark](shots/m5/privacy-dark.png)
M5.24 | NotificationsSettingsFragment, privacy_options | Block contents and images dialog | AppDatabase.getPrivacy/setPrivacy per package | [blocked](shots/m5/blocked-light.png) · [dark](shots/m5/blocked-dark.png)
M5.25 | PresenterPlugin, presenterplugin_preferences | Hardware volume keys and pointer sensitivity | App-wide preferences and presenter listener | [Presenter](shots/m5/Presenter-light.png) · [dark](shots/m5/Presenter-dark.png)
M5.26 | RemoteKeyboardIMEPlugin, remotekeyboardplugin_preferences | Editing-only input | App-wide remote keyboard preference | [RemoteKeyboardIME](shots/m5/RemoteKeyboardIME-light.png) · [dark](shots/m5/RemoteKeyboardIME-dark.png)
M5.27 | RunCommandPlugin, runcommand_preferences | Command name versus text in device controls | App-wide set_runcommand_name_as_title | [RunCommand](shots/m5/RunCommand-light.png) · [dark](shots/m5/RunCommand-dark.png)
M5.28 | SftpSettingsFragment, StoragePreference, preference_checkbox, sftpplugin_preferences | SAF folder list and add, conditional on native FS support | Per-peer SftpPlugin.StorageInfo list, serialize/unserialize and reload | [folder-add](shots/m5/folder-add-light.png) · [dark](shots/m5/folder-add-dark.png)
M5.29 | StoragePreferenceDialogFragment, fragment_storage_preference_dialog | Add/edit name and tree, blank or duplicate validation | Document tree result, persist URI grants and update storage list | [folder-edit](shots/m5/folder-edit-light.png) · [dark](shots/m5/folder-edit-dark.png)
M5.30 | SftpSettingsFragment, sftp_settings_action_mode | Select and delete shares | Release unused URI permissions, save and reload plugins | [folder-delete](shots/m5/folder-delete-light.png) · [dark](shots/m5/folder-delete-dark.png)
M5.31 | ShareSettingsFragment, shareplugin_preferences | Custom destination, folder picker and completion notification | OpenDocumentTree, persist grant, app-wide destination and fallback directory | [Share](shots/m5/Share-light.png) · [dark](shots/m5/Share-dark.png)
M5.32 | SMSPlugin, smsplugin_preferences | Group MMS, long text MMS and conversion threshold choice | App-wide SMS preferences | [SMS](shots/m5/SMS-light.png) · [dark](shots/m5/SMS-dark.png)
M5.33 | TelephonyPlugin, telephonyplugin_preferences | Blocked number text dialog | App-wide telephony_blocked_numbers | [Telephony](shots/m5/Telephony-light.png) · [dark](shots/m5/Telephony-dark.png)
M5.34 | AboutFragment, AboutScreen, ApplicationAboutData | About, version, copy, authors, website, source, bugs, donation and credits | BuildConfig, AboutData/AboutPerson, clipboard and external links. Label upstream links explicitly | [about](shots/m6/about-light.png) · [dark](shots/m6/about-dark.png)
M5.35 | AboutKDEActivity, AboutKDEScreen | About → KDE credits, community, report, join and support | Local HTML and external links | [kde](shots/m5/kde-light.png) · [dark](shots/m5/kde-dark.png)
M5.36 | LicensesActivity, LicensesScreen, LicensesEvent | About → licences, readable text, jump to top/end | Generated R.raw.license from generateLicenseReport plus upstream GPL and copyright notices | [licenses](shots/m6/licenses-light.png) · [dark](shots/m6/licenses-dark.png)
M7.01 | EasterEggActivity, EasterEggScreen | Hidden About interaction | Remove trigger, activity and assets, no backend calls | Removed activity, trigger, screen and assets

### Preference dialogs and shared list presentation

ID | Upstream surface | Entry and visible behavior | Backend or platform boundary | M7 review
---|---|---|---|---
M5.43 | digitizer_preferences ListPreference | Draw button position | Write digitizer_preference_key_draw_button_side | [position](shots/m5/position-light.png) · [dark](shots/m5/position-dark.png)
M5.44 | mousepadplugin_preferences ListPreference | Single-tap assignment | Write mousepad_single_tap_key | [single](shots/m5/single-light.png) · [dark](shots/m5/single-dark.png)
M5.45 | mousepadplugin_preferences ListPreference | Double-tap assignment | Write mousepad_double_tap_key | [double](shots/m5/double-light.png) · [dark](shots/m5/double-dark.png)
M5.46 | mousepadplugin_preferences ListPreference | Triple-tap assignment | Write mousepad_triple_tap_key | [triple](shots/m5/triple-light.png) · [dark](shots/m5/triple-dark.png)
M5.47 | mousepadplugin_preferences ListPreference | Pointer sensitivity | Write mousepad_sensitivity_key | [sensitivity](shots/m5/sensitivity-light.png) · [dark](shots/m5/sensitivity-dark.png)
M5.48 | mousepadplugin_preferences ListPreference | Pointer acceleration profile | Write mousepad_acceleration_profile_key | [acceleration](shots/m5/acceleration-light.png) · [dark](shots/m5/acceleration-dark.png)
M5.49 | mprisplugin_preferences ListPreference | Seek time interval | Write mpris_time_key | [seek](shots/m5/seek-light.png) · [dark](shots/m5/seek-dark.png)
M5.50 | smsplugin_preferences ListPreference | Long message conversion threshold | Write convert_to_mms_after | [threshold](shots/m5/threshold-light.png) · [dark](shots/m5/threshold-dark.png)
M5.51 | FindMyPhoneSettingsFragment ringtone result | Choose or cancel system ringtone | RingtoneManager.EXTRA_RINGTONE_PICKED_URI and plugin preferences | [ringtone](shots/m5/ringtone-light.png) · [dark](shots/m5/ringtone-dark.png)
M5.52 | ShareSettingsFragment destination result | Choose or cancel system folder | OpenDocumentTree and takePersistableUriPermission | [share-picker](shots/m5/share-picker-light.png) · [dark](shots/m5/share-picker-dark.png)
M6.45 | PeerPicker replaces ui/list/ListAdapter, DeviceItem, SectionItem | Device and section rows in keystroke and widget pickers | Bind peer name/icon and selection callback | [widget-config](shots/m6/widget-config-light.png) · [dark](shots/m6/widget-config-dark.png)
M7.02 | list_item_plugin_header | Legacy header layout without a live binding found | Delete after reference check | Removed unused header, no binding or XML callers

### Android integrations and notifications

ID | Upstream surface | Entry and visible behavior | Backend or platform boundary | M7 review
---|---|---|---|---
M6.01 | ShareActivity, activity_share, ShareScreen, menu/refresh | SEND or SEND_MULTIPLE, peer chooser, empty, offline URL and refresh | Device list callback, ForceRefreshConnections, isPluginEnabled, IntentHelper.parseIntentUrls, SharePlugin.share once or persist queued URL set | [share](shots/m6/share-light.png) · [dark](shots/m6/share-dark.png)
M6.02 | ShareChooserTargetService | Legacy direct-share chooser targets | Filter paired reachable share-enabled peers, supply ShareActivity.EXTRA_DEVICE_ID | Checked · Legacy chooser service retained for pre-Q Android
M6.03 | SharePlugin, xml/shortcuts (main and debug) | Dynamic direct-share peer targets and disabled label | ShortcutManagerCompat, device ID, existing category, MainActivity launcher intent and ShareActivity share-target mapping | Checked · SharePlugin publishes per-peer shortcuts with Plait glyphs
M6.04 | SendFileActivity | Device or notification, Android multiple file picker, cancellation | ACTION_GET_CONTENT, SharePlugin.sendFiles on worker, retain activity until URI streams open | Checked · System picker opened from notification, grants retained until streams open
M6.05 | SharePlugin and CompositeReceiveFileJob | Incoming URL or auto-open file, Android handler or fallback | ACTION_VIEW, IntentHelper, FileProvider URI and read grant | [received](shots/m6/received-light.png) · [dark](shots/m6/received-dark.png)
M6.06 | **Delivered in M4** · SendKeystrokesToHostActivity, activity_sendkeystrokes, list_item_category, list_item_device_entry | SEND text/x-keystrokes, review/edit and select host or safe immediate delivery | Preference gates, SafeTextChecker, single reachable peer check, list callback and MousePadPlugin.sendText | [keystrokes](shots/m4/keystrokes-light.png) · [dark](shots/m4/keystrokes-dark.png)
M6.07 | ClipboardTileService | Quick Settings tile, availability and tap | Paired reachable devices, startActivityAndCollapse with ClipboardFloatingActivity | Checked · System tile launched ClipboardFloatingActivity
M6.08 | **Delivered in M4** · ClipboardFloatingActivity, activity_clipboard_floating | Tile or foreground action, transparent focus window | ClipboardListener.instance.onClipboardChanged on focus, optional confirmation, finish | Checked · Transparent focus host, no independent screen
M6.09 | RunCommandWidgetConfigActivity, widget_remote_command_plugin_dialog, DeviceItem | New widget/title tap, paired picker and empty state | Save peer per EXTRA_APPWIDGET_ID, updateAppWidget and return result or cancellation | [widget-config](shots/m6/widget-config-light.png) · [dark](shots/m6/widget-config-dark.png)
M6.10 | RunCommandWidgetProvider, remotecommandplugin_widget, widget_remotecommandplugin | Widget preview, title, missing peer, offline, disabled or empty list | AppWidgetManager, load/delete widget preferences, title configuration intent and RemoteViews adapter | [widget](shots/m6/widget-light.png) · [dark](shots/m6/widget-dark.png)
M6.11 | CommandsRemoteViewsService and RunCommandWidgetDataProvider, list_item_entry | Widget command rows and tap | commandList, fill-in intent to provider, resolve plugin and runCommand | [widget-offline](shots/m6/widget-offline-light.png) · [dark](shots/m6/widget-offline-dark.png)
M6.12 | RunCommandControlsProviderService | Android device controls, list, state, launch and execute | Cached commands, live plugin, StatelessTemplate, status responses, runCommand and pending intent | [control](shots/m6/control-light.png) · [dark](shots/m6/control-dark.png)
M6.13 | RemoteKeyboardService, remotekeyboardplugin_method and remotekeyboardplugin_keyboard | IME picker and keyboard strip. Hide, settings, switch IME, connection indicator | RemoteKeyboardIMEPlugin.acquireInstances/releaseInstances, notifyKeyboardState, isConnected, requestHideSelf, showInputMethodPicker, plugin settings or overview | [ime](shots/m6/ime-light.png) · [dark](shots/m6/ime-dark.png)
M6.14 | KdeConnectAccessibilityService, mouse_receiver_service (base and v34), mouse_receiver_cursor | Android accessibility listing, remote cursor and pressed state | Existing service overlay and gesture handling, change visuals only | [cursor](shots/m6/cursor-light.png) · [dark](shots/m6/cursor-dark.png)
M6.15 | NotificationReceiver and manifest | Android notification access listing for forwarding and media | Existing NotificationListenerService binding and enabled check | Checked · Merged service declaration and notification listener permission
M6.16 | Debug QuitActivity, debug xml/shortcuts, ic_quit_shortcut | Long-press launcher, Quit in debug only | Stop BackgroundService, remove task and exit debug process | Checked · Debug-only shortcut and QuitActivity in merged debug variant
M6.17 | NotificationHelper.initializeChannels | Android notification settings, localized names and descriptions | Preserve all ten IDs below, importance, grouping and user overrides | Checked · Ten IDs unchanged, see M6 channel checks
M6.18 | BackgroundService foreground notification | persistent · no peers or connected names, tap to open, conditional clipboard, files and commands | Existing connection listener, MainActivity, ClipboardFloatingActivity, SendFileActivity and RunCommandActivity pending intents | [shade](shots/m6/shade-light.png) · [dark](shots/m6/shade-dark.png)
M6.19 | Device.displayPairingNotification | default · incoming name and verification code, open, accept and reject | Existing MainActivity device and pair-status extras, hidePairingNotification | [pair](shots/m6/pair-light.png) · [dark](shots/m6/pair-dark.png)
M6.20 | PingPlugin | default · peer ping or message, tap to open | NotificationManager, MainActivity and notification permission fallback | Checked · Desktop ping opened MainActivity
M6.21 | ReceiveNotificationsPlugin | receive · mirrored app, text, optional image and silent state | Existing tagged local-only notify/cancel and MainActivity intent | [shade](shots/m6/shade-light.png) · [dark](shots/m6/shade-dark.png)
M6.22 | IntentHelper.startActivityFromBackgroundOrCreateNotification | highpriority · tap to open when background launch restricted | Original destination pending intent including full-screen flag | [shade](shots/m6/shade-light.png) · [dark](shots/m6/shade-dark.png)
M6.23 | FindMyPhonePlugin, FindMyPhoneReceiver | highpriority · ongoing found alert, full-screen and dismissal | Preserve activity versus ACTION_FOUND_IT broadcast branches, stopPlaying and stopFlashing | Checked · Desktop ring dismissed via notification tap
M6.24 | MprisMediaSession, MprisMediaNotificationReceiver | media_control · lock screen, compact/expanded metadata, art, previous, play/pause, next, open and dismiss | MediaSession playback state, transport receiver, volume provider, MprisActivity and delete intent | [continue](shots/m6/continue-light.png) · [dark](shots/m6/continue-dark.png)
M6.25 | MprisPlugin | continuewatching · timed resume suggestion | VideoUrlsHelper seek URI and browser pending intent | [continue](shots/m6/continue-light.png) · [dark](shots/m6/continue-dark.png)
M6.26 | ReceiveNotification, ShareBroadcastReceiver | filetransfer · incoming progress and cancel | CompositeReceiveFileJob progress and cancel by job ID | Checked · Live receive job cancelled and partial file removed
M6.27 | ReceiveNotification | filetransfer_complete · completion, no handler, image preview, open or reshare | setFinished, setURI, FileProvider or content URI, read grant and chooser | [received](shots/m6/received-light.png) · [dark](shots/m6/received-dark.png)
M6.28 | ReceiveNotification | filetransfer_error · failed download | setFailed and failed count from receive job | Checked · ReceiveNotification failure branch shares the transfer error channel
M6.29 | UploadNotification, ShareBroadcastReceiver | filetransfer_upload · outgoing progress and cancel | CompositeUploadFileJob progress and job cancellation | [upload](shots/m6/upload-light.png) · [dark](shots/m6/upload-dark.png)
M6.30 | UploadNotification | filetransfer_upload · outgoing completion | setFinished and pre-O notification preference | [sent](shots/m6/sent-light.png) · [dark](shots/m6/sent-dark.png)
M6.31 | UploadNotification | filetransfer_error · failed upload | setFailed from upload job | [failed](shots/m6/failed-light.png) · [dark](shots/m6/failed-dark.png)

### Transient feedback

Keep one message for each event. Use PlaitSnackbar or inline validation when a screen remains visible. Background or finishing contexts can use Android text toasts with Connect wording and the app icon. No custom toast windows.

ID | Upstream host | Entry and message | Trigger | M7 review
---|---|---|---|---
M3.16 | ClipboardPlugin | Device clipboard sent | propagateClipboard after reading primary clip | [fixture-feedback](shots/m3/fixture-feedback-light.png) · [dark](shots/m3/fixture-feedback-dark.png)
M4.21 | MousePadActivity | Keyboard unavailable from keyboard or compose | isKeyboardEnabled false | Checked · MousePadActivity checks peer keyboard support
M4.22 | ComposeSendActivity | Peer unavailable on send | Device reachability | Checked · ComposeSendActivity checks reachability
M4.23 | MprisNowPlayingFragment | Cannot open URL | Missing handler or launch failure | Checked · MPRIS missing-handler branch
M4.24 | SinkItemHolder | Long press or Info opens the full sink name sheet | Sink.name | [output-detail](shots/m4/output-detail-light.png) · [dark](shots/m4/output-detail-dark.png)
M4.25 | RunCommandActivity | Command link copied | Clipboard write | Checked · Command menu copies the URL
M5.37 | SettingsFragment | Inline name validation | Blank name rejected | [invalid-name](shots/m5/invalid-name-light.png) · [dark](shots/m5/invalid-name-dark.png)
M5.38 | SettingsFragment | No file browser for logs | Document launcher failure | [no-picker](shots/m5/no-picker-light.png) · [dark](shots/m5/no-picker-dark.png)
M5.39 | CustomDevicesScreen | Deleted host snackbar with undo | CustomDevicesViewModel restore and persist | [undo](shots/m5/undo-light.png) · [dark](shots/m5/undo-dark.png)
M5.40 | FindMyPhoneSettingsFragment | Camera explanation sheet | Flashlight permission request | [camera](shots/m5/camera-light.png) · [dark](shots/m5/camera-dark.png)
M5.41 | FindMyPhoneSettingsFragment | App settings sheet for camera | Permission denial path | [camera-settings](shots/m5/camera-settings-light.png) · [dark](shots/m5/camera-settings-dark.png)
M5.42 | AboutScreen | Version copied | Clipboard write | Checked · About version click writes to clipboard
M6.32 | PingPlugin | Incoming ping text | POST_NOTIFICATIONS unavailable | Checked · PingPlugin permission fallback uses system toast
M6.33 | **Delivered in M4** · ClipboardFloatingActivity | Clipboard sent | KEY_SHOW_TOAST on focus | Checked · Focus host checks KEY_SHOW_TOAST
M6.34 | SendFileActivity | No file browser | Picker launch failure | Checked · SendFileActivity catches missing document picker
M6.35 | ShareActivity | Unknown device | getDevice missing | Checked · ShareActivity handles stale device IDs
M6.36 | ShareActivity | Peer unreachable | Offline non-URL share | Checked · ShareActivity handles disconnect before non-URL dispatch
M6.37 | ShareActivity | Delivery deferred | URL set stored | [offline](shots/m6/offline-light.png) · [dark](shots/m6/offline-dark.png)
M6.38 | SharePlugin | Received text saved | ClipboardManager.setPrimaryClip | Checked · SharePlugin clipboard write and confirmation
M6.39 | **Delivered in M4** · SendKeystrokesToHostActivity | Keystrokes disabled | Preference check | Checked · Keystroke preference rejection
M6.40 | **Delivered in M4** · SendKeystrokesToHostActivity | Wrong data | MIME check | Checked · Keystroke MIME guard
M6.41 | **Delivered in M4** · SendKeystrokesToHostActivity | Sent confirmation | sendText, avoid echoing sensitive text in new copy | Checked · Keystroke completion uses tool_sent
M6.42 | RemoteKeyboardService | No connection | Settings with zero instances or disconnected status key | [ime-offline](shots/m6/ime-offline-light.png) · [dark](shots/m6/ime-offline-dark.png)
M6.43 | RemoteKeyboardService | Multiple connections | Settings with several instances | Checked · IME settings branch for multiple connections
M6.44 | RemoteKeyboardService | Connected | Status key and isConnected | [ime](shots/m6/ime-light.png) · [dark](shots/m6/ime-dark.png)

## Navigation and layout

- **Devices → Device → Plugins → Plugin settings.** Launch to one list with connected, discovered and remembered sections. Notification links may open a specific peer. Back returns to Devices. Keep only title, back and rare actions at the top. The bottom strip holds refresh and Settings. Discovery warnings lead directly to their fix. Settings owns custom addresses and trusted networks, with no second discovery menu.
- Select an unpaired row to open a PlaitSheet showing the peer and backend verification code when available. Keep request, cancel or accept/reject at the bottom according to state. Incoming notification actions work without opening a second sheet.
- On a paired device show connectivity and permissions above a bottom-aligned, scrollable grid of PlaitActionTile controls. Offer Send files, Remote input, Media and Commands first when supported. Remaining capabilities include TV, presenter, digitizer, send clipboard, ping and Ring device. Show each callback once. Plugins leads to configuration only. Fingerprints and unpair are rare overflow actions.
- Media transport, mouse buttons/keyboard, slide controls, command actions and alarm dismissal stay low. TV controls preserve D-pad focus. External shares open a destination sheet. Ring device sends a request to the peer. An incoming request opens the local alarm even over the lock screen when Android permits it.
- Settings → local identity, appearance, connectivity, notifications, logs and About → KDE credits or licences. Use PlaitTopBar, PlaitBottomStrip, ListRow, SettingsGroup, SettingsRow, SwitchRow, PlaitChoiceRow, PlaitSlider, PlaitTextField, PlaitScrollSheet and Plait buttons. At 448 × 997 dp (1008 × 2244 px), inset actions above gestures and the IME, scroll long bodies and keep the last row reachable. Check font scaling, landscape, wide windows, TalkBack labels and focus.
- Apply PlaitTheme for system/light/dark and wallpaper colors with its own fallback. Use only PlaitIcon or generated ps_* resources. Candidate mappings include devices, radar, verified_user, folder_shared, mouse, keyboard, music, terminal, slideshow, markup, notifications_active, paste and network_ping. Use text for uncommon actions. For RemoteViews and service windows use Plait resources/tokens and supported Android primitives. Keep system templates for notifications, controls and tiles. Never rasterize Compose screens into widgets.

## Integration seam

1. Add `app.plait.connect.ui` in the existing module. A small `ConnectBridge` wraps `KdeConnect.getInstance()`, keyed add/removeDeviceListChangedCallback, getDevice and getDevicePlugin. Observe only while started, dispatch callback snapshots on main and unregister on stop/disposal. Store IDs and route state across recreation. Re-resolve live peers/plugins before actions and disable stale controls. Observe Device.isReachableFlow, add/removePairingCallback and add/removePluginsChangedListener. Use the existing BackgroundService.Start and ForceRefreshConnections entry points and connectivity observation. No new service, socket, polling loop, packet builder or trust storage.
2. Retain manifest class names as thin hosts for external intents and upstream plugin references. MainActivity owns the route stack and consumes onCreate/onNewIntent extras once. Use the existing fragment manager for temporary destinations and dialog contracts. Leave untouched destinations reachable until their replacement lands. A single action adapter maps plugin key and action identity to Plait presentation, retains availability/order and invokes the original callback. Never dispatch by translated label. Reuse plugin handlers and teardown for media, sensor, stylus, key and widget lifetimes.
3. Keep the four upstream dialog builder contracts. Render a shared Plait sheet in their host, preserving callbacks, cancellation, permission results and reload behavior. Resolve peer and plugin again after recreation. Keep PluginSettingsFragment factory signatures and XML IDs as metadata. Read their keys, choices, dependencies, types and defaults into Plait controls without displaying Preference widgets. Use plugin.preferences and sharedPreferencesName as the authority for app, plugin and device scope. Special settings retain destination/storage helpers and existing grant lifetimes. Keep SettingsFragment.KEY_BLUETOOTH_ENABLED and CustomDevicesActivity.getCustomDeviceList, preference key and delimiter because BluetoothLinkProvider and LanLinkProvider import them.
4. Keep the namespace `org.kde.kdeconnect_tp` for R and BuildConfig and all upstream backend packages. Set applicationId `app.plait.connect`, retain debug suffix `.debug`, versionName `0.1.0` and debug suffix `-debug`. Keep existing debug.keystore confined to debug and release unsigned. New app ID means a separate sandbox and fresh pairing. Never migrate private keys. Preserve protocol identifiers, URL scheme, intent extras, exported flags, channel IDs, preferences and widget keys. Replace two hard-coded package assumptions in M2, using the running package for FileProvider authority and self-notification filtering.
5. Link the sibling via `includeBuild("../plait-design")`. The original module substitution proposal failed the AGP version check. M2 consumes its matching variant AAR through Gradle instead. See the merge ledger. Plait Design declares minSdk 24 against upstream 23. API 24 approved and implemented. Keep compile/target 37. Do not bypass manifest checks. Keep legacy dependencies during coexistence. In M7 remove material-icons-core and constraintlayout-compose and their catalog entries. Remove google-android-material once Material XML parents, DynamicColors, dialogs, widgets, DrawingPadView and overlay imports are gone. Verify actual debug/release dependency graphs and report direct removals and any transitive survivors. No dependencies removed in M1.

```kotlin
includeBuild("../plait-design")
```

## Delivery gates

Before each milestone uses a glyph, check its exact name against `../plait-design/design/icons.txt`. Use text or ask for an addition if missing. Each milestone ends with `./gradlew assembleDebug` and `./gradlew testDebugUnitTest`, installation on Android 16 AVD `plait36`, and personal review of light and dark screenshots for every changed screen and sheet under `docs/shots/m<n>/`. Include system entry points and transient states where reproducible. Record any unavailable hardware, OS-specific branch or peer scenario explicitly. Use debug-only fixtures for visual states if necessary and identify them separately from real interoperability tests. Report changed paths, results and completed register IDs. Stop for review without committing.

Milestone | Buildable increment | Additional checks
---|---|---
M2 | Identity, design link, launcher, discovery, pairing and error states. Keep current paired detail and settings as reachable destinations | Cold/warm intents, permission denial, pair in both directions with KDE Connect, reject, timeout, rotate, reconnect and check ID-dependent paths
M3 | Replace device detail, action mapping, permission sheets and disconnected overlay. Existing tool activities still handle launches | Capability subsets, missing plugin, consent cancellation, offline transition, encryption info and unpair
M4 | Replace remote tools, command links and alarm in place | Peer transport and volume, keyboard/gyro/stylus, stop output, shortcut, lock screen and cleanup after disconnect
M5 | Replace global and plugin settings, network management, About and licences | Restart and compare per-peer versus global values, denied grants, undo, privacy, storage revocation, credits and generated notices
M6 | Implemented · Replace external entry points, notifications, IME, cursor, widgets, controls and share targets | Single/multiple URI grants, offline URL queue, cancellation, all channels and actions, widget resize/reconfigure, IME switch and tile
M7 | Complete · Remove orphan UI, easter egg, assets and dependencies. Finalize docs/UPSTREAM-DIFF.md | Repeat full register, inspect merged manifests and dependency reports, scan translations/icons and validate unsigned release build, compare backend diff to baseline

Maintain `docs/UPSTREAM-DIFF.md` from M2 onward with each changed upstream path, rationale and test. At M7 reconcile with `git diff --name-status 46dcdb12` and untracked files. For upgrades, begin from a clean reviewed branch, fetch upstream tags, compare old and candidate manifests, plugins, resources and build files, then merge the new tag on an integration branch. Preserve upstream protocol/security changes, reapply only documented host and identity seams, inventory any new surfaces, rerun all gates against desktop and Android peers and record the new tag and exceptions before review.

Use **Connect** throughout, including debug branding and translated resources. About must say **Works with KDE Connect** and distinguish KDE authors, links and licence from fork credits. Keep COPYING, LICENSES/, upstream attribution and generated dependency notices. Add PlaitOS contributors copyright and matching SPDX headers to new source and resource files. No new key or release signing configuration.

## Review decisions

M2 review approved minSdk 24 and the Material Symbols Rounded glyphs `arrow_selector_tool` for the M6 accessibility cursor and `volume_off` for muted outputs in M4. Both are generated in Plait Design. Neither is used by M2.

## Original M1 path forecast

See the [reconciled paths](UPSTREAM-DIFF.md#reconciled-paths) for the final set. This is the original proposed edit/delete set pinned to the baseline. Each directory below is relative to the repository root. Every listed basename is literal. Grouping by directory keeps the resource variants explicit. This is a forecast, not a request to rewrite unchanged files. The actual merge ledger will record only paths changed.

- Build and identity cover composite linking, debug branding and app ID. Resource changes replace launcher and shortcut artwork, then retire old layouts, menus, transitions, styles and drawables. Keep preference XML as non-rendered schema. Audit localized strings for self-branding, preserving legitimate upstream credits and references to other devices.
- UI files become thin entry hosts or are retired once their last caller moves. Preserve reusable state, data and input logic. The notification and shortcut builders can keep their resource IDs through Android drawable aliases to Plait resources. This avoids modifying Device, DeviceInfo, BackgroundService, NotificationHelper, IntentHelper and plugin action factories. Only upload/download builders need direct replacement of framework status icons. The tile and listener inherit manifest/resource changes.
- The two identity exceptions are NotificationsPlugin.kt (self-filter) and CompositeReceiveFileJob.kt (URI authority). Keep packet processing intact. No planned changes in backends, helpers, base, security, Plugin.kt or PluginFactory.kt. Keep the existing service implementation for input and replace only the remote keyboard view and accessibility cursor resources.

**`.`**

`build.gradle.kts`, `settings.gradle.kts`

**`gradle`**

`libs.versions.toml`

**`src/debug/res/drawable`**

`ic_quit_shortcut.xml`

**`src/debug/res/mipmap-anydpi-v26`**

`ic_launcher.xml`, `ic_launcher_banner.xml`, `ic_launcher_round.xml`

**`src/debug/res/values-en-rGB`**

`strings.xml`

**`src/debug/res/values`**

`strings.xml`

**`src/debug/res/xml`**

`shortcuts.xml`

**`src/main`**

`AndroidManifest.xml`

**`src/main/java/org/kde/kdeconnect/plugins/clipboard`**

`ClipboardFloatingActivity.kt`

**`src/main/java/org/kde/kdeconnect/plugins/digitizer`**

`DigitizerActivity.kt`, `DrawingPadView.kt`

**`src/main/java/org/kde/kdeconnect/plugins/findmyphone`**

`FindMyPhoneActivity.kt`, `FindMyPhoneSettingsFragment.kt`

**`src/main/java/org/kde/kdeconnect/plugins/mousepad`**

`BigscreenActivity.kt`, `ComposeSendActivity.kt`, `MousePadActivity.kt`, `SendKeystrokesToHostActivity.kt`

**`src/main/java/org/kde/kdeconnect/plugins/mpris`**

`ExtendedFragmentAdapter.kt`, `MprisActivity.kt`, `MprisNowPlayingFragment.kt`, `VolumeKeyListener.kt`

**`src/main/java/org/kde/kdeconnect/plugins/notifications`**

`NotificationsPlugin.kt`, `NotificationsSettingsFragment.kt`

**`src/main/java/org/kde/kdeconnect/plugins/presenter`**

`PresenterActivity.kt`

**`src/main/java/org/kde/kdeconnect/plugins/remotekeyboardime`**

`RemoteKeyboardService.kt`

**`src/main/java/org/kde/kdeconnect/plugins/runcommand`**

`RunCommandActivity.kt`, `RunCommandScreen.kt`, `RunCommandUrlActivity.kt`, `RunCommandWidgetConfigActivity.kt`, `RunCommandWidgetDataProvider.kt`, `RunCommandWidgetProvider.kt`

**`src/main/java/org/kde/kdeconnect/plugins/sftp`**

`SftpSettingsFragment.kt`, `StoragePreference.kt`, `StoragePreferenceDialogFragment.kt`

**`src/main/java/org/kde/kdeconnect/plugins/share`**

`CompositeReceiveFileJob.kt`, `ReceiveNotification.kt`, `SendFileActivity.kt`, `ShareActivity.kt`, `ShareSettingsFragment.kt`, `UploadNotification.kt`

**`src/main/java/org/kde/kdeconnect/plugins/systemvolume`**

`ItemGapDecoration.kt`, `SinkItemCallback.kt`, `SinkItemHolder.kt`, `SystemVolumeFragment.kt`

**`src/main/java/org/kde/kdeconnect/ui`**

`AlertDialogFragment.kt`, `CustomDevicesActivity.kt`, `DeviceFragment.kt`, `DeviceSettingsAlertDialogFragment.kt`, `MainActivity.kt`, `PairingFragment.kt`, `PermissionsAlertDialogFragment.kt`, `PluginPreference.kt`, `PluginSettingsActivity.kt`, `PluginSettingsFragment.kt`, `PluginSettingsListFragment.kt`, `SettingsFragment.kt`, `StartActivityAlertDialogFragment.kt`, `ThemeUtil.kt`, `TrustedNetworksActivity.kt`

**`src/main/java/org/kde/kdeconnect/ui/about`**

`AboutFragment.kt`, `AboutKDEActivity.kt`, `ApplicationAboutData.kt`, `EasterEggActivity.kt`, `LicensesActivity.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose`**

`Buttons.kt`, `KdeTheme.kt`, `KdeTopAppBar.kt`, `Menus.kt`, `TextFields.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/components`**

`Cards.kt`, `DeviceDisconnectedOverlay.kt`, `KdePreviews.kt`, `SectionHeader.kt`, `Texts.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/extensions/device`**

`DeviceExtensions.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/about`**

`AboutScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/aboutkde`**

`AboutKDEScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/customdevices`**

`CustomDevicesScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/device`**

`DeviceErrorScreen.kt`, `DevicePairingScreen.kt`, `PluginsScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/easteregg`**

`EasterEggScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/licenses`**

`LicensesScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/pairing`**

`PairingScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/compose/screen/share`**

`ShareScreen.kt`

**`src/main/java/org/kde/kdeconnect/ui/list`**

`DeviceItem.kt`, `ListAdapter.kt`, `SectionItem.kt`

**`src/main/res/anim`**

`slide_in_left.xml`, `slide_in_right.xml`, `slide_out_left.xml`, `slide_out_right.xml`

**`src/main/res/color`**

`state_list_drawer_text.xml`

**`src/main/res/drawable-anydpi-v26`**

`ic_device_desktop_shortcut.xml`, `ic_device_laptop_shortcut.xml`, `ic_device_phone_shortcut.xml`, `ic_device_tablet_shortcut.xml`, `ic_device_tv_shortcut.xml`

**`src/main/res/drawable-hdpi`**

`drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-mdpi`**

`drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-v24`**

`ic_launcher_background.xml`, `ic_launcher_banner_background.xml`, `ic_launcher_banner_foreground.xml`, `ic_launcher_foreground.xml`, `ic_launcher_monochrome.xml`

**`src/main/res/drawable-xhdpi`**

`drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-xxhdpi`**

`drawer_shadow.9.png`, `ic_notification.png`, `icon.png`

**`src/main/res/drawable-xxxhdpi`**

`ic_notification.png`

**`src/main/res/drawable`**

`button_round.xml`, `ic_accept_pairing_24dp.xml`, `ic_action_content_add_circle_outline_32dp.xml`, `ic_action_image_edit_24dp.xml`, `ic_action_keyboard_24dp.xml`, `ic_action_refresh_24dp.xml`, `ic_add.xml`, `ic_album_art_placeholder.xml`, `ic_arrow_back_black_24dp.xml`, `ic_arrow_black.xml`, `ic_arrow_downward_black_24dp.xml`, `ic_arrow_drop_down_24px.xml`, `ic_arrow_forward_black_24dp.xml`, `ic_arrow_upward_black_24dp.xml`, `ic_baseline_attach_money_24.xml`, `ic_baseline_bug_report_24.xml`, `ic_baseline_code_24.xml`, `ic_baseline_content_paste_24.xml`, `ic_baseline_gavel_24.xml`, `ic_baseline_info_24.xml`, `ic_baseline_send_24.xml`, `ic_baseline_sms_24.xml`, `ic_baseline_web_24.xml`, `ic_close.xml`, `ic_delete.xml`, `ic_device_desktop_32dp.xml`, `ic_device_desktop_shortcut.xml`, `ic_device_desktop_shortcut_foreground.xml`, `ic_device_laptop_32dp.xml`, `ic_device_laptop_shortcut.xml`, `ic_device_laptop_shortcut_foreground.xml`, `ic_device_phone_32dp.xml`, `ic_device_phone_shortcut.xml`, `ic_device_phone_shortcut_foreground.xml`, `ic_device_tablet_32dp.xml`, `ic_device_tablet_shortcut.xml`, `ic_device_tablet_shortcut_foreground.xml`, `ic_device_tv_32dp.xml`, `ic_device_tv_shortcut.xml`, `ic_device_tv_shortcut_foreground.xml`, `ic_draw_24dp.xml`, `ic_edit_note_24dp.xml`, `ic_error_outline_48dp.xml`, `ic_fast_forward_black.xml`, `ic_finger_24dp.xml`, `ic_home_black_24dp.xml`, `ic_kde_24dp.xml`, `ic_kde_48dp.xml`, `ic_key.xml`, `ic_keyboard_hide_36dp.xml`, `ic_keyboard_return_black_24dp.xml`, `ic_loop_none_black.xml`, `ic_loop_playlist_black.xml`, `ic_loop_track_black.xml`, `ic_mic_black.xml`, `ic_next_black.xml`, `ic_next_white.xml`, `ic_open_in_full_24dp.xml`, `ic_pause_black.xml`, `ic_pause_white.xml`, `ic_phonelink_36dp.xml`, `ic_phonelink_off_36dp.xml`, `ic_play_black.xml`, `ic_play_white.xml`, `ic_presenter_24dp.xml`, `ic_previous_black.xml`, `ic_previous_white.xml`, `ic_reject_pairing_24dp.xml`, `ic_rewind_black.xml`, `ic_search_24.xml`, `ic_settings_24dp.xml`, `ic_settings_white_32dp.xml`, `ic_share_white.xml`, `ic_shuffle_off_black.xml`, `ic_shuffle_on_black.xml`, `ic_stop.xml`, `ic_volume.xml`, `ic_volume_mute.xml`, `ic_warning.xml`, `ic_wifi.xml`, `konqi.png`, `left_click_48dp.xml`, `list_divider.xml`, `mouse_pointer.xml`, `mouse_pointer_clicked.xml`, `mpris_plugin_action_24dp.xml`, `outline_arrow_drop_down_24.xml`, `outline_arrow_drop_up_24.xml`, `outline_arrow_left_24.xml`, `outline_arrow_right_24.xml`, `remotecommand_widget_preview.png`, `right_click_48dp.xml`, `run_command_plugin_icon_24dp.xml`, `share_plugin_action_24dp.xml`, `sink_item_background.xml`, `touchpad_plugin_action_24dp.xml`, `tv_remote_24px.xml`

**`src/main/res/layout-w820dp`**

`activity_main.xml`

**`src/main/res/layout`**

`activity_bigscreen.xml`, `activity_clipboard_floating.xml`, `activity_device.xml`, `activity_digitizer.xml`, `activity_find_my_phone.xml`, `activity_main.xml`, `activity_mousepad.xml`, `activity_mpris.xml`, `activity_plugin_settings.xml`, `activity_sendkeystrokes.xml`, `activity_share.xml`, `devices_list.xml`, `fragment_notification_filter.xml`, `fragment_storage_preference_dialog.xml`, `list_item_category.xml`, `list_item_device_entry.xml`, `list_item_entry.xml`, `list_item_plugin_header.xml`, `list_item_systemvolume.xml`, `mouse_receiver_cursor.xml`, `mpris_control.xml`, `mpris_now_playing.xml`, `nav_header.xml`, `popup_notificationsfilter.xml`, `preference_checkbox.xml`, `preference_widget_material_switch.xml`, `preference_with_button.xml`, `privacy_options.xml`, `system_volume_fragment.xml`, `toolbar.xml`, `trusted_network_list.xml`, `widget_remote_command_plugin_dialog.xml`, `widget_remotecommandplugin.xml`

**`src/main/res/menu`**

`menu_bigscreen.xml`, `menu_digitizer.xml`, `menu_mousepad.xml`, `pairing.xml`, `refresh.xml`, `sftp_settings_action_mode.xml`

**`src/main/res/mipmap-anydpi-v26`**

`ic_launcher.xml`, `ic_launcher_banner.xml`, `ic_launcher_round.xml`

**`src/main/res/mipmap-hdpi`**

`ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-mdpi`**

`ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-xhdpi`**

`ic_launcher.png`, `ic_launcher_banner.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-xxhdpi`**

`ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/mipmap-xxxhdpi`**

`ic_launcher.png`, `ic_launcher_round.png`

**`src/main/res/values-land`**

`consts.xml`

**`src/main/res/values-sw360dp-v13`**

`bools.xml`

**`src/main/res/values-v27`**

`styles.xml`

**`src/main/res/values-w820dp`**

`consts.xml`, `dimens.xml`

**`src/main/res/values`**

`attrs.xml`, `colors.xml`, `consts.xml`, `dimens.xml`, `strings.xml`, `styles.xml`

**`src/main/res/xml`**

`remotecommandplugin_widget.xml`, `remotekeyboardplugin_keyboard.xml`

**Localized strings** · One file at `src/main/res/<directory>/strings.xml` for each of the following directories.

`values-ar`, `values-az`, `values-bg`, `values-ca`, `values-cs`, `values-da`, `values-de`, `values-el`, `values-en-rGB`, `values-eo`, `values-es`, `values-et`, `values-eu`, `values-fi`, `values-fr`, `values-gl`, `values-hu`, `values-ia`, `values-in`, `values-is`, `values-it`, `values-iw`, `values-ja`, `values-ka`, `values-ko`, `values-lt`, `values-nl`, `values-nn`, `values-pl`, `values-pt-rBR`, `values-pt`, `values-ro`, `values-ru`, `values-sk`, `values-sl`, `values-sr`, `values-sv`, `values-ta`, `values-tg`, `values-tr`, `values-uk`, `values-zh-rCN`, `values-zh-rTW`
