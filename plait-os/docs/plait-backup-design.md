# Plait Backup: full app backups on a locked PlaitOS, granted through the broker

Status: design 2026-11-12; ROM side built and compile-checked 2026-11-15 (not device-tested), see "Implementation" at the end. Replaces Seedvault (removed) and the DataBackup-fork routes (custom BackupTransport,
`ringo-transport`, `PlaitDataBackup`). Goal: a new app with DataBackup's UI and **root-equivalent depth**, on a
locked bootloader with no su, where only this app can ever get the access and only through a grant the broker signs.

## What "root depth" means (what DataBackup does with su)
Per app and user, DataBackup's archive is `apps/<pkg>/user_<id>/`: `apk.tar.zst` (base + splits), `user.tar.zst`
(`/data/user/<id>/<pkg>`, CE), `user_de.tar.zst` (`/data/user_de/<id>/<pkg>`, DE), `data.tar.zst`, `obb.tar.zst`,
`media.tar.zst` (`Android/data|obb|media/<pkg>`), plus a config with runtime permissions, app-ops and SSAID.
Restore installs the APKs, writes the data back owned by the app's uid with the right SELinux labels (including the
per-app MLS categories), then reapplies permissions, app-ops and SSAID.
Same limit as root: hardware-backed Keystore keys never leave the device, so apps that rely on them (banking,
Signal-style identity keys) need signing in again. Nothing can fix that, and that's by design.

## Why the broker alone can't do it
The broker runs as `shell` (`u:r:shell:s0`). `shell` cannot read or write `app_data_file` (DAC and SELinux neverallows),
and it must not be able to: whatever `shell` can do, `adb shell` can do, which would undo the locked-boot model.
So the data path needs a component that is already privileged in AOSP, and the broker becomes the **authority**
that decides who may use it, not the thing that copies data.

## Components
```
Plait Backup app (untrusted_app, app.plait.backup)
   │ 1. requestGrant(scopes)            ┌────────────────────────────────────┐
   ├──────────────────────────────────▶ │ PlaitBroker manager (system priv-app)│ consent UI, signs grant
   │ ◀────────── 2. signed grant ────── │ key: Android Keystore (StrongBox)   │ with its Keystore key
   │                                    └────────────────────────────────────┘
   │ 3. call + grant
   ▼
plait_backup system service (system_server, framework patch)
   │ verifies grant on every call, then uses existing privileged plumbing:
   ├─ installd (patched): stream app data out / in as tar, chown + restorecon on restore
   ├─ PackageInstaller sessions: install base + split APKs
   ├─ PermissionManager / AppOpsManager: runtime permissions, app-ops
   └─ SettingsProvider: SSAID
```
- **installd patch** (frameworks/native/cmds/installd): two new calls next to the existing
  `snapshotAppData`/`restoreAppDataSnapshot` (which copy CE and DE for rollbacks and already restorecon on restore):
  `streamAppData(uuid, pkg, userId, flags, fd)` writes a tar of CE, DE and the external `Android/data|obb|media`
  dirs (cache and code_cache excluded) straight into a pipe; `restoreAppDataStream(uuid, pkg, userId, appId, seInfo,
  flags, fd)` clears the dirs, extracts, chowns to the app's uid and runs `restoreconAppData`. installd already has
  the SELinux rights and capabilities for this, so no new SELinux domain is needed. Streaming avoids doubling
  storage with a temporary snapshot copy. installd only accepts calls from system_server (`ENFORCE_UID(AID_SYSTEM)`).
- **system_server service** (frameworks/base, like the OverlayManager patch): `IPlaitBackup` Binder service
  registered as `plait_backup`. The app opens pipes; the service passes the fd to installd and compresses or
  decompresses with zstd in between, so archives match DataBackup's `.tar.zst` parts. Restores force-stop the app
  first and refuse to run while it is the caller itself, the broker, or a core system package.
- **Grant authority**: the PlaitBroker manager app (system priv-app, already the only thing allowed to change broker
  policy).

## Signed grants
- Scopes: `backup.apps` (read app data + APKs + config), `restore.apps` (install + write data + permissions),
  optionally limited to a target list. Separate from the broker's command/Binder tiers: these are not shell
  functions, they are a new grant type.
- **Only one app can ever hold them.** The manager and the service both pin `app.plait.backup` to its signing
  certificate (SHA-256, oldest cert in the rotation history); a request from any other package or signer is refused
  without a dialog, the same way broker-forwarding apps are Blocked.
- Token: `{version, package, uid, certSha256, scopes, targets, issuedAt, expiresAt, grantId}` signed with an EC P-256
  key the manager generates in Android Keystore (StrongBox, non-exportable). The service learns the manager's public
  key from the manager itself over a system-only Binder call, and only trusts it if the manager is the system app signed
  with the PlaitOS key (pinned in the service).
- Verification on every call: signature, `uid == Binder.getCallingUid()`, the caller's package and cert, scope,
  target, expiry, and that `grantId` is not revoked (the manager can revoke; the service asks it at the start of each
  job, so a revoked standing grant stops the next scheduled run).
- Lifetimes: a one-off grant for a manual backup or restore (minutes); a **standing backup grant** for scheduled
  runs (until revoked, backup scope only). Restore grants are always one-off and always ask.
- Every issue, use and refusal goes into the broker's audit log.

## Why not the alternatives
- **Seedvault / BackupManager transports** (old Route D): apps can opt out (`allowBackup`, `dataExtractionRules`), the
  framework drops stopped apps, and the agent decides what it hands over. Not root depth. Seedvault is removed.
- **A new native daemon in its own SELinux domain:** needs app_data_file rights that AOSP neverallows, so system/sepolicy
  patches, and it duplicates installd's uid/label logic. installd already does exactly this for rollbacks.
- **installd's existing snapshot calls alone:** CE/DE only (no `Android/data|obb|media`) and they copy into
  `/data/misc_ce/<user>/rollback/`, doubling storage before anything can be read out. Useful as a reference for the
  restorecon path, not as the transport.
- **Giving the broker (`shell`) more power:** would hand the same power to adb.

## The new app
- Own repo and package `app.plait.backup`; UI and layout taken from DataBackup's `source-next` (GPLv3, so the app
  is GPLv3 too). The root/`su` and BackupTransport code is not carried over; the backend is the `plait_backup` service.
- Reads and writes DataBackup's archive layout, so archives made today on the rooted phone restore on PlaitOS
  (this also answers the README's open decision #4 about old archives).

## Build and test order
1. Remove Seedvault (ROM product packages, phone module, local artifacts, docs). Retire Route D.
2. Grant flow in the existing broker manager + a stub `plait_backup` service API (AIDL shared by app and service).
3. App skeleton on DataBackup's UI talking to the API.
4. Until PlaitOS is flashed: a **dev backend** on the current rooted phone (Magisk) that implements the same Binder API
   with su, so the app and the grant flow can be tested end to end now. It is never part of the ROM.
5. installd + system_server patches in the GrapheneOS tree; build `plait_husky`; test on the phone after the flash.
6. Restore drill before flashing: back up the current phone with the new app (dev backend), restore onto PlaitOS.

## Implementation (2026-11-15)
- installd (`frameworks/native` patch, `cmds/installd/PlaitBackup.cpp`): `plaitBackupAppData`, `plaitRestoreAppData`,
  `plaitBackupApks`, `plaitZstdDecompress`. zstd + tar done in installd (libzstd; `external/zstd` visibility patch).
  Restores walk paths with openat/O_NOFOLLOW, refuse entries outside `<pkg>/`, skip hard links/devices, chown to the
  app, restorecon. SIGPIPE blocked per thread while streaming.
- system_server (`frameworks/base`): `com.android.internal.plait.IPlaitBackup` + `PlaitBackupService` (`plait_backup`),
  `PlaitGrant` (Java twin of GrantToken). Trusts the manager only if `app.plait.broker` is a non-updated system app;
  caller uid/package/cert must match the grant; own user only. Deviation from the design: zstd lives in installd, not
  in system_server, and the manager is pinned by "system image, never updated" instead of a cert (no release keys yet).
- SELinux (`vendor/plait/sepolicy/private`): `plait_backup_service` (app_api_service), installd fifo + media_rw rules.
- App: Plait Backup 0.11 `SystemBackend` (picked when the service exists), same archives as the root backend.
- Known gaps: no quota project IDs on restored Android/data|obb|media; hard links inside app data are skipped; SSAID
  not restored.
