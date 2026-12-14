# Device checks pending (phone away since 2026-12-07)

The PC-side review, unit tests and round-trips have passed for these. They still need the Pixel.

## 0.11.0: Save to file, FLAC and Ogg
- Android's "modify this file" prompt, the copy-back, and undo on a throwaway FLAC, Ogg Vorbis and Opus file.

## 0.12.0: podcast downloads and book covers
- With the real `Download/ytdlns` folder (read-only):
  - The suggestion card appears.
  - Classifying the whole folder and single files both work.
  - The episodes leave Music, Genres, Shuffle and music smart playlists.
  - Book folders take precedence.
  - The source files are unchanged afterwards (compare hashes before and after).
- Local episodes:
  - Local Opus episodes play from the original files.
  - Unmatched episodes appear under "On this device".
  - "Find this show" links a subscription without making duplicates.
  - Linked episodes share position, played state and speed.
  - Delete-after-played leaves the external files intact.
- Book covers, with throwaway books:
  - Live Apple search, and the ebook fallback.
  - The photo picker's crop and rotation.
  - The embedded and folder image fallbacks, and cover removal.
  - The art shows in Books, the book page, the mini player, Now Playing, the notification and the lock screen.
  - Saving a cover into a file asks for folder consent, and undo works.

## 0.13.0: podcast chapters
- After upgrading from 0.12.0, subscriptions, downloads and resume positions carry over.
- Chapter loading:
  - Chapters load lazily: when an episode is opened, when it plays, and when its download completes.
  - They still show after reopening offline (from the cache).
- Chapter sources and actions:
  - A downloaded MP3 and a downloaded M4A episode show the right chapter counts.
  - A linked `ytdlns` Opus file shows its embedded chapters.
  - Tapping a chapter from the episode page or the notes sheet seeks, and the Link action works.
  - The local files are unchanged afterwards.
- Chapter controls:
  - Chapter titles and previous/next work.
  - End of chapter works at 1× and faster speeds, including with the screen off. Repeat this on an audiobook.
- Now Playing switches to chapter art, while the notification and lock screen keep the episode art.

## 0.14.0: smart playlist editor
- In portrait and landscape: the chooser's search, category filtering, "Show all", and the value sheets with the keyboard open. Check the calendar picker, the duration units and the star chips.
- Downloaded / Not downloaded give the right results for Listen downloads, linked local episodes and streaming episodes.
- A token search saved as a smart playlist returns the same results as the original search.
- Live suggestions, Explain and the preview update while you edit.
- A rule saved in months or years still shows that unit when reopened.

## 0.14.1: HDC for books and podcasts
- The HDC badge shows during book and podcast playback at 1×. It goes away at another speed or with skip silence on, and the hint explains why.
- End of chapter with the screen off under HDC, for both books and podcasts: playback pauses just before the boundary and shows the ending chapter's title.
- Force-stop the app mid-chapter during offloaded playback, then reopen it: the position is within about 2 minutes.

## 0.14.2: play FAB and queue menu
- FAB placement and chapter scrolling in portrait and landscape, and TalkBack's "Queue options" action.
- Play next with shuffle on and off, Move to next, Undo, and the paused mini player after queueing into an empty queue.
- A mixed queue across a restart: book positions, per-item speed and skip silence, chapter controls, and Up next artwork.
- Adding an episode, or all of a book's parts, to a regular playlist, then playing them from it.

## 0.15.0: sponsor skipping
- Marked sponsor chapters are skipped with HDC on and the screen off. Unskip works, and so does End of chapter on the same episode.
- The live lookup works on an original YouTube download, and is ignored, with a note, on a re-cut file.
- First confirm on a real `ytdlns` file that the video link is embedded in the tags (comment/purl).
- The full ytdlnis handoff: link a show to its channel → "Download ad-free (ytdlnis)" → background download → the file links to the episode → "Waiting for ytdlnis" clears.

## 0.16.0: Audiobookshelf
- Sign-in: password-manager fill and save, Remember password and Forget password, API-key sign-in, OpenID, and approving a self-signed certificate.
- Book and podcast streaming, chapters, End of chapter, mixed queues, and progress sync with the screen off under HDC.
- Download progress, offline playback, progress upload after reconnecting, bookmarks, and sign-out cleanup.

## 0.17.0: Jellyfin and Subsonic (Navidrome)
- Sign-in, Quick Connect and certificate approval. The plain-http warning appears for a public address, but not on LAN or Tailscale.
- Source filtering and scrolling on a large library.
- HDC during direct play and during transcoding.
- Offline playback, and scrobble/play-report upload after reconnecting.
- "Keep this playlist downloaded" on unmetered networks.
