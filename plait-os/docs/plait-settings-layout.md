# PlaitOS settings: where each switch goes

Two homes:
- **Slotted into the stock Settings page you'd already look on**, next to the stock setting it extends. For example, the torch long-press goes on the "Press & hold power button" page.
- **A PlaitOS page for everything that has no stock home.** It's laid out like crDroid's: one entry on the Settings home page opening swipeable tabs, rows with an icon, title and summary, sub-screens for features with several options, and "Reset" in the menu.

Everything starts off or stock. Comment on any row: wrong home, different tab, or grouping.

## Slotted into stock Settings

### System > Gestures > Press & hold power button
- [ ] **Torch with screen off:** long-press power to toggle the torch, plus the auto-off timer (`plait_torch_long_press_power`, `_timeout`).
- [ ] **Advanced restart:** Recovery, Bootloader and Fastbootd in the power menu (`plait_advanced_reboot`).
- [ ] **Power menu entries:** choose and order them (airplane, screenshot, users, lockdown, bug report, ...) (`plait_power_menu_actions`). Opens a sub-screen.

### System > Gestures
- [ ] **Double-tap to sleep:** status bar and lock screen (`plait_double_tap_to_sleep`), next to "Double-tap to check phone".

### System > Navigation mode > 3-button navigation (gear icon)
- [ ] **Long-press home action** (`plait_home_long_press_action`). This replaces the stock "Hold Home for assistant" switch on the same page, with "Assistant" as one of the choices.
- [ ] **Long-press back action** (`plait_back_long_press_action`).

### Display > Always show time and info (also Display > Lock screen > PlaitOS > Always-on display)
One PlaitOS page for everything always-on (`PlaitAlwaysOnDisplayFragment`, replacing the stock page):
- [ ] **Always show time and info:** the switch (`doze_always_on`). Only you change it; the schedule no longer flips it.
- [ ] **When it shows → Show:** Always, Only while charging, Sunset to sunrise, Custom times, Sunset to a time, A time to sunrise (`plait_doze_always_on_auto_mode`: 0, 5, 1-4), with "Turn on at" / "Turn off at" for the modes that use them (`plait_doze_always_on_auto_time`).
- [ ] **Also while charging** (`plait_doze_on_charge`): with a schedule, also shows it outside the schedule while plugged in.
- [ ] **Peek Display** with breathing, interval and duration (`plait_peek_*`). Turning it on also turns on the stock "Wake screen for notifications", which it needs. With the switch above on, Peek Display is what the always-on screen shows.

### Display > Lock screen
- [ ] **Always-on display:** link to the page above.
- [ ] **Pocket mode** (`plait_pocket_judge`).

### Display
- [ ] **Smart Pixels:** on, plus the percentage (`plait_smart_pixel_filter_*`). Also a Quick Settings tile.

### Notifications
- [ ] **Heads-up timeout** (`plait_heads_up_timeout`).
- [ ] **Kill-app button in the long-press menu** (`plait_notification_kill_app_button`).

### Sound & vibration
- [ ] **Volume panel on the left** (`plait_volume_panel_left`).
- [ ] **Volume panel timeout:** stock key `volume_dialog_dismiss_timeout`.

## PlaitOS page (crDroid-style tabs)

### Status bar tab
- [ ] **Clock:** position, and seconds (the stock tuner key `clock_seconds`, so the System UI Tuner and this page agree).
- [ ] **Battery:** style (stock, circle, dotted circle, text) and percentage (hidden, inside, next to). While unset, the stock Battery percentage switch still decides.
- [ ] **Network speed:** sub-screen with mode, position, auto-hide, arrows and units (`plait_network_traffic_*`).
- [ ] **Slide on the status bar for brightness**, plus "also on the lock screen" (`plait_status_bar_brightness_control*`).
- [ ] **Status bar icons:** opens the stock icon picker (`icon_blacklist`).

### Quick Settings tab
- [ ] **Quick pulldown:** off, right, left or anywhere (`plait_status_bar_quick_qs_pulldown`).
- [ ] **Brightness slider:** hidden, full Quick Settings or also the first pull-down; top or bottom (`plait_qs_*brightness_slider*`).
- [ ] **Layout:** sub-screen with columns, rows and first-pull-down rows, each for portrait and landscape (`plait_qs_tiles_*`, `plait_qqs_tiles_*`).

### Buttons tab
- [ ] **Screen off: long-press volume to skip tracks** (`plait_volbtn_music_controls`).
- [ ] **Answer calls:** with volume (`plait_volume_answer_call`) or with home (`plait_home_answer_call`).

### Misc tab
- [ ] **Allow app downgrades:** turns off by itself after one downgrade, after an hour, or at reboot (`plait_pm_downgrade_allowed`).
- [ ] **System UI Tuner:** shortcut.
- [ ] **Reset PlaitOS settings:** in the menu. It clears every `plait_*` key (stock keys untouched).

## How it is built

- **Stock pages:** one patch on `packages/apps/Settings`. It adds the new rows to those pages' XML and uses a few small generic controllers, one each for Settings.System, Secure and Global, for switches, lists and sliders. A row's key is its setting's name, so no per-feature controller is needed. Rows show up in Settings search like stock ones.
- **The PlaitOS page:** an `android_library` in `vendor/plait/settings` linked into Settings: the tabbed layout, the four tab fragments, the sub-screens and search indexing. Settings gets one home-page entry ("PlaitOS", next to System).
- **Users:** everything writes the current user's settings. Power-menu items and advanced restart are main-user only, as the power menu itself enforces.
- **Credit:** crDroid's preference classes are reused with their copyright headers where it fits (its `SystemSettingSwitchPreference` and similar); the rest is new.

Comments:
