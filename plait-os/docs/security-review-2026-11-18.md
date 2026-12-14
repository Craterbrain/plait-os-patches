# Security review: broker daemon, plait_backup, installd (2026-11-18)

Code review, then fixes the same day (none device-tested yet):
- Broker 0.31 / module v1.22 (`plait-broker` commit fe757e4) fixes 1-5 and 9. Unit tests cover each bypass
  (ClassifierTest). APKs restaged into `rom-overlay/vendor/plait`.
- frameworks/base + frameworks/native commits on `plaitos`, exported as patches (see the end of this doc) fix 5
  (the service only serves system apps), 6, 7 and 8.

Behavior changes to expect: an app granting itself a permission or loosening its own app-op now gets a one-time
question. An unknown `cmd` service or Binder interface asks a permissive app first. `--user` works only for the
app's own user. Raw IContentProvider Binder calls are gated, so use `content --uri`.

Scope: Plait Broker daemon (`plait-broker/broker/.../server`), launcher + init rc, hosts overlay, vendor/plait sepolicy,
PlaitBackupService + PlaitGrant (frameworks/base), installd PlaitBackup.cpp + glue (frameworks/native), the broker's
grant components, and Plait Backup's archive trust. Not covered: the crDroid-port framework patches, Shield/Scan internals.

## High

### 1. Apps can rewrite the broker's own state through the broker
The daemon runs as `shell`, and everything it keeps is writable by `shell`:
- `/data/user_de/0/com.android.shell/plait-broker.json` (policy; `AtomicFile`, so a planted `plait-broker.json.bak`
  wins on the next start),
- `/data/plait/hosts` (the DNS overlay; writing it directly skips HostsFile's "blocking entries only" filter),
- `/data/local/tmp/plait/` (su socket).

File tools (`cp`, `dd of=`, `tee`, `mv`, `install`, `truncate`) are tier NORMAL. An app that is allowed such a
command, or any app in permissive mode, can do `dd of=/data/user_de/0/com.android.shell/plait-broker.json.bak` and
after the next boot it is permissive with gates on. It can also add redirecting hosts entries (`bank.com -> attacker`).
**Fix:** in `Classifier.command`, refuse (NEVER) any path argument that resolves under these locations, after
canonicalizing it and resolving relative paths against the `dir` passed to newProcess. Better: the manager app keeps
the policy (its own uid), or the daemon MACs the file with a key the manager holds.

### 2. Self-grants escape every gate
"Acting on the calling app itself is normal", but `pm grant <self> android.permission.WRITE_SECURE_SETTINGS`
(also `READ_LOGS`, `DUMP`, `PACKAGE_USAGE_STATS`) and `appops set <self> PROJECT_MEDIA|SYSTEM_ALERT_WINDOW|
ACCESS_RESTRICTED_SETTINGS|MANAGE_EXTERNAL_STORAGE allow` are NORMAL. The result is permanent and outside the
broker. With WRITE_SECURE_SETTINGS the app can turn on its own accessibility service or notification listener,
the settings that `NEVER_SETTINGS` gates. The same happens on the Binder path (`IPermissionManager.grantRuntimePermission`
with the caller as target). **Fix:** for self-grants, allow only the runtime (dangerous) permissions the app requests;
gate development and app-op permissions (ROLES/SECURITY), and treat self `appops set` of those ops the same way.

### 3. The classifier parses commands differently from the tools
The classifier reads the first match, but the real tool takes the last one or reads options differently:
- `cmd -w <service> ...`: `argv[1]` is `-w`, so the service switch falls to `default -> normal`. That covers
  `cmd -w package/activity/settings/role/input/...`. cmd.cpp really accepts `-w`.
- `am start -n <self>/.A -n <victim>/.B`: `Intent.parseCommandArgs` keeps the last `-n`. The shell holds
  INTERACT_ACROSS_USERS_FULL, so this also reaches the broker's own ConfirmActivity/QuestionActivity/EventReceiver.
- `content ... --uri content://<own> --uri content://<other>`: Content.java keeps the last `--uri`.
- Options that take a value are not skipped: `pm uninstall --versionCode <self> <victim>` and
  `pm suspend --dialogMessage <self> <victim>` count `<self>` as the target.
- Storage scope (`storageOwner`) only checks arguments that start with `/`. It misses
  `dd if=/sdcard/Android/data/<victim>/...` and `--opt=/path`. It also misses relative paths when the app passes
  `dir=/sdcard`, which newProcess honors. It is case-sensitive, so `/sdcard/ANDROID/DATA/<victim>` probably gets
  through, because emulated storage is case-insensitive on recent Pixels. Check on the device.

**Fix:** refuse repeated `-n`/`--uri`/component flags, and refuse `cmd` options before the service name. Classify
scoped subcommands from per-subcommand option tables (refuse unknown options). Resolve paths against `dir`, also
check `key=value` and `--opt=value` forms, and use `CASE_INSENSITIVE` on `APP_STORAGE`.

### 4. Unknown `cmd` services and Binder interfaces are NORMAL
The shell holds READ_SMS, READ_CALL_LOG, READ_CONTACTS, READ_CLIPBOARD_IN_BACKGROUND, MANAGE_SENSOR_PRIVACY,
NETWORK_SETTINGS, MANAGE_COMPANION_DEVICES, BIND_APPWIDGET, CAMERA, RECORD_AUDIO and ACCESS_FINE_LOCATION.
- `cmd sensor_privacy`, `cmd companiondevice`, `cmd appwidget`, `cmd media_session`, `cmd device_config`,
  `cmd wifi`, ... are all NORMAL.
- Raw Binder to any interface outside `SENSITIVE` is NORMAL: IClipboard, ISensorPrivacyManager, ITelephony, ...
- `IContentProvider` is SENSITIVE, but `query` matches the read prefix. A provider binder obtained with
  `IActivityManager.getContentProviderExternal` (also a read prefix) therefore reads SMS, call log and contacts with
  no PROVIDERS scope, unlike `content query`. The restricted-mode list entry would just say
  `android.content.IContentProvider.query`, which doesn't name the provider.

In restricted mode each of these still needs the user to approve the entry. In **permissive mode all of them are
allowed silently.** **Fix:** deny by default with an allowlist of device-function services and interfaces. Scope
IContentProvider calls by the provider's authority or owner. Permissive mode should only auto-allow entries on that
allowlist.

## Medium

### 5. Any app can ask to become the backup app
`GrantActivity` no longer pins Plait Backup's certificate (there is no `BACKUP_CERT_SHA256` any more). Any app that
calls it for a result gets "Allow X to back up every app (until revoked)", including "Replace and allow". The
manifest comment still says "Only the pinned Plait Backup app is ever shown a dialog". One tap lets that app read
every app's private data through plait_backup. That service checks only that the grant matches the caller, not which
app the caller is. **Fix:** restore the pin (cert of `~/plait-keys/plait-backup.jks`), or accept only system apps as
callers, and make changing the slot something done only from the broker's own UI.

### 6. Restored APKs install as the system
`PlaitBackupService.install` creates the session as system_server: installer `android` and no package source. Apps
installed that way look store-installed, so they skip Android's restricted-settings protection (accessibility and
notification access for sideloaded apps). Also, the "never over a system app" check uses flags 0, so a system
package that is uninstalled for the user looks "not installed" and the check is skipped. **Fix:**
`params.setPackageSource(PACKAGE_SOURCE_LOCAL_FILE)`, and look the package up with `MATCH_KNOWN_PACKAGES`.

## Low

7. `restoreState`: MODE_DEFAULT isn't counted as loosening. Restoring "default" over a user's "ignore" can re-enable
   an op that no permission backs. Count `default` like `allow`.
8. installd restore of Android/data, obb and media: refuse symlink entries there (Android never makes them, and the
   files are served through MediaProvider). Clamp the root mode taken from the archive to 0700/0770.
9. SuServer starts one thread per connection with no cap (DoS only).

## Checked and fine
- installd extraction: fd-relative, every component `O_NOFOLLOW`, files `O_EXCL`, staging dir swap, no hard
  links/devices/fifos, setuid stripped, caches skipped, stall timeouts, SIGPIPE handled, restorecon afterwards.
- plait_backup grants: ECDSA signature, uid + package + cert binding, caller's own user only, revocation checked per
  call, manager must be the unmodified system app, privileged/system apps never restored, app frozen during restore,
  permissions limited to what the app requests.
- GrantProvider answers only uid 1000/0. Consent dialogs hide overlays. Policy decisions are pinned to the cert.
- Exec: env scrubbed (no LD_*/PATH), programs only from system partitions (canonical path), `sh -c` limited to one
  simple command, launchers/interpreters/app_process NEVER. User services refused. Relays blocked.
- The launcher runs only the system APK or a /data update Android accepted (same key). sepolicy additions are small.
- Plait Backup archives: Keystore-signed manifests, archives from another install need explicit consent, AES-GCM
  with PBKDF2 600k.
