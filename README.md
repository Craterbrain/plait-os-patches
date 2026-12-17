# PlaitOS patches

PlaitOS is built on [GrapheneOS](https://grapheneos.org) but is an independent project: it is **not affiliated with, endorsed by or supported by GrapheneOS**. Please report PlaitOS problems here, not to GrapheneOS.

🚧 **Under construction.** This repo holds the patch sets and the cloud-build scripts; what else belongs here (docs, licensing notes) is still to be decided.

- One folder per source repo (`frameworks_base` → `frameworks/base`, …), `git format-patch` series for a GrapheneOS tree (tag `2026111300`). Many are ports from crDroid / LineageOS / AICP and keep their original authorship.
- `apply-patches.sh [--check] PATCHES_DIR [TREE]` applies them to a synced tree (skips ones already applied).
- `vendor/plait` is the PlaitOS product layer (product makefiles, init scripts, SELinux policy, overlays, boot animation); `build-apps.sh` builds the apps it imports.
- **[BUILD.md](BUILD.md)**: how to build PlaitOS yourself, step by step.
- `crave-build.sh` builds **unsigned** target files in the cloud; signing happens on your own computer. No signing key is ever needed or accepted here.

## App sources (`apps/`)

The apps built into the ROM; `build-apps.sh` builds them into `vendor/plait` (the ROM build imports their APKs and signs them with the release key). DAVx5 and LocalSend are their developers' unmodified releases, fetched with a pinned checksum:

| App | Folder |
|---|---|
| Angel Launcher | `apps/angel-launcher` (submodule, [Craterbrain/angel-launcher](https://github.com/Craterbrain/angel-launcher)) |
| Loudness Boost | `apps/loudness-boost` |
| Plait Design (the shared look: theme, components, icons; the apps build against it) | `apps/plait-design` |
| Plait Backup | `apps/plait-backup` (ROM build: `./gradlew assembleRelease -PplaitRom=true`, no root fallback) |
| Plait Calendar | `apps/plait-calendar` |
| Network shares | `apps/plait-shares` |
| Plait Messages | `apps/plait-messaging` (a patch series on [GrapheneOS Messaging](https://github.com/GrapheneOS/Messaging), tag `19`) |
| Plait Broker, Plait Shield, Plait Scan | `apps/plait-broker` (modules `broker`, `shield`, `scanner`) |
| System tunnels (Tailscale and WireGuard for the whole phone, driven by Shield) | `apps/plait-tailscale` (a patch series on [Tailscale](https://github.com/tailscale/tailscale), commit `6dce0b211`; builds `tailscaled` and `plait-tunnels`) |
| Connect: KDE Connect for Android's back end with a PlaitOS front end (works with KDE Connect; not affiliated with KDE) | `apps/plait-connect` (GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL, like KDE Connect; `docs/UPSTREAM-DIFF.md` lists every change to KDE's code) |
| Plait Music, Plait Listen (books and podcasts), Battery Lab (not built into the ROM) | `apps/plait-music`, `apps/plait-listen`, `apps/plait-battery-lab` |

`plait-os/` is the maintainer's own tooling (ROM, OTA and app staging scripts, design docs, branding). Its paths are for the maintainer's machine; to build PlaitOS yourself, follow [BUILD.md](BUILD.md).

Clone with `git clone --recurse-submodules`.

## Licensing

Each part is under the licence of what it comes from: patches follow the file they change (Apache-2.0 for AOSP, MIT for GrapheneOS's own projects), Plait Broker follows Shizuku (Apache-2.0), and PlaitOS's own work is Apache-2.0. See [LICENSING.md](LICENSING.md); `REUSE.toml` has it per path and the texts are in `LICENSES/`.
