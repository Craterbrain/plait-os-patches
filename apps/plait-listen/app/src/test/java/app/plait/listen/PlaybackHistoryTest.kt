package app.plait.listen

import androidx.media3.common.Player
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackHistoryTest {
    @Test fun spokenToMusicPreservesListeningThreshold() {
        var position = 0L
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { _, method, _ ->
            when (method.name) {
                "getCurrentPosition" -> position
                "getDuration" -> 2000L
                "isPlaying" -> true
                "getPlaybackState" -> Player.STATE_READY
                "addListener", "removeListener" -> null
                else -> error("Unexpected player call: ${method.name}")
            }
        } as Player
        val ticks = mutableListOf<Runnable>()
        val plays = mutableListOf<Pair<String, Long>>()
        val history = PlaybackHistory(player, { tick, delay ->
            assertEquals(1000L, delay)
            ticks.add(tick)
        }, { ticks.remove(it) }, { _, _, _ -> }, { id, at -> plays.add(id to at) })

        history.trackChanged(null, manual = false)
        history.updatePlayback()
        assertEquals(0, ticks.size)
        position = 4000L
        history.checkpoint()
        assertEquals(emptyList<Pair<String, Long>>(), plays)

        history.trackChanged("song", manual = false)
        position = 0L
        history.updatePlayback()
        position = 999L
        ticks.single().run()
        assertEquals(emptyList<Pair<String, Long>>(), plays)
        position = 1000L
        ticks.single().run()
        assertEquals(listOf("song" to 1000L), plays)
        history.close()
        assertEquals(0, ticks.size)
    }
}
