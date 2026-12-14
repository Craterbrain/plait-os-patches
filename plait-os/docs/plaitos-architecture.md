# PlaitOS architecture

Status: started 2026-11-05. Goal: GrapheneOS on the Pixel 8 Pro (husky) with PlaitOS additions, **bootloader
locked with your own AVB key** after installation. Priorities, in order: the broker, then overlays. eBPF tracing
and sandboxed runtimes come later.

## Ground rule: locked bootloader means everything is signed
- Lock with your key: `fastboot flash avb_custom_key ~/plait-keys/avb_pkmd.bin`, then `fastboot flashing lock`.
  Boot shows the yellow "different OS" notice with your key fingerprint; verified boot is fully enforced.
- No runtime overlayfs over system, vendor or product: dm-verity rejects it, by design.
- Every change is either **built into the image** (signed by your key) or a **signed update in /data** that
  Android already verifies (updated system apps, runtime resource overlays, APEX).
- Updates are OTAs signed by you, sideloaded from recovery (works while locked) or served by your own update
  server. The stock Updater points at GrapheneOS's server and must be repointed or disabled.
- The avbroot repack route can't add SELinux policy or privileged apps cleanly, so PlaitOS is a source build.

## 1. Broker: an init service in the shell domain (priority 1)
```
 client app ──Binder (Shizuku API)──▶ plait_broker daemon (uid shell, u:r:shell:s0, started by init at boot)
   (untrusted_app, unchanged)            ├─ per-app policy: Restricted / Permissive / Denied, capabilities
                                         └─ consent + audit UI: PlaitBroker app (system_ext priv-app)
```
- init starts `/system/bin/sh /system_ext/bin/plait-broker` with `seclabel u:r:shell:s0` (`plait_broker.rc`), the
  same way AOSP's console service enters the shell domain. The launcher runs `app_process` on the broker app's APK.
- **No SELinux changes.** Decided 2026-11-05 after the Magisk PoC: a dedicated `plait_broker` domain worked for plain
  commands, but `pm`, `cmd`, `settings` and `dumpsys` hand their pipes to whichever service they call, and dozens of
  service domains carry explicit rules for `shell`; a new domain would need all of them copied (they failed in the PoC
  with "Failed transaction"). Android also forbids transitions into `shell` except from init, adbd, runas and zygote,
  so commands cannot be moved there from another domain. And the isolation gain is small: whatever can command the
  broker gets what the broker runs. `shell` is already an app domain, so apps reach it with existing rules; this is
  what Shizuku gets over adb, without adb or root.
- The security boundary is the broker's per-app policy (broker repo README): commands as argument lists with no
  shell chaining, Binder calls by method name, the installer guard, and the warning dialog for installer names.
- Third-party "modules" are ordinary apps in their usual sandbox; no module code runs in a privileged process.
- Updates without reflashing: the app is a priv-app in the image; a newer APK signed with the same key installs into
  /data, and the daemon restarts onto it (it exits when the app changes; init restarts it).

### Tampering and hijacking safeguards (locked bootloader)
- Launcher and init service live on system_ext, verified by AVB. The launcher only runs the system copy of the APK,
  or an update Android accepted as an update of that system app (same signing key); anything else falls back.
- The daemon refuses to run unless the manager app is the system app, and only the manager may change policy or
  answer questions. A client's package must belong to its Binder-verified uid.
- Decisions are pinned to the app's signing certificate (oldest in the rotation history), so a recycled uid does
  not inherit another app's grants.
- Consent and installer dialogs hide other apps' overlays (tapjacking). Waiting questions are limited per app.
- On the current phone the same layout runs from the Magisk module (`plait-broker-magisk.zip` v1.0): app and launcher
  at their ROM paths, a boot loop standing in for init, `u:r:shell:s0`, no `sepolicy.rule`.

## 2. Overlays (priority 2)
- **Build time:** `vendor/plait` (source of truth: `rom-overlay/vendor/plait`, copied into the tree by
  `scripts/sync-vendor.sh`). It defines the product `plait_husky` = stock `husky.mk` + `config/plait.mk`, so no
  adevtool-generated or device file is edited. `lunch plait_husky-cur-user` (default in `scripts/build.sh`).
  `plait_husky/cmds-for-envsetup.sh` forwards husky's per-product BUILD_ID.
  Contents: PlaitBroker, PlaitDataBackup (+ its privapp-permissions/sysconfig XMLs); next the broker daemon's
  init service and sepolicy, and resource overlays (RROs) for config defaults.
- **Run time, resources only:** RROs installed into /data can change system resources (config values, strings)
  if signed with a key the image trusts. Code and HALs always go through the build.
- **Run time, larger pieces (later, only if needed):** APEX modules signed with your own APEX keys can update
  from /data while locked.

## 3. eBPF tracing (later)
Android only lets bpfloader load programs, at boot, from the system partition. eBPF is possible but baked into
the image, which fits a locked phone.

## 4. Sandboxed runtimes (later)
Local inference runtimes and Matrix/SMS daemons are ordinary apps, given extra powers through the broker.
microG needs signature spoofing, which GrapheneOS deliberately lacks; sandboxed Google Play already covers it.

## Order of work
1. `vendor/plait` builds: `m PlaitBroker PlaitDataBackup` for `plait_husky`. Done 2026-11-05.
2. Broker as an init service in the shell domain (launcher + `.rc`, no SELinux changes); Magisk module v1.0 mirrors it.
3. Generate the full release key set (only AVB and OTA keys exist in `~/plait-keys` so far: releasekey,
   platform, shared, media, networkstack, sdk_sandbox, bluetooth, nfc and APEX keys are still needed), sign
   target-files, build an OTA. Flash once unlocked (wipes the phone: backup/restore must be ready first).
4. `avb_custom_key` + lock; confirm a sideloaded OTA installs while locked.
