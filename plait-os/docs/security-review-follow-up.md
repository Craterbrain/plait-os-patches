# PlaitOS security review follow-up

**Status: Resolved.** The November 23 review closed nine follow-up items across four batches. Eight fixes landed in the source or ROM overlay, and the signed OTA ordering behavior was accepted. Device verification is tracked in the checklist below.

## Batch 1 — Release tooling and OTA validation

- [x] **Medium · Authenticate factory archives before running their scripts.** Flash preflight now requires `PLAIT_FACTORY_SHA256` from an authenticated release record. Preflight also compares the embedded AVB key to the local public key. Flashing verifies the digest again on a private copy before extracting it. Local fixture checks rejected missing and incorrect digests and accepted the pinned archive. [Factory flash script](../scripts/flash-rom.sh)
- [x] **Medium · Fail closed when an app build fails.** The script stops on Gradle failure and validates package and version from the copied APK before signing. An explicit prebuilt can use `--apk PATH` and an exact version pin via `--version-code N`. Local fixture checks covered failed builds, wrong packages, old versions, wrong version pins, and both prebuilt paths. [App update script](../scripts/push-app.sh)
- [x] **Medium · Validate the bundled Updater configuration.** The ROM build inspects the APK and requires the Plait boolean that disables server updates in every resource configuration. The guard passed against the existing target-files archive and rejected fixtures with enabled or missing settings. [Updater check](../scripts/check-rom-updater.sh)
- [x] **Accepted · Signed OTA ordering.** The November 23 decision keeps equal-timestamp signed releases installable and leaves AVB rollback indexes unchanged. The Updater verifies the PlaitOS signature first. Source and artifact review found that the Updater and update_engine accept equal timestamps, and libavb accepts equal rollback indexes. The reviewed full OTA carries timestamp `1792205954` and patch level `2026-11-01`. Its vbmeta rollback index `1793491200` matches that patch-level date. The bootloader's stored index was outside the scope of source verification. Spare-device testing is optional. Revisit the decision if PlaitOS adds another signing key or signer. [Equal-timestamp patch](../rom-overlay/patches/packages_apps_Updater/0003-PlaitOS-install-from-file-accepts-the-installed-buil.patch)

## Batch 2 — Framework permissions and restore scope

- [x] **Medium · Scope app downgrade approval to one install.** Settings now requires the owner to name an installed non-system app. Package Manager only consumes that approval for an explicitly requested, non-staged owner ADB downgrade of the named package. The approval expires after an hour or at boot. A host concurrency check confirmed that one of 64 competing sessions could consume the same approval. [Package Manager patch](../rom-overlay/patches/frameworks_base/0096-PlaitOS-scope-downgrade-approval-to-one-explicit-owner-install.patch) · [Settings patch](../rom-overlay/patches/packages_apps_Settings/0019-PlaitOS-approve-a-downgrade-for-one-named-app.patch)
- [x] **Medium · Narrow phone-data restore access.** The service uses fixed backup and deduplication query shapes. MMS cleanup and attachment writes are limited to rows the same restore grant just created. Query output uses a service-owned reliable pipe, a two-minute deadline, and at most two workers. Backup 0.44 is staged with support for the new call and falls back to the existing call on older ROMs. [Phone-data patch](../rom-overlay/patches/frameworks_base/0097-PlaitOS-constrain-phone-data-queries-and-MMS-restore-writes.patch)

## Batch 3 — Dialer recording attribution

- [x] **Low · Verify the origin of call recordings.** Dialer now requires its own MediaStore package ownership and the exact directory the recorder uses. Existing recordings with those fields still match. Audio with another owner or missing ownership is excluded. The Dialer build and six SQLite selection cases passed. [Dialer ownership patch](../rom-overlay/patches/packages_apps_Dialer/0007-PlaitOS-list-only-Dialer-owned-call-recordings.patch).

## Batch 4 — Broker

Broker 0.39 was rebuilt from the current working tree and staged in the ROM overlay. The framework patch and this APK need to ship together.

- [x] **Medium · Scope Shizuku placeholder visibility to the Android user.** Broker publishes full Android UIDs at startup and on policy changes. The framework reads a new settings key, so legacy app-ID grants cannot be reused as owner-profile UID grants. Broker checks the stored value before recording publication and retries failures using the latest policy. A host check covered a dropped write, profile UID replacement, and revocation. [Framework patch](../rom-overlay/patches/frameworks_base/0098-PlaitOS-scope-Shizuku-placeholder-visibility-to-full-UIDs.patch), [Broker publisher](../links/plait-broker/broker/src/main/java/app/plait/broker/server/ShizukuPlaceholder.java).
- [x] **Medium · Normalize installer package-source provenance.** Broker assigns local-file provenance to all sessions it creates. The framework applies restricted settings to first installs with that source. [Broker installer guard](../links/plait-broker/broker/src/main/java/app/plait/broker/server/InstallGuard.java).

## Pending device verification

No device was connected during closure. These checks remain pending.

- Exercise the Settings approval flow and the one-install downgrade scope on the patched framework.
- Exercise phone-data restore with Backup 0.44 and the paired framework. Check append, deduplication, and preservation of existing messages.
- Check playback, sharing, and deletion of an older Dialer recording.
- Verify Shizuku placeholder discovery in separate profiles and after revocation with the paired framework and Broker APK.
- Verify restricted settings after a first install through Broker.
- Check Peek notification visibility under lockdown and with a locked work profile.
- Check that privileged framework and Broker operations are rejected across Android profiles.
