# What the broker should and should not allow

Status: decided and implemented 2026-11-06 (broker repo: `Classifier.java`, `BinderRules.java`; summary in its
README). Decisions on the proposal below:
- **Never items that act on one other app** became **per-target lists**: each entry is one function on one target app
  ("Hail may freeze YouTube"). The requesting app's attempt adds the entry switched off; only the user switches it on
  in Plait Broker, which pins the target's signing certificate. No switch opens a function for every app. Core
  system apps and system-uid apps can never be targets.
- **Never items without a single target** (input injection, screen capture, system roles, security settings,
  backups, raw `service call`) became a **timed gate**: each use while closed asks; allowing opens it for 10 s by
  default (30 s or 60 s selectable, never more), then it closes and asks again. Never remembered.
  Discouraged on purpose: a global "Gated functions" switch (Settings > Advanced, off by default) and a per-app, per-gate switch (off by
  default; an attempt lists it switched off) must both be on before the dialog can even appear.
- **Still Never:** hidden execution (launchers, interpreters, `app_process`), running code inside another app
  (`run-as`, `am instrument`), implicit intents and broadcasts sent as the shell.
- Everything else as proposed.

## The principle
Shizuku hands an app the whole shell user. That is why Shizuku apps can modify *other* apps: freeze them, change
their permissions and app-ops, clear their data, drive their UI. PlaitOS's broker has a narrower job:

> **Let an app use system functions Android locks normal apps out of, for itself and for the device.
> Never let it act on other apps, on the user's screen and input, or on the phone's security.**

Rule of thumb for any command or Binder call: *who or what does it act on?*
- the device's own state, read → usually fine
- the calling app itself → fine, or ask
- the device's settings → ask, per setting
- another app, the user's screen/input, a system role, or a security setting → never

## Tiers
**Never** is hard-coded in the broker: refused in every mode, not switchable in the manager, logged. **Ask** is
never recorded silently, even in Permissive: the user gets a dialog (like "install as Play Store" today), and the
answer is remembered per app. **Allowed** may be switched on per app as now.

### Allowed (can be switched on per app; good Restricted defaults)
| Function | Examples |
|---|---|
| Network state | `ip neigh/addr/route`, `/proc/net/arp`, `/proc/net/dev` |
| Device state | `getprop` of build/hardware props, `dumpsys battery`, `dumpsys thermalservice` |
| Reading global/system settings | `settings get global|system <key>` (not `secure`: it holds `android_id`) |
| Privileged permissions **for itself** | `pm grant <self> android.permission.WRITE_SECURE_SETTINGS`, `appops set <self> ...` |
| Pretended system writes **(done)** | `mount -o remount`, `cp` into /system: succeed, system unchanged |

### Ask (warning dialog, remembered per app)
| Function | Why ask | Notes |
|---|---|---|
| Installing apps **(done)** | Brings new code onto the phone | App installer bundle + per-package Installs; shell-only flags stripped |
| Installing as another installer **(done)** | Disguises where an app came from | Warning dialog today |
| Uninstalling apps **it installed** | Normal for installers (Morphe replacing an app) | Checked against the package's recorded installer |
| Writing settings | Device-wide effect | Per key; a list of keys that are Never (below) |
| Reading logs (`logcat`, READ_LOGS for itself) | Logs contain other apps' data | Privacy |
| Enabling its **own** overlays (RROs) | Theming changes other apps' look | Only overlays signed by the calling app |
| Force-stopping other apps | Freezers/battery tools do this; it is also a DoS | Candidate for Never; see question 1 |

### Never (hard-coded)
| Function | Commands | Binder methods (examples) |
|---|---|---|
| Another app's permissions and app-ops | `pm grant/revoke <other>`, `appops set <other>` | `IPermissionManager.grantRuntimePermission`, `IAppOpsService.setMode`/`setUidMode` |
| Another app's state, data, components | `pm clear/disable/enable/hide/suspend <other>`, `pm disable <other>/<component>` | `IPackageManager.setApplicationEnabledSetting`, `setComponentEnabledSetting`, `clearApplicationUserData`, `setPackagesSuspendedAsUser` |
| Uninstalling apps it did not install | `pm uninstall <other>` | `IPackageInstaller.uninstall` |
| Reaching into other apps as shell | `am start/startservice/broadcast` to non-exported or protected components, `content query/call` on other apps' providers, `run-as`, `am instrument` | `IActivityManager.startActivity*` / `broadcastIntent*` with the shell identity |
| The user's screen and input | `input`, `screencap`, `screenrecord`, `uiautomator` | `IInputManager.injectInputEvent`, screenshot APIs |
| System roles | accessibility services, notification listeners, device admin/owner (`dpm`), default SMS/dialer/home/assistant (`cmd role`), IME (`ime set`), always-on VPN | `IRoleManager.addRoleHolderAsUser`, `INotificationManager.setNotificationListenerAccessGranted`, `IDevicePolicyManager.*` |
| Security switches | `settings put` of `enabled_accessibility_services`, `adb_enabled`, `development_settings_enabled`, `package_verifier_*`, `install_non_market_apps`, lock screen keys | the settings provider `call` with those keys |
| Backups of other apps | `bmgr`, `bu` | `IBackupManager.*` |
| Running the app's own code as shell | Shizuku user services | (not supported today; keep it that way) |
| Chaining through another broker **(done)** | Relay apps are Blocked | Process objects bound to their owner |

## How enforcement would work
1. **Target extraction.** For `pm`, `cmd package`, `appops`, `am`, `settings`, `content`, `cmd role` and friends, the
   broker parses the subcommand and finds the package, component or settings key it acts on (argument positions are
   fixed per subcommand). If the target is another package (not the caller), Never applies.
2. **Binder parity.** The same rules for the same functions reached as Binder calls (`pm` is just a front-end to
   `IPackageManager`). Like `InstallGuard`, each guarded method is unmarshalled with the framework's own classes to find
   its package/uid argument. Methods are named, so the table survives Android updates.
3. **Interfaces default to deny.** Calls on sensitive interfaces (`IPackageManager`, `IPermissionManager`,
   `IAppOpsService`, `IActivityManager`, `IInputManager`, `IDevicePolicyManager`, `IRoleManager`,
   `INotificationManager`, `IBackupManager`, the settings provider) that are not classified are refused, not recorded:
   a new Android method cannot slip through Permissive mode.
4. **Permissive becomes "learning within limits".** Today Permissive means "anything the shell can do". Proposed:
   Allowed-tier items are recorded as now, Ask-tier items prompt, Never is refused. That makes Permissive safe to use
   while setting up an app, which is what it is for.

## How popular Shizuku apps would fare
| App type | Examples | Under this policy |
|---|---|---|
| Installers / patchers | Morphe, InstallerX, SAI | Work (App installer bundle, Installs, Ask for uninstalling what they installed) |
| Settings tweakers | SystemUI Tuner | Work for most keys (Ask per key); security keys refused |
| Network / device info | network scanners, battery tools | Work (Allowed tier) |
| Theming | overlay managers | Own overlays only (Ask) |
| Freezers / debloaters | Hail, Ice Box, Canta | **Refused** (they act on other apps); see question 1 |
| App-ops / permission managers | App Ops | **Refused** (other apps' app-ops) |
| Automation via input | KeyMapper, Tasker input actions | **Refused** (input injection); see question 2 |
| Shells / terminals | aShell | Only commands approved one by one; no free shell |
| Shizuku itself, Dhizuku, relays | | **Blocked (done)** |

## Questions for you
1. **Freezing and debloating.** Useful, but it acts on other apps. Option: refuse it in the broker and build it into
   PlaitOS's own Settings instead, where only you (not a third-party app) can do it.
2. **Input injection and screen capture** for automation apps: Never (recommended) or Ask?
3. **Permissive mode** as "learning within limits" (item 4 above): agree?
4. **Verify on the device:** which of the "reaching into other apps" items the shell identity can really do on
   GrapheneOS (for example starting non-exported activities). The table errs on the side of listing them.
