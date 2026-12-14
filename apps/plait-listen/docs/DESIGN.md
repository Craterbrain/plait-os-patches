# Plait Listen design

Plait Listen (`app.plait.listen`) is a fork of Plait Music (`~/Projects/plait-music`, 1.5.4). It keeps everything
Music does and adds audiobooks, podcasts, smart filtering, smart playlists, and song details from Apple's public
iTunes Search API. "Listen" is a working name. Music stays as it is, and both apps install side by side.

The fork builds and runs as-is: commit `9a4ff95` (version 0.1.0, launcher label "Listen", package `app.plait.listen`).

## What stays from Music

- Media3 ExoPlayer and MediaSessionService (`PlaybackService.kt`), the mini player, Now Playing gestures, the queue and
  its editing, the sleep timer, shuffle and repeat, and the resume point.
- App-owned playlists (`filesDir/playlists.json`), M3U/PLS import and M3U8 export.
- Albums and artists are hidden, never deleted.
- MediaStore cover art (`Artwork.kt`).

Keep these working. Each milestone below must leave the app working for music listening.

## Rules

These are the house rules, and they are not up for negotiation.

- **Plait design.** Follow `~/Projects/plait-design/README.md`: colour roles (no hex), tone not outlines, one accent,
  tonal icons on `TonalTile`, 12 sp minimum text, 48 dp minimum touch targets, sentence case, and one bottom bar per
  screen. Use the library's components (`ListRow`, `SettingsGroup`, `PlaitCard`, `PlaitSheet`, `PlaitFilterChip`,
  `PlaitSearchField`, `NoticeCard`, `StateChip`, `PlaitNavigationBar`). Never show two menus or bars with the same choices
  on one screen.
- **Icons come only from the design guide.** For a new icon, add a line to `~/Projects/plait-design/design/icons.txt`,
  run `tools/icons.py` there, and use the generated `PlaitIcon.*` / `ps_*`. Don't fetch Material Symbols into the app.
- **No new dependencies without a concrete need.** The platform covers what this needs: `XmlPullParser` for RSS and
  OPML, `HttpURLConnection` for HTTP, `org.json`, `SQLiteOpenHelper`, `JobScheduler`, and `DownloadManager`. Media3 is
  already in. If a library really is needed, stop and ask in the chat, giving the reason.
- **Privacy.** The app gets `INTERNET` for podcasts and Apple lookups, and nothing else uses the network. Apple lookups
  send only the search words (title, artist, album) and use a generic User-Agent (`PlaitListen/<version>`), with no
  account and no identifiers. Automatic lookups are off until the person turns them on in Settings.
- **Words.** Use plain, short, sentence-case labels, for example "Find details", "Mark as played", "New smart playlist".

## Library layout

Bottom bar (`PlaitNavigationBar`), four sections:

| Section | Contents |
|---|---|
| **Music** | Songs, Albums and Artists as a row of `PlaitFilterChip`s under the search field, replacing the old three tabs |
| **Books** | Audiobooks: a grid or list of books with cover, author, and progress |
| **Podcasts** | Subscribed shows, then the "New episodes" list |
| **Playlists** | Playlists and smart playlists in one list; smart ones carry a small "Smart" `StateChip` |

The Settings gear stays at the top right, and the version stays after the app name on the root screen. The mini
player sits above the bar as it does now.

Music excludes books and podcasts. Shuffle-all, Songs, and Artists show only music
(`IS_MUSIC != 0 AND IS_AUDIOBOOK == 0 AND IS_PODCAST == 0`, and nothing from the podcast download folder).

## Audiobooks

**Where books come from**
- MediaStore `IS_AUDIOBOOK != 0` (API 29+).
- Optionally, one or more **book folders** chosen in Settings (SAF tree URI, persisted permission). Inside a book
  folder, each subfolder is one book made of its audio files in name order, and each `.m4b`/`.m4a` file is one book.
- A file can be both an audiobook in MediaStore and inside a book folder. Show it once.

**Book model:** id, title, author, narrator (when known), cover, parts (files), chapters, total duration, position
(part + offset), speed, finished flag, and last played.

**Chapters**
- For `.m4b`/`.m4a`, read the Nero `chpl` atom, and the QuickTime chapter text track if there is no `chpl`. Write a
  small MP4 box reader for this, no library, with unit tests on fixture files.
- For folder books, each file is a chapter named after the file (strip the leading number).
- If there are no chapters, offer 10-minute marks for scrubbing only.

**Playback**
- Resume position is per book, saved at least every 10 s and on pause.
- Speed is 0.5–3.0× in 0.1 steps and remembered per book. Skip silence is a per-book switch (Media3
  `setSkipSilenceEnabled`).
- Back 15 s / forward 30 s replace ±10 s for books and podcasts.
- Now Playing shows the chapter title and a chapter list sheet.
- Sleep timer extras: "End of chapter".
- "Mark as finished" and "Start over" are in the book menu.

## Podcasts

**Subscribe**
- Search shows through iTunes Search (`media=podcast`). Each result has a `feedUrl`.
- Paste an RSS URL.
- Import OPML, and export OPML.

**Feeds**
- Parse RSS 2.0 with the iTunes namespace (`itunes:image`, `itunes:duration`, `itunes:episode`,
  `itunes:season`, `itunes:explicit`), plus Atom as a fallback, using `XmlPullParser`.
- Store shows and episodes in a platform SQLite database.
- Refresh on open, from the pull-to-refresh gesture, and on a `JobScheduler` job: every 6 hours by default, unmetered
  network only, configurable in Settings. Use conditional GET (ETag / Last-Modified).

**Episodes**
- State: new, in progress, played. Position is per episode.
- Stream, or download through `DownloadManager` into the app's external files dir. Never add downloads to
  MediaStore, so they stay out of the music library.
- Per-show settings: auto-download the newest N (0 = off) on unmetered network, delete after played, speed, and skip
  silence.
- Episode notes (HTML) show as text with links, sanitised.
- Podcasting 2.0 `podcast:chapters` (JSON) is optional and comes later.

## Smart filtering

One filter engine serves the search field in every section and smart playlists.

**Plain words** match title, artist, album, album artist, genre, author, narrator, show, and episode title. Matching
is case- and accent-insensitive, and every word must match somewhere.

**Field filters** are typed into the same field and shown as removable chips:
- `artist:` `album:` `genre:` `year:1990..1999` `added:<30d` `played:>5` `played:0` `skipped:>3`
- `duration:>10m` `rating:>=4` `type:music|book|podcast` `unplayed` `finished` `downloaded` `explicit`

**Quick chips** under the search field give the common filters without typing. Which ones appear depends on the section:
- Music: Recently added, Most played, Never played, Genre ▸ (a sheet listing genres)
- Books: In progress, Not started, Finished
- Podcasts: New, In progress, Downloaded

**Rating:** add 0–5 stars, set from the track menu and Now Playing. It is stored in the app.

**Play history** feeds the filters:
- A play counts after 50 % or 4 minutes.
- A skip counts when a song is left in its first 30 s.
- Keep a play count, a skip count, last played, and date added (MediaStore `DATE_ADDED`), all in SQLite.

**Save as smart playlist** is in the filter's overflow menu, and turns the current filter into a smart playlist.

## Smart playlists

**What one is:** a name, then rules matched **all** or **any**, then a sort (any field, ascending or descending, or
random), and an optional limit (N songs, or N minutes).

**Rules** use the filter engine's fields:
- `is` / `is not` / `contains` / `starts with` for text
- `>` / `<` / `between` for numbers and durations
- `in the last N days` for dates

**Live:** smart playlists are evaluated whenever the library or the history changes, never stored as a song list.

**Editor:** one screen with a rule list (field, operator and value per row), Match all/any chips, sort, and limit.
Its `PlaitFilledButton` is "Save".

**Built-in, removable:** Recently added (30 days), Most played, Never played, Unfinished books, New episodes.

**Export:** a smart playlist exports as an M3U8 snapshot of its current songs.

**Storage:** in `playlists.json` next to the normal playlists, as `{"kind":"smart", "match":"all", "rules":[…],
"sort":…, "limit":…}`. Old files must still load.

## Song details from Apple (iTunes Search API)

**Endpoints**
- `https://itunes.apple.com/search?term=…&entity=song|album|audiobook|podcast&limit=10`
- `https://itunes.apple.com/lookup?id=…`
- No key is needed. Stay under about 20 requests per minute: queue requests and back off on HTTP 403 or 429. Cache
  responses for 30 days.

**Fields used**
- trackName, artistName, collectionName, primaryGenreName, releaseDate (the year)
- trackNumber / trackCount, discNumber / discCount, trackExplicitness
- artwork from `artworkUrl100` with `100x100bb` swapped for `600x600bb`

**Manual flow**
- Track menu, album menu or book menu → "Find details". This searches with the current artist and title (or album).
- A `PlaitSheet` lists the candidates: art, title, artist, album, year, and duration.
- Picking one shows a before/after detail sheet with a switch per field, and "Apply".

**Automatic (opt-in)**
- Settings → "Fill in missing details". This matches only when the normalised title and artist agree and the duration
  is within 3 s.
- It fills empty fields and missing art. It never overwrites fields the file already has.
- It runs on unmetered network, in the background, and shows progress in Settings.

**Storage: overrides, not file edits (first)**
- Applied details are stored in the app (SQLite `metadata_override`, keyed by MediaStore id, with path, size and
  duration as a fingerprint so moved files are found again).
- Every list and the media session use the merged view: override if set, otherwise the file's tag.
- "Revert to file details" is in the menu.
- Art goes to `filesDir/art/`.

**Writing to the files (last milestone, ask first):** an optional "Save to file" writes the tags into the audio file
through `MediaStore.createWriteRequest`. Writing ID3v2 and MP4 `ilst` safely is real work. Before starting it, post
the approach in the chat (hand-written writers with tests vs. one small library) and wait for a decision.

## Data

- **SQLite** (`listen.db`, `SQLiteOpenHelper`, versioned migrations): shows, episodes, books, positions, play
  history, ratings, and metadata overrides.
- **JSON**, as now: playlists (normal and smart) and the queue.
- **Settings** in SharedPreferences.

## Milestones

Each milestone ends with the app building and signed-ready, with tests for the new logic, and with music still working.

| # | Milestone |
|---|---|
| 1 | Library layout: four sections, Music chips, the music-only filter, and the SQLite base with play history and ratings |
| 2 | Audiobooks: MediaStore and book folders, the book model, chapters (MP4 reader + folders), per-book position, speed, skip silence, chapter UI |
| 3 | Podcasts: search and subscribe, RSS/Atom, OPML, SQLite, refresh job, streaming and downloads, episode states, per-show settings |
| 4 | Smart filtering: the engine (with unit tests), search field tokens, quick chips, and Save as smart playlist |
| 5 | Smart playlists: editor, live evaluation, built-ins, export |
| 6 | Apple details: client with rate limit and cache, manual Find details, overrides, merged view, art, and opt-in automatic fill |
| 7 | Optional: Save to file (approach agreed in the chat first) |

Bump `versionCode` / `versionName` at each milestone: 0.2.0 for milestone 1, 0.3.0 for milestone 2, and so on.
Build with `ANDROID_HOME=~/Android/Sdk ./gradlew -q assembleRelease` and run the unit tests with
`./gradlew -q testReleaseUnitTest`.

## How Codex and Claude work together

- **Codex** writes the code in `~/Projects/plait-listen` (and new icon lines in `~/Projects/plait-design/design/icons.txt`).
  It does not commit, push, sign, or install on the phone. It leaves changes in the working tree.
- At the end of each milestone, Codex posts in its chat: `MILESTONE <n> READY`, what changed, how it was tested, and
  any open questions.
- **Claude** reviews the diff, then replies in the same chat with fixes to make, or with "approved". Once a milestone
  is approved, Claude commits it, signs the APK with the Listen key, and reports to the person in Claude's chat.
- Questions that only the person can answer start with `QUESTION FOR USER:`. Claude passes them on.

## Open questions (defaults in use until answered)

- **Name:** Plait Listen, for now.
- **Should Listen replace Music** once it is solid? Not decided. Both stay installed for now.
- **Apple storefront country:** `US`, changeable in Settings.

## Later milestones (added 2026-12-07)

The person asked for all of the "later" items, starting with file tagging. Each milestone keeps the milestone 7 safety
model: write to a private copy, verify by re-reading the tags and checking the audio is byte-identical, copy back with a
recovery journal, keep a one-step undo, and get per-folder consent for book folders. Test only on throwaway files.

| # | Milestone |
|---|---|
| 9 | **Save to file: M4A/M4B** (MP4 `ilst`). Reuse a `free` box when the new metadata fits. Otherwise rebuild `moov` and fix every `stco`/`co64` offset if `mdat` moves. Chapters (Nero `chpl` and the QuickTime chapter track) must survive, and books are verified by re-reading the chapters. Artwork goes in `covr`. |
| 10 | **Save to file: FLAC and Ogg** (Vorbis comments in FLAC, Ogg Vorbis and Ogg Opus). FLAC reuses `PADDING` or rewrites the metadata blocks. Ogg rewrites the comment header pages with correct page sequence numbers and CRCs, and leaves the audio pages untouched. Opus uses `OpusTags`. Artwork uses `METADATA_BLOCK_PICTURE`. |
| 11 | **Podcast downloads out of Music, and audiobook cover search.** Audio downloaded outside Listen (for example by a YouTube/podcast downloader into `Download/ytdlns/`) shows in Podcasts → Downloaded, not Music. Books get "Find cover": Apple audiobook search, plus a local image picker. |
| 12 | **Podcast chapters.** Podcasting 2.0 `podcast:chapters` JSON, ID3 `CHAP`/`CTOC` frames in MP3 episodes, and MP4 chapters in M4A episodes. Shown with the books chapter UI. |
