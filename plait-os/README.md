# PlaitOS

PlaitOS: a custom-signed GrapheneOS for the Pixel 8 Pro (husky), built from source with the PlaitOS release keys, with
a built-in privileged broker (Plait Broker), full app backups through Plait Backup, and its own apps and look. The
phone runs it with the bootloader **locked**; updates go out as signed OTAs (incremental from the installed build).
The public copy of the patch sets and app sources is github.com/Craterbrain/plait-os-patches.

## Layout
| Path | What |
|---|---|
| `rom-overlay/patches/` | One `git format-patch` series per tree project (`frameworks_base` → `frameworks/base`, ...). The commits live on the tree's `plaitos` branches; these are their exports. |
| `rom-overlay/vendor/plait/` | The PlaitOS product layer (`plait_husky`): the apps as prebuilts, init services, SELinux policy, framework overlay, boot animation. `scripts/sync-vendor.sh` copies it into the tree. |
| `docs/` | Designs and decisions: `plaitos-architecture.md`, `broker-capability-policy.md`, `plait-backup-design.md`, `plaitos-features-plan.md`, `peek-display-design.md`, `plait-settings-layout.md`, the security reviews, and `unified-look-handoff.md` (the current handoff for Codex). |
| `mocks/` | Design mock-ups (`graphite-refined`, `unified-apps`, `unified-settings`, ...) and the mock apps the Screenshot Studio builds from. |
| `branding/` | Boot animation and setup wizard artwork and their generator. |
| `research/notes/` | Notes behind the early research reports. |
| `work/` | Build output: `work/rom-<build>/` holds each signed build's OTAs and images (not in git). |
| `links/` | Symlinks (not in git): `grapheneos-src` (the tree, `~/grapheneos-2026100600`), `keys` (`~/plait-keys`, **back up offline, never commit**), `plait-broker`. |

## Scripts
| Script | What |
|---|---|
| `build-rom.sh` | The whole ROM: builds and stages every app (`stage-apps.sh`), syncs the overlay, builds, signs, prunes to the two newest builds. Run it as the `rom-full` watchdog preset (`watchdog preset run rom-full`). |
| `make-ota.sh`, `start-ota` | Full or incremental OTAs from the signed target files (presets `full-ota`, `inc-ota`); every OTA is checked by `check-ota.sh` against the Updater's rules first. |
| `push-app.sh` | Installs an app-only change on the phone as an update of the system app (re-signed with its ROM key). Not for Settings, SystemUI or the framework: those go out by OTA. |
| `stage-apps.sh`, `stage-*.sh` | Build the apps from their repos into `rom-overlay/vendor/plait`. |
| `build.sh` | `build.sh fast\|release m ...`: lunch plus one build command (single modules). |
| `sync-grapheneos.sh`, `rebase-plaitos.sh`, `adevtool-husky.sh` | Move the tree to a new GrapheneOS release and carry the `plaitos` branches over. |
| `flash-rom.sh` | Clean flash (erases the phone) and the separate lock step. |
| `settings-icons.py` | The Material Symbols drawables the Settings patches use. |
| `capture-app.sh`, `screenshot-profile.py`, `*-screenshot-studio.sh` | Screenshots of the apps with sample data. |
| `setup-swap.sh` | The 64 GB swap file builds rely on (`--remove` takes it out). |
| `crave/` | Applying the patch sets to a synced tree, and an (unused) Crave cloud build. |

## Rules
- Do not flash, relock or wipe without an explicit go-ahead.
- Keys stay outside this folder (symlink only). Never commit `links/` or `work/`.
