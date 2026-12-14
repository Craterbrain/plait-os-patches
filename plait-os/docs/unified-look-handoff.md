# Unified look + Messages redesign: handoff

Status as of 2026-11-24. Kept current by Claude so another agent (Codex) can finish. The user approved the mockups in
`plait-os/mocks/unified-apps/index.html` (shown on AVS), minus live location. Approved decisions:
- Scope: Plait apps (Broker, Shield, Scan, Backup), Phone (Dialer) + Contacts, and the Messages redesign.
- Messages is built by patching GrapheneOS's Messaging fork from source (not a new app).
- Layouts stay as they are; only the look is unified. Design rules: `plait-design/README.md`.

Nothing below is committed unless it says so: several repos already had the user's own uncommitted work in the same
files. Do not commit or push without the user's say-so. Never print or commit keys (`~/plait-keys`).

## Done

**plait-design** (`~/Projects/plait-design`, uncommitted): new `design/.../Patterns.kt` with `PlaitSearchField`,
`ListRow`, `PlaitAvatar` + `avatarTone(key)`, `PlaitFab`, `PlaitNavigationBar`/`PlaitNavItem`, `PlaitSheet`;
`SettingsGroup(inset, sidePadding)` in `Components.kt`; all shown in the sample app; README component table + Lists rule.
`./gradlew :design:assembleRelease :sample:assembleDebug` passes.

**Plait apps** (built, tests pass, not device-tested):
- Broker 0.41 (`~/Projects/plait-broker/broker`): shared search, grouped rows via `ListRow`, `PlaitNavigationBar`.
- Shield 0.9: blocklists as one `SettingsGroup(inset = 14.dp, sidePadding = 0.dp)`. Also has blocklist caching + daily
  Wi-Fi update (ListCache/Updater/UpdateJob, 9 tests).
- Scan 0.7: Network and Bluetooth devices as grouped rows (row-by-row shapes, hairline at 68 dp), device search field,
  `PlaitNavigationBar` (Network / Bluetooth / Tools).
- Backup 0.46 (`~/Projects/plait-backup`): grouped selection rows, `PlaitSearchField`, `PlaitFab` "Next", `PlaitSheet`
  filters; plus the new Delete backups flow (DeleteArchiveTest).
- Install: `~/Projects/plait-os/scripts/push-app.sh broker|shield|scan|plait-backup` (adb); ROM: `scripts/stage-broker.sh`.

**Phone / Contacts** (DONE: compiled with `m Dialer Contacts`, committed on the tree's `plaitos` branches, patches
re-exported to `rom-overlay/patches/packages_apps_{Dialer,Contacts}` — exported files are uncommitted in plait-os):
- Dialer 0008: app header "Phone 23.0" inside `MainToolbar`; 3 soft letter-tile tones; `plait_header_colors` keeps the
  strong colours for the in-call background (white text); FAB colours `plait_fab`/`plait_on_fab` (support FAB stays round).
- Contacts 0003: FAB 16 dp rounded on the primary container (drawable, ripple mask, `ViewUtil` outline); 3 soft letter
  tiles + `plait_header_colors` for the contact page header; "Contacts 1.7.34" title (`PeopleActivity.setTitle` +
  `util/PlaitTitle.java`).
- FIXED: Contacts' PlaitOS commits were on a detached HEAD (rebase-plaitos.sh only carries `plaitos` branches, so a
  GrapheneOS update would have dropped them); a `plaitos` branch now holds them. Export command, per project:
  `git -C <proj> format-patch -q --no-numbered -o <patches>/<dir> m/refs/tags/2026100600..plaitos`.
- Not device-tested: needs a ROM build (`rom-full`) and an OTA.
- The call log now groups card corners by day in `CallLogAdapter` (Dialer patch 0009).

## Messages

Implemented in `~/Projects/plait-messaging` (branch `plaitos`, uncommitted; submodules initialised with
`git submodule update --init --recursive` — vcard + giflib):
- Theme: `ui/core/Theme.kt` `AppTheme` now uses the plait-design shapes (6/8/10/14/28 dp) and type scale (12 sp
  floor), copied (not depended on). Bubbles already matched the mock (incoming surfaceContainerHigh, outgoing
  primaryContainer).
- The attach sheet is a popup with 28 dp top corners and tonal tiles arranged four per row. Gallery opens the existing media picker, Camera opens full-screen capture, and Files attaches selected images or videos. Voice and Contact retain their existing actions. Location adds a one-time position and OpenStreetMap link. Notes appends text from a document. The launchers live with the attach button so their results arrive after the sheet closes.
- New callbacks threaded Screen → ComposerSection → ComposeBar → AttachmentMenu: `onAttachContentUris`,
  `onAppendMessageText` (`ConversationScreenModel.onAppendMessageText` → draft delegates `appendMessageText`).
- Tests: `app/src/test/.../composer/ui/AttachSheetTextTest.kt` (location text, note trimming).
- Scheduled send queues text and subjects, preserves the selected SIM, and rearms on boot. Each conversation shows pending messages and provides retry or removal.
- Selfie GIF previews the front camera and encodes ten frames on-device. Local sticker folders and recent GIFs use the system document picker. Online search opens GIPHY in the browser, and the user saves a GIF before attaching it.
- Conversation rows are grouped by position. The title shows the muted version and the top-right gear opens Settings.
- Debug build, release build and 2,474 JVM tests passed. A host check decoded all ten frames from the native GIF encoder. Camera capture, MMS delivery and exact-alarm delivery still need a phone.

### Setup notes

Fork: `~/Projects/plait-messaging`, branch `plaitos` from GrapheneOS tag `18` (= the prebuilt APK version in
`external/Messaging`). `local.properties` points at `~/Android/Sdk` (platform 37, NDK, CMake). Gradle 9.8.2, AGP 9.5,
Kotlin 2.4 — plait-design uses older versions, so an `includeBuild` may not work; fallback: copy the plait-design tokens
(PlaitShapes, PlaitTypography, Graphite scheme, PlaitExtras) into Messaging's `ui/core/Theme.kt` `AppTheme`.

Where things are (all Compose):
- Theme: `src/com/android/messaging/ui/core/Theme.kt` (`AppTheme`, own rounder shapes).
- Attach button: `ui/conversation/composer/ui/ConversationComposeMessageField.kt` → `ConversationComposeAttachmentMenu`
  (a DropdownMenu: Gallery → `onMediaPickerClick`, Audio → `onAudioAttachClick`, Contact → `onContactAttachClick`).
  Replace with an attach sheet (grid of tonal tiles, 4 columns, recent photos on top) per the mock.
- Picked content: `ConversationMediaPickerDelegate.onPhotoPickerMediaSelected(contentUris)` →
  `ConversationAttachmentsRepository.createDraftAttachmentsFromPhotoPicker` accepts any `content://` URI but keeps only
  image/video. So Files (image/video via SAF), GIFs (image/gif) and Stickers (image files) can reuse it.
- Draft text: `ConversationDraftEditorDelegate` — programmatic text changes must bump `messageTextRevision`
  (`DraftEditorState.withMessageTextRevisionAfter`); add an `appendMessageText` for Location and Notes.

Attach items to build (no live location — the user dropped it):
| Item | Plan |
|---|---|
| Gallery, Camera, Voice, Contact | existing actions |
| Files | SAF OpenMultipleDocuments (image/*, video/*) → onPhotoPickerMediaSelected |
| GIFs | offline: SAF image/gif; online search only opt-in (sends search words to a GIF service) |
| Stickers | local images (SAF / an imported pack) → same path |
| Location | one-time: LocationManager.getCurrentLocation → text "📍 lat,lon ±acc m" + OpenStreetMap link; needs location permission |
| Notes | SAF text/plain → append its text |
| Schedule send | new: hold the message, exact alarm, send at the time; survives reboot |
| Selfie GIF | new: short front-camera burst → GIF on the phone, under the carrier MMS limit (~1 MB) |

Deployment uses `vendor/plait/messaging` and `scripts/stage-messaging.sh`. PlaitMessaging overrides the bundled Messaging module, keeps `com.android.messaging`, and uses version code 20000019. The previous ROM APK used the upstream signature. The replacement uses the Plait ROM signing path, and upgrade behavior for existing app data needs an OTA device test.
