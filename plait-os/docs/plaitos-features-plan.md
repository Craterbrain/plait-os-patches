# PlaitOS features: build plan

From the crDroid wishlist comments (2026-11-14). Order = build order. Code is ported from LineageOS (Apache-2.0, attributed, where crDroid itself got most of these), crDroid where LineageOS lacks it, checked line by line and kept as small patches on GrapheneOS. All switches live in a **PlaitOS** page inside the Android Settings app (Section 6); framework patches read plain `plait_*` Settings keys (no lineage-sdk).

## Section 1: Small and self-contained (start here)

- [ ] **Re-enable the System UI Tuner** (SystemUI manifest flag) and **hide status bar icons** (`icon_blacklist`, already in Android)
- [ ] **Screen off: long-press volume up/down to skip / go back a track** (PhoneWindowManager; LineageOS volume-rocker music controls)
- [ ] **Flashlight from a button with the screen off, with auto-off timer** (PhoneWindowManager; LineageOS torch long-press power; add volume-key variant)
- [ ] **Answer calls with volume or home key** (PhoneWindowManager; LineageOS)
- [x] **Allow app downgrades** (patches 21-23; turns itself off after one downgrade, after an hour, and at boot; crDroid's "base: Add support for application downgrade" by LibXZR and someone5678): `plait_pm_downgrade_allowed` (Global), off by default; system apps never below their preloaded version, APEX still blocked
- [ ] **Clock seconds** (already in Android: `clock_seconds`)

## Section 2: Power menu and buttons

Ported (patches 12-19); switches: `plait_advanced_reboot`, `plait_power_menu_actions`, `plait_home_long_press_action`, `plait_back_long_press_action`, `plait_notification_kill_app_button`. Not yet tested on a device. Long-press recents is not covered (it is a SystemUI click handler, not a key).

- [x] **Advanced reboot in the power menu** (Restart, Recovery, Bootloader; you use this) (SystemUI GlobalActions; LineageOS)
- [x] **Extra power-menu entries behind a toggle** (airplane mode, screenshot)
- [x] **Long-press home action choice** (your pick: advanced power menu; also assistant, screenshot, app, ...)
- [x] **Long-press navigation bar shortcuts, including kill app** (LineageOS long-press back to kill)
- [x] **Kill-app button in the notification long-press menu** (crDroid)

## Section 3: Status bar

Ported (patches 24-36), compile-checked, not yet tested on a device. All off or stock by default except Bluetooth battery (always on, your call).

- [x] **Slide on the status bar to change brightness** (crDroid, Alberto97 / Pranav Vashi and the CyanogenMod authors): `plait_status_bar_brightness_control`, `plait_status_bar_brightness_control_lockscreen` (System); PlaitOS fix: slides start from the real brightness
- [x] **Double-tap the status bar or lock screen to sleep** (LineageOS, Rashed Abdel-Tawab et al.): `plait_double_tap_to_sleep` (System)
- [x] **Clock position: left, center, right** (LineageOS, Luca Stefani et al.): `plait_status_bar_clock` (System; 0 right, 1 center, 2 left = default). Clock seconds stay in the System UI Tuner. Date next to the clock, bold and AM/PM are not in LineageOS; crDroid has them, later if wanted
- [x] **Network speed indicator** (LineageOS, Sam Mortimer et al.): `plait_network_traffic_mode` (0 off, 1 up, 2 down, 3 both), `_position`, `_autohide`, `_hide_arrows`, `_units`, `_show_units` (Secure)
- [x] **Battery styles and percentage** (LineageOS, LuK1337; Pranav Vashi): `plait_status_bar_battery_style` (0 stock, 1 circle, 2 text, 3 dotted circle), `plait_status_bar_battery_percent` (0 hidden, 1 inside, 2 next to; unset = the stock Battery percentage switch). Battery bar is crDroid-only, not ported
- [x] **Bluetooth device battery in the status bar** (LineageOS, LuK1337, Luca Stefani): always on

## Section 4: Quick Settings, notifications, volume

Ported (patches 38-47), compile-checked, not yet tested on a device. All stock while unset.

- [x] **Hide or move the brightness slider** (LineageOS, Abhay Singh Gill / Pranav Vashi): `plait_qs_show_brightness_slider` (0 hidden, 1 full QS, 2 also first pull-down), `plait_qs_brightness_slider_position` (0 top, 1 bottom) (Secure)
- [x] **Quick pulldown** (LineageOS, Roman Birg et al.): `plait_status_bar_quick_qs_pulldown` (0 off, 1 right, 2 left, 3 anywhere) (System)
- [x] **Quick Settings grid size** (crDroid, Pranav Vashi / maxwen): `plait_qs_tiles_columns`, `plait_qs_tiles_rows`, `plait_qqs_tiles_rows` and `_landscape` variants (System). Hiding tile labels only exists in crDroid's separate "classic" QS style, not ported
- [x] **Heads-up notification timeout** (crDroid, Lars Greiss / HELLBOY017): `plait_heads_up_timeout` (seconds) (System)
- [x] **Volume panel on the left** (new PlaitOS code; Android 17 replaced the old volume dialog): `plait_volume_panel_left` (System). **Panel timeout** is stock: `volume_dialog_dismiss_timeout` (Secure, milliseconds)

## Section 5: Bigger pieces

Ported (patches 49-64), compile check pending, not yet tested on a device. All off by default.

- [x] **Always-on display schedule** (crDroid, Ido Ben-Hur; minaripenguin): `plait_doze_always_on_auto_mode` (0 always, 1 sunset-sunrise, 2 custom, 3 sunset-to-time, 4 time-to-sunrise, 5 only while charging), `plait_doze_always_on_auto_time` ("HH:mm,HH:mm") (Secure). PlaitOS model: `doze_always_on` is only the user's switch; AutoAODService publishes `plait_doze_always_on_schedule_active` and AmbientDisplayConfiguration combines switch, mode, schedule and plug state; SystemUI's DozeSuppressor moves between AOD and dark doze when that changes (no pulse, no wake). Old settings migrate once (`plait_aod_model`). Malformed time can't bootloop system_server
- [x] **Always-on display while charging** (crDroid, darkobas; Pranav Vashi): "Only while charging" mode, or `plait_doze_on_charge` = also while charging outside a schedule (Secure). Plugged in is enough (works at the 80% charge limit); plugging in or out while dozing switches the screen without waking it
- [x] **Peek Display, Motorola-style** (new PlaitOS code, patch 66; design in docs/peek-display-design.md): clock, date and app icons on a notification pulse; touch and hold an icon to read, slide up to open, down to dismiss; breathing. `plait_peek_display`, `plait_peek_breathing`, `plait_peek_breathing_interval` (s), `plait_peek_breathing_duration` (min) (Secure)
- [x] **Pocket mode** (crDroid, from AOSPA: Carlo Savignano et al.; Jyotiraditya Panda, Fabian Leutenegger, Pranav Vashi): `plait_pocket_judge` (System). Long-press power always gets out. SELinux: rom-overlay/vendor/plait/sepolicy/private
- [x] **Smart Pixels** (crDroid, rmp22 et al.): Quick Settings tile, `plait_smart_pixel_filter_enabled`, `plait_smart_pixel_filter_percent` (Secure). PlaitOS: the pattern moves each minute so the panel wears evenly

## Section 6: PlaitOS settings inside Android Settings

Built (layout and decisions: docs/plait-settings-layout.md; all rows approved 2026-11-14). Patch: rom-overlay/patches/packages_apps_Settings/ (Settings branch `plaitos`), plus framework follow-ups for your comments (long-press recents action, pocket mode on by default, torch auto-off choices off / 1 / 5 / 10 min).

- Rows extending a stock setting sit on that stock page under a "PlaitOS" category (power button, gestures, 3-button navigation, lock screen, display, notifications, sound).
- Everything else is on a **PlaitOS** home-page entry with crDroid-style swipeable tabs (Status bar, Quick Settings, Buttons, Misc), sub-screens (network speed, QS grid, Peek Display) and "Reset PlaitOS settings" in the menu.
- Code lives in the Settings tree (`src/com/android/settings/plait`), as crDroid compiles crDroidSettings into Settings: a library outside it can't use Settings' own fragment and controller classes. Rows are keyed by the setting they write; `PlaitSettings` holds every key's table and default.

**Later:** custom Monet colour palettes, or alternative palettes from the wallpaper (your comment on the System UI Tuner row).

## Slim Recents (after Section 6)

Done in code, compile-checked (Launcher3QuickStep, Settings), not device-tested.

- Source: Dirty Unicorns' Slim Recents (from SlimRoms, Lars Greiss) stopped at Android 8; ezio84 and
  AICP's SpiritCroc kept it going, and AICP has it on Android 16 inside Launcher3. Ported from
  AICP `frameworks_opt_slimrecent` w16.2 and their Launcher3 hook (kept under SpiritCroc's name).
- Lives in `packages/apps/Launcher3/slimrecent/` (new patch set `packages_apps_Launcher3`, 4 patches,
  base `47accce`). Takes over the recents button (and alt-tab); swipe-up still opens the overview.
- PlaitOS changes: `plait_slim_recents*` keys, launcher icons (themed icons), Android 17 thumbnails,
  favorites in the launcher's own storage, AICP extras removed (sidebar, icon packs, media hooks).
- Material 3 restyle: floating rounded panel over a dimmed/blurred screen, header with Clear all,
  tonal cards with the current app highlighted, wallpaper colors, M3 motion.
- frameworks/base: `FORCE_STOP_PACKAGES` in the launcher's privapp allowlist (patch 73).
- Settings: Slim Recents page (3-button navigation PlaitOS rows and the Buttons tab). Off by default.
- Mock: `mocks/mock-slimrecents` (real layouts, resources and card adapter, phone apps as samples).
- To test on the device: panel over apps and home, back/tap-outside, blur, switch-to-last on a
  second recents press, swipe/clear all/favorites, drag-to-split, force stop, screen pinning, dark theme.

## System-wide icon packs

Done in code, compile-checked (framework-minus-apex, Launcher3QuickStep, ThemePicker), not device-tested.

- Research: crDroid 17 has icon packs in Launcher3 (Shade Launcher base, Amir Zaidi et al.); Evolution X's
  "icon packs" are system icon overlays; Global Icon Pack (RichardLuo, LSPosed, GPLv3) applies packs
  system-wide by hooking the framework (used as a design reference only). No current ROM found with
  app icon packs in the framework.
- One setting: Settings.Secure `plait_icon_pack` (package name, empty = system icons).
- Launcher3: crDroid's port (10 commits, original authors) + PlaitOS adapt (follows the setting, reloads
  all icons incl. recents). Unmapped apps get the pack's masking.
- frameworks/libs/systemui (new patch set, base `2b48d4c`): 3 crDroid iconloaderlib commits the launcher
  code needs (override helpers, IconProvider override, CONFIG_HINT_NO_WRAP). Not ported: "Support for
  bitmap drawable icons" (doesn't apply; may matter for bitmap-only packs).
- frameworks/base: `PlaitIconPack` in `ApplicationPackageManager.loadUnbadgedItemIcon` (apps and
  activities; not system_server; any failure = stock icon; apps without visibility of the pack keep
  stock icons).
- ThemePicker (new patch set, base `870a412`): "Icon pack" row in Wallpaper & style > App icons.
- To test: home/drawer/recents/splash, Settings app list, share sheet, notifications, preview refresh in
  Wallpaper & style, pack + themed icons together, uninstalling the chosen pack.

## Already covered

- **Flash on incoming calls / notifications:** stock Android, Settings > Accessibility > Flash notifications (in GrapheneOS)
- **Per-app sensor blocking:** GrapheneOS Sensors permission

## Skipped (your call)

Volume-key wake, notification count, volume slider in QS, swap volume keys, volume-key cursor, pick-up/tilt/hand-wave wake, lock screen weather, Pulse, edge light, three-finger screenshot.
