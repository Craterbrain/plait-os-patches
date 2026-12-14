# Compact recents (Samsung-style grid) — plan and state

Approved design: the interactive mock in `mocks/compact-recents/` (index.html; served with
`python3 -m http.server 8765` there). The user's changes after the mock (2026-12-13):

- The long-press menu loses **Clear** (remove from recents). It has App info, Split screen, Screenshot, **Kill app** (new),
  plus whatever else Launcher3 offers for that task (Pin, Install, storage/contact scopes...).
- The buttons left and right of the app icon above each card are set in **Settings > PlaitOS**; each can be any action
  from the long-press menu, or nothing. Defaults: left = Kill app, right = Split screen.
- The compact grid is the **default** recents. A switch in Settings > PlaitOS turns it off (stock carousel) as a fallback.

## How Launcher3 (GrapheneOS, Android 16 QPR) does it already

- Tablets show overview as a 2-row grid (`OverviewState.displayOverviewTasksAsGrid` = `isLargeScreen`). In this version
  `TaskView.isLargeTile` is only DESKTOP tasks, so every app task is a same-size grid tile: the Samsung look.
- Grid geometry: `BaseContainerInterface.calculateGridSize / calculateGridTaskSize` (row height = (grid height - row
  spacing) / 2), `RecentsView.updateGridProperties` (row assignment and translations), `TaskView.updateTaskSize`
  (grid tasks scaled from the large task rect), `gridProgress` animates carousel -> grid.
- Dimensions come from resources (`OverviewProfile`): `overview_grid_side_margin`, `overview_grid_row_spacing`,
  `overview_page_spacing`, actions height/top margin. Phone values are 0 in `res/values`; sw600dp/sw720dp set the
  tablet ones, so phone values can be added to `quickstep/res/values` without touching tablets.
- Long-press/tap menu: `TaskOverlayFactory.getEnabledShortcuts` = per-task `TaskShortcutFactory` list (Dagger
  `Modules.kt providePerTaskShortcutFactories`: APP_INFO, SPLIT_SELECT, PIN, INSTALL, FREE_FORM, desktop, external
  display, aspect ratio, wellbeing, SAVE_APP_PAIR, SCREENSHOT, MODAL, STORAGE_SCOPES, CONTACT_SCOPES) + `TaskViewShortFactory`
  REMOVE_TASK ("Clear", `recent_task_option_remove_task`).
- Icon above the card: `IconAppChipView` (`icon_app_chip_view.xml`, included in `task.xml`), placed by
  `PortraitPagedViewHandler.setTaskIconParams` (top, centred). Tap and long-press already open the menu
  (`TaskView.setIcon`).
- Launcher3 already has FORCE_STOP_PACKAGES (Slim Recents; privapp allowlist `frameworks/base/data/etc/com.android.launcher3.xml`).

## The change

Launcher3 patch "PlaitOS: compact recents":
1. `PlaitRecents` (quickstep, Kotlin): Settings.System `plait_recents_grid` (default 1), `plait_recents_left_action`
   (default `kill`), `plait_recents_right_action` (default `split`); values `none|app_info|split|screenshot|kill|pin`.
   `isGrid(dp) = dp.isLargeScreen || enabled`. Observer: a change of the grid switch restarts the launcher process
   when it is not showing (DeviceProfile-derived sizes are cached).
2. Every overview-layout `isLargeScreen` check -> `PlaitRecents.isGrid(dp)` (states' `displayOverviewTasksAsGrid`, task
   size, TaskView grid task + updateTaskSize, TaskViewSimulator, RecentsView grid paths, clear-all, actions). Taskbar,
   tutorial, unfold, desktop and split-animation timing checks stay on `isLargeScreen`.
3. Phone grid dimensions (`quickstep/res/values`): side margin 16dp, row spacing ~16dp, page spacing 12dp; card height
   chosen so ~3 columns show (mock: 130 x 290 dp).
4. Close all: a tonal pill in the overview actions row (bottom, thumb reach) instead of the scroll-end ClearAllButton.
5. Two `ImageButton`s in `task.xml` beside the icon; per-task click runs the chosen `SystemShortcut` (looked up from
   `getEnabledShortcuts` by its kind), hidden when `none` or not available for that task.
6. Menu: drop REMOVE_TASK; add `KILL_APP` (`ActivityManager.forceStopPackage` + dismiss the TaskView), icon `block`
   (Material Symbols via plait-design).

Settings patch: Settings > PlaitOS > Recents: switch "Compact recents" + two list preferences (left / right button).
Settings is uid system: OTA only. Before that, test with `adb shell settings put system plait_recents_left_action ...`.

## Testing

Launcher3QuickStep is platform-signed and not persistent: build with `NO_SYNC=1 scripts/build.sh release m
Launcher3QuickStep`, add it to `scripts/push-app.sh` (KEYNAME=platform) and install as an update on the phone. Recovery if
it crash-loops: `adb shell pm uninstall-system-updates com.android.launcher3`.

## State

- 2026-12-13: plan written. Same day: Launcher3 built and pushed to the phone (versionCode 3701, see
  quickstep/AndroidManifest.xml) — the grid, header (kill / icon / split), Close all pill and the menu (no Clear,
  Kill app) all show; no crash. The header sits inside the top of the card (the chip, hidden with
  `IconAppChipView.plaitHidden`, stays as the menu anchor). Settings page written (plait_recents.xml,
  PlaitRecentsFragment), not on the phone (Settings is OTA-only).
- Second round (3703): header straddles the card's top edge (screenshot moved down by half the header), header
  fade follows the chip via `IconAppChipView.plaitAlphaListener` (it froze half-faded before), the large tile is
  at the grid's end on a phone so three columns fill the screen like the mock. Long-press menu checked on the phone:
  App info, Split screen, Screenshot, Kill app.
- **Before the next OTA:** `adb shell pm uninstall-system-updates com.android.launcher3` (the pushed copy).
- Not committed yet (Launcher3 tree, Settings tree, plait-design icons.txt, plait-os push-app.sh).
