/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import android.app.Activity
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Test
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.Plugin.PluginUiButton
import org.kde.kdeconnect.plugins.Plugin.PluginUiMenuEntry
import org.kde.kdeconnect_tp.R
import java.util.concurrent.ConcurrentHashMap

class DeviceActionsTest {
    private val host = mockk<Activity>()
    private val loaded = mutableMapOf<String, Plugin>()
    private val device = mockk<Device> {
        every { isPaired } returns true
        every { isReachable } returns true
        every { supportsPacketType(any()) } returns true
        every { isPluginEnabled(any()) } returns true
        every { getPlugin(any<String>()) } answers { loaded[firstArg()] }
    }
    private val calls = mutableListOf<String>()

    private fun install(action: DeviceAction, vararg buttons: PluginUiButton, menu: String? = null) {
        loaded[action.key] = mockk<Plugin> {
            every { outgoingPacketTypes } returns arrayOf(action.key)
            every { getUiButtons() } returns buttons.toList()
            every { getUiMenuEntries() } returns listOfNotNull(menu?.let { id ->
                PluginUiMenuEntry("same") { calls.add(id) }
            })
        }
    }

    @Test fun sharedPluginWithReorderedOrMissingActions() {
        val tv = PluginUiButton("same", R.drawable.tv_remote_24px) { calls.add("tv") }
        val pad = PluginUiButton("same", R.drawable.touchpad_plugin_action_24dp) { calls.add("pad") }
        install(DeviceAction.TV, tv)
        assertEquals(listOf(DeviceAction.TV), DeviceAction.available(device))
        install(DeviceAction.TV, tv, pad)
        DeviceAction.available(device).forEach { it.dispatch(device, host) }
        assertEquals(listOf("pad", "tv"), calls)
    }

    @Test fun resolveAgainOnTapAndIgnoreUnavailableActions() {
        install(DeviceAction.Ping, menu = "old")
        val action = DeviceAction.available(device).single()
        install(action, menu = "new")
        action.dispatch(device, host)
        every { device.isReachable } returns false
        action.dispatch(device, host)
        every { device.isReachable } returns true
        every { device.isPluginEnabled(action.key) } returns false
        action.dispatch(device, host)
        every { device.isPluginEnabled(action.key) } returns true
        loaded.clear()
        action.dispatch(device, host)
        assertEquals(listOf("new"), calls)
    }

    @Test fun clipboardHasOnePlacementAndMenusAreScopedToPlugin() {
        install(DeviceAction.Clipboard, menu = "clipboard")
        install(DeviceAction.Ring, menu = "ring")
        DeviceAction.available(device).forEach { it.dispatch(device, host) }
        install(DeviceAction.Clipboard,
            PluginUiButton("same", R.drawable.ic_baseline_content_paste_24) { calls.add("button") }, menu = "duplicate")
        DeviceAction.available(device).forEach { it.dispatch(device, host) }
        assertEquals(listOf("clipboard", "ring", "button", "ring"), calls)
    }

    @Test fun receiveOnlyCapabilityDoesNotExposeASendAction() {
        install(DeviceAction.Ping, menu = "ping")
        install(DeviceAction.Ring, menu = "ring")
        every { device.supportsPacketType(DeviceAction.Ping.key) } returns false
        assertEquals(listOf(DeviceAction.Ring), DeviceAction.available(device))
        DeviceAction.Ping.dispatch(device, host)
        assertEquals(emptyList<String>(), calls)
    }

    @Test fun accessOnlyForEnabledPluginsWithRequiredFirst() {
        fun plugin(id: String) = mockk<Plugin> {
            every { pluginKey } returns id
            every { displayName } returns id
        }
        val required = ConcurrentHashMap(mapOf("z" to plugin("z"), "b" to plugin("b")))
        val optional = ConcurrentHashMap(mapOf("a" to plugin("a")))
        every { device.pluginsWithoutPermissions } returns required
        every { device.pluginsWithoutOptionalPermissions } returns optional
        every { device.isPluginEnabled("b") } returns false
        val requests = AccessRequest.forDevice(device)
        assertEquals(listOf(AccessRequest("z", "z", false), AccessRequest("a", "a", true)), requests)
        required.clear()
        assertEquals(null, requests.first().plugin(device))
    }
}
