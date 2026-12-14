# Plait Listen 0.18.0 audit

Baseline `1f1f365`. Locations identify the baseline where supplied by lint or independent review. Kotlin files are under `app/src/main/java/app/plait/listen`. Device-only verification is listed at the end.

## A. Exported components and session

| ID | Severity | Location | Failure | Fix and verification |
|---|---|---|---|---|
| A1 | High | AndroidManifest.xml:21, MusicActivity.kt:99, Playlists.kt:111 | A playlist VIEW or SEND could pass an arbitrary URI for Listen to open with Listen’s permissions, and the stream had no size cap. | Only granted content URIs reach the external import. Typed parcel retrieval fails closed. Import caps bytes, lines and line length, and checks M3U/PLS contents. Listed paths are lookup keys against scanned tracks and never opened. `AuditInputTest.playlistSniffsContentsAndCapsInput`, seeded playlist tests, and device share/import checks. |
| A2 | Medium | AndroidManifest.xml:21, AndroidManifest.xml:58 | The exported activity inherited the app’s task affinity. Three system job services declared exports they did not need. | Empty affinity on the exported launcher and callback activity. Keep singleTop for browser returns. Job services are private and retain BIND_JOB_SERVICE. Verify the packaged manifest and run scheduled jobs on Android. |
| A3 | High | MusicActivity.kt:99, AbsScreens.kt:206, AbsClient.kt:303 | The exported custom scheme accepted callbacks into a shared slot before verifying state, so unrelated intents could replace pending results. | Strict one-use, five-minute callback bound to the pending state. Only code and state are accepted, and the direct exchange is bound to the original server and random S256 verifier. Android custom schemes do not authenticate the sender, so this treats all incoming intents as untrusted and does not use referrer strings as proof. `AuditInputTest.oauthAcceptsOnlyOnePendingCallback`. |
| A4 | High | PlaybackService.kt:287 | Package-only custom-command admission and default playlist mutation commands did not give every entry point an explicit trust check. | Compare package and UID, gate dispatch as well as advertisement, reject external media-item injection, and retain built-in transport commands. Inspect the installed app with a foreign controller and system media controls. |
| A5 | Medium | PodcastRepository.kt:66 | Legacy dynamic registration failed lint. Completion must come from the separate DownloadProvider UID, and any broadcast claiming a download ID is untrusted. | Export through ContextCompat, require the exact action and a positive ID, match only rows with an app-recorded ID and query DownloadManager for status and URI. `AuditInputTest.spoofedDownloadIdCannotReconcileUnrelatedEpisodes`. |

The playlist and OAuth filters must remain exported for Files, share sheets and browsers. Neither launches an intent supplied in extras. The sleep receiver and playback service are private. The two PendingIntent creation sites explicitly use FLAG_IMMUTABLE. The merged manifest retains Media3’s Bluetooth validation activity because it is required for AVRCP validation on API 36 and 37. It requires BLUETOOTH_PRIVILEGED and finishes immediately without reading extras. AndroidX’s DUMP-protected ProfileInstallReceiver is removed from the manifest, while its private startup initializer still installs profiles.

## B. Parsers and input limits

| ID | Severity | Location | Failure | Fix and verification |
|---|---|---|---|---|
| B1 | Medium | AbsClient.kt:52, AppleClient.kt:62 | Server and Apple JSON took untrusted nesting straight to a recursive parser. A small deeply nested response could exhaust the stack. | Share a depth preflight with podcast chapter and SponsorBlock JSON, reject lenient comments/quotes that can defeat the preflight, and apply a 2 MiB Apple response cap. `AuditInputTest.seededJsonInputs`. |
| B2 | Medium | PodcastScreens.kt:373, Ytdlnis.kt:34, LibraryFilter.kt:247 | Repeated damaged HTML tags could cause repeated scans. Filter and title matching accepted unbounded strings. The episode-word pattern contained literal backspaces. | Linear, size-bounded notes preprocessing, fixed-size channel tag windows, bounded filter/title matching and real word boundaries. `AuditInputTest.seededNotesFilterChapterAndFilenameInputs`, `YtdlnisTest`. |
| B3 | Medium | Mp3Tags.kt:119, FlacTags.kt:80, Mp4Tags.kt:334, OggTags.kt:110 | Declared tag lengths allocated memory before checking actual stream bytes. MP4 chunk tables could repeatedly hash the same region. Ogg could walk arbitrarily many pages looking for headers. | Read large ID3/FLAC payloads incrementally, cap frame/box/page and chunk table counts, and bound MP4 sample hashing to the actual amount of media data. Seeded format tests and existing ffmpeg round-trips. |
| B4 | Medium | AbsModels.kt:47, 53 | Extreme timestamps could overflow a track’s end, and chapter mapping scanned the full track array for each chapter. | Bound media offsets before microsecond conversion, cap arrays and locate each chapter’s track by binary search. `AbsProtocolTest.serverTrackTimesCannotOverflowMediaOffsets`. |

### Seeded mutation matrix

Plain JUnit, fixture-based truncation, bit flips and four-byte overwrite mutations. Every case gets a one-second deadline, and tests also have an overall deadline. The harness surfaces unexpected exceptions instead of treating them as parse rejection. Tag writer tests assert that the input file is byte-for-byte unchanged even when staging fails.

| Inputs | Mutations | Tests |
|---|---:|---|
| ID3v2.3 and v2.4, each with ID3v1 tail and valid MPEG frames | 4,000 | `Mp3TagsTest.seededId3ReadsAndWrites` |
| MP4 with Nero and QuickTime chapters, plus ilst editing | 2,000 | `Mp4TagsTest.seededMp4ChaptersAndWriter` |
| Native FLAC, Ogg Vorbis and Ogg Opus | 6,000 | `LosslessTagsTest.seededLosslessReadsAndWrites` |
| RSS, Atom, OPML, M3U and PLS | 10,000 | `AuditInputTest.seededXmlAndPlaylistInputs` |
| Podcast chapters, SponsorBlock, Apple, Audiobookshelf, Jellyfin and Subsonic JSON | 12,000 | `AuditInputTest.seededJsonInputs` |
| HTML notes preprocessing, filter queries, filename/title/chapter inputs | 6,000 | `AuditInputTest.seededNotesFilterChapterAndFilenameInputs` |

Android’s final HTML rendering runs on device. The host checks the preprocessing, and the device checks verify that remote images are absent and only web links are actionable. MP4 writer descent uses fixed container paths. The smart-rule evaluator supports one nested group in the editor.

## C. Files, storage and secrets

| ID | Severity | Location | Failure | Fix and verification |
|---|---|---|---|---|
| C1 | High | AudioFileSaves.kt:220, 382, 420, 448 | A separate read verified the destination before the journal update. The newly opened write descriptor could represent changed bytes by the time it was truncated. Recovery also followed filesystem paths based on private journal state. | Verify staged content and rehash the same destination descriptor used for truncation, after the durable journal write. Recovery also rechecks its destination. Constrain backup and journal paths to private, non-symlink children, bound journal size and avoid following links during cleanup. All formats use this shared copy-back path. Existing failed-verification fixtures and device save/recovery checks cover staging and Android’s descriptor path. A separate process writing the same inode concurrently cannot be made transactional by MediaStore. |
| C2 | Medium | AndroidManifest.xml:17 | Android 12+ can allow device transfer even when allowBackup is false. | Explicit cloud and device-transfer exclusions for all Android backup domains plus legacy full-backup exclusions. Verify the packaged manifest and resources. |
| C3 | Medium | MusicServerProtocol.kt:187, AbsClient.kt:303, PodcastRepository.kt:74 | Internal generated string representations could expose sign-in material, and exceptions from network calls could include URLs. | Redact Jellyfin’s intermediate auth and Audiobookshelf SSO representations. Podcast and Apple network diagnostics avoid exception detail. Credentials remain in no-backup files encrypted with distinct hardware-backed Keystore aliases as supported by the phone. `AbsSecretsTest`, `AbsProtocolTest`, and release inspection. |
| C4 | Low | Playlists.kt:182, ServerRepository.kt:630 | Relative traversal components were silently dropped for playlist matching. Newlines in export metadata could become additional lines. Offline journal names relied on the producer supplying a UUID. | Reject parent traversal as a filesystem match, make export fields single-line, and hash offline filenames. Keep reviewing new user-derived names against these constraints. |

Downloaded server tracks use hashed cache keys and numeric filenames. Podcast downloads created by Listen use generated names. ytdlnis links are read-only MediaStore references. Playlist export uses the granted destination URI and never opens paths recorded in the playlist.

## D. Network

| ID | Severity | Location | Failure | Fix and verification |
|---|---|---|---|---|
| D1 | High | AndroidManifest.xml:18, AbsClient.kt:76, AppleClient.kt:57 | The app-wide cleartext setting gave fixed Internet services no platform restriction. Server credentials could go over public HTTP. | Network security config blocks cleartext for the fixed services and common Apple artwork domains. App clients require HTTPS for the Apple/SponsorBlock/YouTube services and constrain server HTTP to local endpoints. Dynamic podcast HTTP remains supported. `ServerAddressTest`, `PodcastNetworkTest`, live server checks. |
| D2 | Low | AbsClient.kt:68 | Lint identified a custom X509 trust manager. | Keep it for explicit homelab certificate pins. Platform trust applies unpinned, and a pinned host requires the exact leaf fingerprint. `AuditInputTest.wrongCertificateIsRejectedEvenIfPlatformWouldTrustIt` and `invalidUnpinnedCertificateIsRejectedByPlatform`. Recheck the device certificate approval flow when TLS code changes. |

Network Security Config cannot express a user-chosen feed or a dynamic CIDR allowlist, so the base config permits HTTP and the server client enforces the LAN check. Feed, image and chapter requests use the unauthenticated client. RSS enclosures go through the ordinary Media3 HTTP datasource or DownloadManager without backend authorization. Server streams and covers are resolved separately, keyed to an existing server. Authorized redirects remain on the same scheme, host and port. Subsonic’s query-authenticated stream and cover calls do not follow redirects. Server metadata responses have a byte cap, and media streams use timeouts and incremental reads.

## E. Correctness, lifecycle and independent review

| ID | Severity | Location | Failure | Fix and verification |
|---|---|---|---|---|
| R1 | Medium | MusicActivity.kt:434 | A server-only projection could look complete while local scan results were still pending. Restoring a mixed queue at that point discarded local tracks. | Wait for the local MediaStore result when permission is granted, and avoid queue restore on a failed scan until it can be retried. `MusicServerProtocolTest.mixedQueueWaitsForMediaStoreWhenPermissionIsGranted`, device mixed queue restart. |
| R2 | Medium | ServerRepository.kt:277 | A malformed record or permanent HTTP failure could stall report replay and prevent library refresh. | Read and classify reports independently. Drop corrupt or permanently rejected reports. Retain transient failures for retry and run upload separately from refresh. Pending reports for the same session stay ordered. `MusicServerProtocolTest.corruptAndRejectedReportsDoNotPreventLaterSessionsFromUploading`. |
| R3 | Medium | MusicServerProtocol.kt:410 | Forgetting the password broke Subsonic authentication without marking the server for sign-in. | Hide and guard Forget password for Subsonic, mark missing credentials as rejected for both API and stream calls. `MusicServerProtocolTest.missingSubsonicPasswordMarksTheServerForSignIn`. |
| R4 | Medium | MusicServerProtocol.kt:507 | Song and album radio passed their IDs to the artist-only endpoint. | Route those seeds to getSimilarSongs and artist seeds to getSimilarSongs2. Routing test and Navidrome integration. |
| R5 | Medium | MusicServerProtocol.kt:250 | A Jellyfin play submitted both session reporting and an explicit mark-played request. | The real 10.11.11 server incremented on Start only. On a fresh track baseline, Start, Progress, explicit mark and Stop returned counts 0, 1, 1, 1, 1. On an already-played track the counts were 1, 2, 2, 2, 2. Double counting was not reproduced. Removed the redundant explicit mark for Jellyfin and retained its session lifecycle. `MusicServerIntegrationTest.jellyfinCountsOnePlayAndKeepsTheRangeRepresentation`. |
| R6 | Medium | MusicActivity.kt:1325 | Deleting a server playlist acted immediately and had no Undo. | Confirm in a dialog that identifies the server. Check Cancel leaves the server playlist intact and Delete removes it on device. |
| R7 | Medium | ServerRepository.kt:302, AbsMedia.kt:65 | Reopening at a byte offset could pick a different stream quality and start interpreting a different encoding at that offset. | Media3’s ProgressiveMediaSource creates one data source per period. ProgressiveMediaPeriod repeatedly opens that source at extractor-selected positions. Against Jellyfin 10.11.11, the same original stream returned HTTP 206 MP3 for offsets 0 and 64, while changing quality on the offset-64 request to AAC at 32 kbps returned HTTP 200 AAC. Pin quality and the local-versus-network representation in the per-period datasource across reopens. Host and live range integration tests cover the reuse. Device check covers a real seek across a network transition. |
| R8 | Medium | ServerRepository.kt:404 | One failed download skipped the rest of the kept playlist. | Isolate errors per track and keep retry status. `MusicServerProtocolTest.keptPlaylistContinuesAfterAnUnavailableTrack`. |
| R9 | Medium | AbsSyncJob.kt:21 | The last started job replaced the handle for earlier jobs, so stopping one cancelled the wrong coroutine. | Track work by job ID, cancel only the corresponding job, and cancel the scope on destroy. `MusicServerProtocolTest.stoppingOneJobDoesNotCancelAnother`. |
| R10 | Medium | MusicServerProtocol.kt:213, 430 | A fast phone clock could put the incremental cursor ahead of the server and miss changes. | Use Jellyfin’s HTTP Date and a five-second overlap. Subsonic uses server scan state where provided and otherwise the server Date. No phone-clock fallback for the cursor. `MusicServerProtocolTest.incrementalCursorUsesServerClockWithOverlap`, live index tests. |
| R11 | Medium | MusicActivity.kt:1291 | Another playlist edit while a save was running was silently lost. | Inform the user that the current edit is still saving and to retry. Device test with a throttled server. |
| R12 | Medium | ServerRepository.kt:279 | Applying a copy of stale settings could revert a concurrent library or quality update. | Transform the latest server record under the same monitor used to persist it. Check concurrent library refresh and quality/visibility edits. |
| R13 | Low | ServerRepository.kt:339 | Search could wait behind a full library scan. | Return remote results directly and update the local cache separately. Verify responsiveness during an index and use the same pattern for future interactive requests. |
| R14 | Low | MusicActivity.kt:1251 | Radio-only server tracks were missing from the restored queue lookup. | Index radio rows before starting playback and resolve saved server IDs outside the visible projection. Verify restart of a radio queue including a row outside the visible library. |
| R15 | Low | MusicActivity.kt:648 | Hiding the current track removed its Now Playing details. | Fall back to the unfiltered local or server index. Verify hiding the current track preserves its playback actions. |
| R16 | Low | MusicPlaybackReports.kt:46 | A play threshold reached during a transition could be attributed to the new track position or session. | Pass history’s sample position and keep the departing playback session available for the report. `MusicServerProtocolTest.departingPlayUsesItsOwnPositionAndSession`. |
| E1 | Medium | ListenDatabase.kt:145 | Migrations had no end-to-end data preservation test and the upgrader could only be invoked with the latest target. | Reuse ordered schema migrations for new installs and upgrades. `ListenSchemaTest.realSqliteMigratesEveryVersionAndRefusesDowngrade` drives the production SQL with SQLite and checks old columns and data after each step, foreign keys, integrity and downgrade rejection. |
| E2 | Medium | MusicLibrary.kt:152, 216 | Sample rate was guarded by an invalid extension constant and referenced outside that check. | Use the guarded TIRAMISU extension 15 column in both the projection and lookup. On providers that lack optional columns the fallback still loads tracks. Release lint plus old/new device checks. |
| E3 | Medium | PlaybackService.kt:377, MusicPlaybackReports.kt:22 | A custom positive result code and unacknowledged unstable Media3 APIs failed lint. | Return success with a duplicate marker in the result extras and opt in only on the transition callback. Release lint and queue duplicate check. |
| E4 | Low | SmartPlaylistScreens.kt:54 | Editor rows were exposed as mutable Compose state. | Hold a read-only list and publish a fresh copy for each change. Verify add, edit and remove after restoring the editor. |
| E5 | Low | AudioFileSaves.kt:479 | StaticFieldLeak flags the singleton. | Only an application context is retained, as required for process-wide recovery. Keep the constructor private. |
| E6 | Low | PodcastRepository.kt:406 | StaticFieldLeak flags the singleton. | Only an application context is retained. Its receiver and work scope are process-owned. Keep the constructor private. |
| E7 | Low | ServerRepository.kt:764 | StaticFieldLeak flags the singleton. | Only an application context is retained. Authentication, indexing and downloads are process-owned. Keep the constructor private. |

Playback shutdown cancels scheduled ticks, alarms, artwork work and chapter/sponsor messages, releases the fade and chapter wake locks, and removes playback listeners. Audiobookshelf keeps a bounded checkpoint queue and drains its final progress/close work without accessing the released player. File saves and undo retain a durable recovery journal. Login and OAuth in-flight state is intentionally restarted after process death. The phone checks include 12/24-hour display, RTL, long titles and DST. Calendar month/year cutoffs use the system zone and existing calendar tests.

## F. Release and dependency review

| ID | Severity | Location | Failure | Fix and verification |
|---|---|---|---|---|
| F1 | Low | app/build.gradle.kts:30 | Release R8 did not explicitly remove verbose, debug and informational Android logs. | Keep minification and resource shrinking enabled and strip these calls. Inspect the unsigned release manifest, packaged resources and DEX. |

No dependency versions changed. Exact Maven versions for Media3, coroutines, the Compose BOM and the test kxml2 artifact returned no vulnerability matches in the [OSV API](https://google.github.io/osv.dev/post-v1-querybatch/).

| Dependency | Version | Advisory review |
|---|---|---|
| Media3 ExoPlayer and Session | 1.11.1 | No matching published advisory found on the [AndroidX Media advisory page](https://github.com/androidx/media/security). |
| Compose | BOM 2026.03.01, UI 1.10.6, Material 3 1.4.0 | AndroidX tracks [CVE-2024-7254 in tooling artifacts](https://issuetracker.google.com/issues/401068466). The issue discusses protobuf in inspector/lint tooling. The release APK contains no Compose inspector or lint payload. |
| Kotlin coroutines | 1.10.2 | No matching published advisory found in the [project security advisories](https://github.com/Kotlin/kotlinx.coroutines/security). |
| kxml2 | 2.3.0, host tests only | No matching CVE found for this artifact in the [NVD search](https://nvd.nist.gov/vuln/search/results?query=kxml2&search_type=all). Android supplies the runtime XML parser. |

### Release verification

- `ANDROID_HOME=~/Android/Sdk ./gradlew -q assembleRelease` and `lintRelease` passed. Lint ran with `abortOnError` and reported zero errors and 11 warnings.
- `testReleaseUnitTest` passed 198 tests, including three live tests against rootless Jellyfin 10.11.11 and Navidrome 0.65.0 containers. The three opt-in Audiobookshelf integration tests were skipped. The throwaway music servers and their media and data were removed.
- The unsigned APK reports version 0.18.0, code 22, and is non-debuggable. The merged manifest contains both backup rules and the network security config. DEX inspection found no Android Log debug/verbose/info call sites or host kxml2/Compose inspection classes. No credential values were found in the source test fixtures, and no test fixtures were packaged.

## Android checks still pending

- Open a granted M3U/PLS through Files and Share. Verify an unrelated URI grant is refused and system controls, Bluetooth and Android Auto can operate the existing playback session.
- Complete OpenID, try an expired return, rotate a server certificate, and confirm legitimate job/DownloadManager completion callbacks still run on a phone targeting 36.
- Restore a mixed or radio queue after process death with a delayed MediaStore scan. Hide the current track and verify its Now Playing extras and cover remain available.
- Check the server playlist delete confirmation, busy-edit feedback, per-track keep-download retry, and Settings changes during a refresh.
- Seek during server playback across a Wi-Fi/mobile transition. Check real transport reporting, background chapter and sponsor alarms under offload, and service shutdown.
- Interrupt a save using throwaway audio, restore it after relaunch, then verify the Undo and expiry paths. Check interrupted download and sign-in recovery, backup exclusions, and sample rate on a provider with and without T extension 15.
- Check episode notes links, 12/24-hour time, RTL, very long titles, and calendar filters after a time-zone change. `AuditInputTest.relativeMonthsUseTheCurrentZoneAcrossDst` covers the arithmetic in two zones.
