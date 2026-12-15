/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.DeviceType
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.PairingHandler
import org.kde.kdeconnect.PairingHandler.PairState
import org.kde.kdeconnect.ui.MainActivity
import org.kde.kdeconnect.ui.compose.screen.pairing.PairingViewModel

internal data class Pairing(
    val id: String,
    val name: String?,
    val state: PairState,
    val reachable: Boolean,
    val code: String?,
    val error: String?
) {
    // The backend may receive a different request while the sheet is on screen.
    fun matches(peer: Device): Boolean =
        reachable && peer.isReachable && peer.deviceId == id && peer.pairStatus == state &&
            peer.verificationKey == code && (state != PairState.RequestedByPeer || !code.isNullOrBlank())
}

/** One active pairing sheet. Only the backend owns verification codes and request timers. */
internal class ConnectBridge(
    private val model: PairingViewModel,
    saved: Bundle?,
    private val openPeer: (String, Boolean) -> Unit
) {
    private val main = Handler(Looper.getMainLooper())
    private val app get() = KdeConnect.getInstance()
    private var selected = saved?.getString(MainActivity.EXTRA_DEVICE_ID)
    private var error = saved?.getString("pairingError")
    private var observed: Device? = null
    private var listener: PairingHandler.PairingCallback? = null
    var pairing by mutableStateOf<Pairing?>(null)
        private set
    var invitations by mutableStateOf(emptySet<String>())
        private set
    var types by mutableStateOf(emptyMap<String, DeviceType>())
        private set

    fun save(out: Bundle) {
        out.putString(MainActivity.EXTRA_DEVICE_ID, selected)
        out.putString("pairingError", error)
    }

    fun update(devices: List<Device>) {
        model.updateDevices(devices)
        types = devices.associate { it.deviceId to it.deviceType }
        val incoming = devices.filter { it.pairStatus == PairState.RequestedByPeer }
            .map { it.deviceId }.toSet()
        val newRequest = (incoming - invitations).firstOrNull()
        invitations = incoming
        if (selected == null && newRequest != null) selected = newRequest
        render()
    }

    fun select(id: String) {
        selected = id
        error = null
        render()
    }

    private fun render() {
        val id = selected ?: return
        val peer = app.getDevice(id)
        if (peer?.isPaired == true && peer.isReachable) {
            val justPaired = pairing?.let { it.state != PairState.Paired } == true
            dismiss()
            openPeer(id, justPaired)
            return
        }
        if (observed !== peer) {
            stop()
            if (peer != null) observe(peer)
        }
        val state = peer?.pairStatus ?: PairState.NotPaired
        if (state == PairState.RequestedByPeer) {
            peer?.hidePairingNotification()
            error = null
        }
        pairing = Pairing(id, peer?.name, state, peer?.isReachable == true,
            peer?.verificationKey, error)
    }

    private fun observe(peer: Device) {
        observed = peer
        val callback = object : PairingHandler.PairingCallback {
            override fun pairingFailed(error: String) {
                main.post {
                    if (listener === this && peer.pairStatus == PairState.NotPaired) {
                        this@ConnectBridge.error = error
                        render()
                    }
                }
            }
            // The singleton already sends list changes for these events.
            override fun pairingSuccessful() = Unit
            override fun incomingPairRequest() = Unit
            override fun unpaired(device: Device) = Unit
        }
        listener = callback
        peer.addPairingCallback(callback)
    }

    fun stop() {
        listener?.let { observed?.removePairingCallback(it) }
        listener = null
        observed = null
    }

    fun dismiss() {
        stop()
        pairing = null
        selected = null
        error = null
    }

    fun forget(snapshot: Pairing) {
        val peer = app.getDevice(snapshot.id) ?: return
        if (snapshot == pairing && peer === observed && peer.isPaired && !peer.isReachable) {
            dismiss()
            peer.unpair()
        }
    }

    fun act(snapshot: Pairing, cancel: Boolean = false) {
        val peer = app.getDevice(snapshot.id)
        if (snapshot != pairing || peer == null || peer !== observed || !snapshot.matches(peer)) {
            render()
            return
        }
        error = null
        if (cancel) {
            dismiss()
            peer.cancelPairing()
            return
        }
        when (snapshot.state) {
            PairState.NotPaired -> peer.requestPairing()
            PairState.RequestedByPeer -> peer.acceptPairing()
            else -> return
        }
        render()
    }
}
