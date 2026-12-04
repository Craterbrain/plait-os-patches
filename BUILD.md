# Building PlaitOS

PlaitOS is GrapheneOS with the patches, apps and product layer in this repository. Building it is GrapheneOS's own
build process with three extra steps: apply the patches, build the apps, copy in `vendor/plait`. Where a step is
GrapheneOS's, this page links to [GrapheneOS's build guide](https://grapheneos.org/build) instead of repeating it.

PlaitOS is built on GrapheneOS but is **not affiliated with, endorsed by or supported by GrapheneOS**. Please don't ask
GrapheneOS for help with PlaitOS builds; open an issue here.

Supported device: **Pixel 8 Pro (`husky`)**. GrapheneOS release the patches are made on: **`2026111300`**.

A build you make is signed with **your own keys**. It installs and updates with those keys only: it can't take PlaitOS
release updates, and phones running PlaitOS releases won't accept it.

## 1. Requirements

Everything GrapheneOS lists under [Build dependencies](https://grapheneos.org/build#build-dependencies) (a supported
Linux distribution, 32 GiB of memory or more, about 250 GB of free disk space, `repo`, Node.js and yarn for adevtool,
OpenSSH), and for the apps:

- a JDK 21 or newer
- the Android SDK (`ANDROID_HOME`) with build-tools 36.0.0, an android-35 or newer platform, and the NDK and CMake
  (Plait Messages has native code; Gradle names the versions it needs if they are missing)
- `git`, `curl`, `python3`

## 2. Get the GrapheneOS source

Follow [Stable release](https://grapheneos.org/build#stable-release) with the tag above, including the tag
verification:

```sh
mkdir grapheneos-2026111300 && cd grapheneos-2026111300
repo init -u https://github.com/GrapheneOS/platform_manifest.git -b refs/tags/2026111300
# verify the tag as GrapheneOS's guide shows, then:
repo sync -j8
```

The rest of this page runs from the root of that tree unless it says otherwise.

## 3. Get this repository

Anywhere outside the tree (`PLAIT` below stands for its path):

```sh
git clone --recurse-submodules https://github.com/Craterbrain/plait-os-patches.git
```

## 4. Apply the patches

```sh
bash "$PLAIT/apply-patches.sh" "$PLAIT" .
```

It commits each patch in its project (the original author is kept) and skips patches that are already applied, so it
is safe to run again. `--check` lists what it would do without changing anything.

## 5. Build the apps and copy in vendor/plait

```sh
"$PLAIT/build-apps.sh"
rm -rf vendor/plait && cp -a "$PLAIT/vendor/plait" vendor/plait
```

`build-apps.sh` builds every app PlaitOS ships from `apps/` (Plait Broker, Shield, Scan, Backup, Calendar, Network
shares, Messages, Boost & EQ, Angel Launcher) and fetches DAVx5 and LocalSend from their developers' releases, checking
the SHA-256 pinned in each `fetch.sh`. The APKs land in `$PLAIT/vendor/plait`; they are never committed.

## 6. Google's vendor files

As in [Extracting vendor files for Pixel devices](https://grapheneos.org/build#extracting-vendor-files-for-pixel-devices):

```sh
yarn --cwd vendor/adevtool/ install
source build/envsetup.sh
PLAIT_MEM_BUDGET=off adevtool generate-all -d husky
```

`PLAIT_MEM_BUDGET=off` matters: one of the patches (`build_soong`) makes Soong print a note about the memory it plans
the build with, and adevtool stops on any line Soong prints to stderr. The variable turns that note (and the planning)
off for this one command.

## 7. Build

As in GrapheneOS's [Building](https://grapheneos.org/build#building) for the Pixel 8 Pro, with the PlaitOS product
`plait_husky` instead of `husky`:

```sh
source build/envsetup.sh
export BUILD_NUMBER="$(date -u +%Y%m%d%H%M)"   # a new number for every build
lunch plait_husky-cur-user
m vendorbootimage vendorkernelbootimage target-files-package otatools-package
```

Don't set `OFFICIAL_BUILD`: it would build GrapheneOS's update client for GrapheneOS's servers. PlaitOS adds its own
Updater, which installs updates from a file.

GrapheneOS's `script/finalize.sh` would name the results after the product (`plait_husky-…`), but its release script
looks for `husky-…`, so copy them by hand:

```sh
mkdir -p "releases/$BUILD_NUMBER"
cp "$OUT/obj/PACKAGING/target_files_intermediates/plait_husky-target_files.zip" "releases/$BUILD_NUMBER/husky-target_files.zip"
cp "$ANDROID_HOST_OUT/obj/ETC/otatools-packagelinux_glibc_x86_64_intermediates/otatools-packagelinux_glibc_x86_64" \
   "releases/$BUILD_NUMBER/husky-otatools.zip"
```

## 8. Your signing keys

Once, as in [Generating release signing keys](https://grapheneos.org/build#generating-release-signing-keys) and
[Encrypting keys](https://grapheneos.org/build#encrypting-keys), into `keys/husky`: the nine `make_key` keys, `avb.pem`
and `avb_pkmd.bin`, and `id_ed25519` (signs the install zip). Use your own name for `CN`. Keep them safe and back them up
offline: a phone you lock with them can only be updated with them.

## 9. Sign

As in [Generating signed factory images and full update packages](https://grapheneos.org/build#generating-signed-factory-images-and-full-update-packages),
without `finalize.sh` (step 7 did its job):

```sh
mkdir -p ~/.cache/plait-tmp
TMPDIR=~/.cache/plait-tmp script/generate-release.sh husky "$BUILD_NUMBER"
```

Signing needs several GB of scratch space. `TMPDIR` points it at your disk, because on many distributions `/tmp` is in
memory and too small.

The results are in `releases/$BUILD_NUMBER/release-husky-$BUILD_NUMBER/`: `husky-install-….zip` (and its `.sig`),
`husky-factory-….zip` and `husky-ota_update-….zip`. Incremental updates: `script/generate-delta.sh husky OLD NEW`, as in
[Generating delta updates](https://grapheneos.org/build#generating-delta-updates).

## 10. Install

Unpack the install zip and run its `flash-all.sh` with the phone in fastboot mode and its bootloader unlocked, as in
GrapheneOS's [command-line install guide](https://grapheneos.org/install/cli), then lock the bootloader. The phone's
yellow boot screen then shows the SHA-256 of your `avb_pkmd.bin`.

PlaitOS releases come with `install.sh`, which does the same steps but only accepts zips signed with the PlaitOS release
key, so it won't take your own build.

## Updating to a new GrapheneOS release

The patches are made on one GrapheneOS tag at a time. When this repository moves to a newer tag, `README.md` and this
page name it; sync the tree to that tag (`repo init … -b refs/tags/NEW && repo sync -j8`, see
[Updating and switching branches or tags](https://grapheneos.org/build#updating-and-switching-branches-or-tags)) and
start again from step 4.
