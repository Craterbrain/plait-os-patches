package app.plait.music

import java.io.IOException
import java.util.concurrent.CancellationException

internal object PlaylistFormatTests {
    fun run(): Int {
        val tests = listOf(
            ::readsMixedLineEndingsAndKeepsDuplicateEntries,
            ::resetsMalformedMetadataAndIgnoresBlankPlaylistNames,
            ::derivesNamesFromDisplayNames,
            ::sortsPlsNumericallyAndIgnoresOverflowingIndexes,
            ::enforcesLineLimit,
            ::propagatesCancellationWhileParsing,
            ::roundTripsExportedMetadataAndPaths,
            ::skipsUnsafeExportPaths,
            ::normalizesMixedPathSeparatorsAndDrivePrefixes,
        )
        tests.forEach { it() }
        return tests.size
    }

    private fun readsMixedLineEndingsAndKeepsDuplicateEntries() {
        val text = "#EXTM3U\r\n#playlist:  Café: Live \r#extinf:3, Artist - Title, live\n" +
            "# comment\r\n\r\n  Music/Song.mp3  \nMusic/Song.mp3"
        check(parsePlaylist(text, "ignored.m3u8") {} == ("Café: Live" to listOf(
            Entry("Music/Song.mp3", "Artist - Title, live"),
            Entry("Music/Song.mp3", null),
        )))
    }

    private fun resetsMalformedMetadataAndIgnoresBlankPlaylistNames() {
        val text = "#PLAYLIST: \n#EXTINF:10,Stale\n#EXTINF:bad\nfirst.mp3\n" +
            "#EXTINF:10, \nsecond.mp3\n#EXTINF:10,Unused"
        check(parsePlaylist(text, "Road.trip.m3u") {} == ("Road.trip" to listOf(
            Entry("first.mp3", null),
            Entry("second.mp3", null),
        )))
    }

    private fun derivesNamesFromDisplayNames() {
        check(parsePlaylist("", null) {} == ("Imported playlist" to emptyList<Entry>()))
        check(parsePlaylist("", ".m3u") {} == ("Imported playlist" to emptyList<Entry>()))
        check(parsePlaylist("", "Favourites") {} == ("Favourites" to emptyList<Entry>()))
    }

    private fun sortsPlsNumericallyAndIgnoresOverflowingIndexes() {
        val text = """

            [PLAYLIST]
            File10=tenth.mp3
            Title2=Second
            File2=old.mp3
            file02=second.mp3
            Title3=Orphan
            Filex=invalid.mp3
            File2147483648=overflow.mp3
            File2147483647=last.mp3
            NumberOfEntries=99
        """.trimIndent()
        check(parsePlaylist(text, "Mix.pls") {} == ("Mix" to listOf(
            Entry("second.mp3", "Second"),
            Entry("tenth.mp3", null),
            Entry("last.mp3", null),
        )))
    }

    private fun enforcesLineLimit() {
        val comments = "# ignored\n".repeat(300_000)
        check(parsePlaylist(comments + "last.mp3", null) {}.second == listOf(Entry("last.mp3", null)))
        val failure = runCatching { parsePlaylist(comments + "last.mp3\nextra.mp3", null) {} }.exceptionOrNull()
        check(failure is IOException && failure.message == "Playlist has too many lines")
    }

    private fun propagatesCancellationWhileParsing() {
        val cancellation = CancellationException()
        var checks = 0
        val failure = runCatching {
            parsePlaylist("first.mp3\nsecond.mp3\nthird.mp3", null) {
                if (++checks == 3) throw cancellation
            }
        }.exceptionOrNull()
        check(failure === cancellation)
    }

    private fun roundTripsExportedMetadataAndPaths() {
        val text = buildString {
            append("#EXTM3U\n")
            appendM3uTrack("/Music/Café%20Live.mp3", 1_999, "Artist\r\nLive", "Café, Encore")
            appendM3uTrack("/Music/Untimed.mp3", 0, null, "Untimed")
        }
        check(text == "#EXTM3U\n#EXTINF:1,Artist  Live - Café, Encore\n/Music/Café%20Live.mp3\n" +
            "#EXTINF:0,Untimed\n/Music/Untimed.mp3\n")
        check(parsePlaylist(text, null) {}.second == listOf(
            Entry("/Music/Café%20Live.mp3", "Artist  Live - Café, Encore"),
            Entry("/Music/Untimed.mp3", "Untimed"),
        ))
    }

    private fun skipsUnsafeExportPaths() {
        val text = buildString {
            appendM3uTrack(null, 0, null, "Missing")
            appendM3uTrack("/Music/bad\rpath", 0, null, "Carriage return")
            appendM3uTrack("/Music/bad\npath", 0, null, "Newline")
        }
        check(text.isEmpty())
    }

    private fun normalizesMixedPathSeparatorsAndDrivePrefixes() {
        check(playlistPathParts("D:\\MUSIC//./Live\\../CAFÉ.MP3") == listOf("music", "live", "café.mp3"))
        check(playlistPathParts("C:/./../") == emptyList<String>())
        check(playlistPathParts("/Music/C:Song.mp3") == listOf("music", "c:song.mp3"))
    }
}
