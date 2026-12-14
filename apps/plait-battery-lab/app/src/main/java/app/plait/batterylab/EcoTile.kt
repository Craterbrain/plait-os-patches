package app.plait.batterylab

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Eco mode in Quick Settings: the same switch as the Eco mode card (no big core, little cores off screen, 60 Hz), through Plait Broker.
 * Each switch is logged in the drain log like one made in the app.
 */
class EcoTile : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val eco get() = TWEAKS.first { it.id == "eco" }

    override fun onStartListening() {
        scope.launch {
            if (!awaitBroker()) return@launch show(false, getString(R.string.eco_tile_no_broker))
            val state = Lab(applicationContext).read(eco)
            show(state.on == true, state.error)
        }
    }

    override fun onClick() {
        val tile = qsTile ?: return
        val turnOn = tile.state != Tile.STATE_ACTIVE
        // Answer the tap at once; the broker's commands take a moment
        show(turnOn, null)
        scope.launch {
            if (!awaitBroker()) return@launch show(!turnOn, getString(R.string.eco_tile_no_broker))
            val state = Lab(applicationContext).set(eco, turnOn)
            show(state.on == true, state.error)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** A process started just for the tile gets the broker's binder a moment after it starts. */
    private suspend fun awaitBroker(): Boolean {
        repeat(20) {
            if (Broker.allowed()) return true
            delay(100)
        }
        return Broker.allowed()
    }

    private fun show(on: Boolean, error: String?) {
        val tile = qsTile ?: return
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = error ?: getString(if (on) R.string.eco_tile_on else R.string.eco_tile_off)
        tile.updateTile()
    }
}
