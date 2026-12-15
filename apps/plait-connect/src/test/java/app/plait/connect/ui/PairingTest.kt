/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.PairingHandler.PairState

class PairingTest {
    private val incoming = Pairing("id", "Laptop", PairState.RequestedByPeer, true, "A12B", null)
    private val peer = mockk<Device> {
        every { deviceId } returns "id"
        every { isReachable } returns true
        every { pairStatus } returns PairState.RequestedByPeer
        every { verificationKey } returns "A12B"
    }

    @Test fun acceptsOnlyTheDisplayedRequest() {
        assertTrue(incoming.matches(peer))
        assertFalse(incoming.copy(id = "other").matches(peer))
        assertFalse(incoming.copy(code = "B456").matches(peer))
        assertFalse(incoming.copy(state = PairState.NotPaired).matches(peer))
        every { peer.isReachable } returns false
        assertFalse(incoming.matches(peer))
    }

    @Test fun neverAcceptsAMissingVerificationCode() {
        every { peer.verificationKey } returns null
        assertFalse(incoming.copy(code = null).matches(peer))
    }

    @Test fun outgoingRequestCanStartBeforeTheCodeExists() {
        every { peer.verificationKey } returns null
        every { peer.pairStatus } returns PairState.NotPaired
        assertTrue(incoming.copy(code = null, state = PairState.NotPaired).matches(peer))
    }
}
