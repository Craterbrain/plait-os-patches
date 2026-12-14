package app.plait.listen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicLibraryTest {
    @Test fun excludesPodcastDownloadsOnEveryAppVolume() {
        val primary = "/storage/emulated/0/Android/data/app.plait.listen/files/Podcasts/"
        val secondary = "/storage/ABCD/Android/data/app.plait.listen/files/Podcasts/"
        val directories = listOf(primary, secondary)

        assertTrue(isPodcastDownload("${primary}show/episode.mp3", directories))
        assertTrue(isPodcastDownload("${secondary}episode.mp3", directories))
        assertFalse(isPodcastDownload("${primary.trimEnd('/')}Archive/song.mp3", directories))
        assertFalse(isPodcastDownload("/storage/emulated/0/Podcasts/song.mp3", directories))
        assertFalse(isPodcastDownload(null, directories))
    }
}
