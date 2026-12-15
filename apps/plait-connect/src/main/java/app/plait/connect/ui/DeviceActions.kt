/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import android.app.Activity
import app.plait.design.PlaitIcon
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.clipboard.ClipboardPlugin
import org.kde.kdeconnect.plugins.digitizer.DigitizerPlugin
import org.kde.kdeconnect.plugins.findremotedevice.FindRemoteDevicePlugin
import org.kde.kdeconnect.plugins.mousepad.MousePadPlugin
import org.kde.kdeconnect.plugins.mpris.MprisPlugin
import org.kde.kdeconnect.plugins.ping.PingPlugin
import org.kde.kdeconnect.plugins.presenter.PresenterPlugin
import org.kde.kdeconnect.plugins.runcommand.RunCommandPlugin
import org.kde.kdeconnect.plugins.share.SharePlugin
import org.kde.kdeconnect_tp.R

/** Resource IDs identify upstream button hooks only. The displayed glyph always comes from Design. */
internal enum class DeviceAction(
    plugin: Class<out Plugin>,
    val glyph: Int,
    val label: Int,
    val buttonId: Int? = null,
    val menuSlot: Int? = null
) {
    Files(SharePlugin::class.java, PlaitIcon.FolderShared, R.string.send_files, R.drawable.share_plugin_action_24dp),
    Input(MousePadPlugin::class.java, PlaitIcon.Mouse, R.string.open_mousepad, R.drawable.touchpad_plugin_action_24dp),
    Media(MprisPlugin::class.java, PlaitIcon.Music, R.string.connect_media, R.drawable.mpris_plugin_action_24dp),
    Commands(RunCommandPlugin::class.java, PlaitIcon.Terminal, R.string.connect_commands, R.drawable.run_command_plugin_icon_24dp),
    TV(MousePadPlugin::class.java, PlaitIcon.SettingsRemote, R.string.open_mousepad_tv, R.drawable.tv_remote_24px),
    Slides(PresenterPlugin::class.java, PlaitIcon.Slideshow, R.string.connect_slides, R.drawable.ic_presenter_24dp),
    Draw(DigitizerPlugin::class.java, PlaitIcon.Markup, R.string.pref_plugin_digitizer, R.drawable.ic_draw_24dp),
    Clipboard(ClipboardPlugin::class.java, PlaitIcon.Paste, R.string.send_clipboard, R.drawable.ic_baseline_content_paste_24, 0),
    Ping(PingPlugin::class.java, PlaitIcon.NetworkPing, R.string.send_ping, menuSlot = 0),
    Ring(FindRemoteDevicePlugin::class.java, PlaitIcon.NotificationsActive, R.string.connect_ring, menuSlot = 0);

    val key = Plugin.getPluginKey(plugin)

    private fun resolve(device: Device): ((Activity) -> Unit)? {
        if (!device.isPaired || !device.isReachable) return null
        val plugin = device.getPlugin(key) ?: return null
        if (!device.isPluginEnabled(key)) return null
        // A receive-only match can load the plugin even when the peer accepts no actions.
        if (plugin.outgoingPacketTypes.none(device::supportsPacketType)) return null
        val button = buttonId?.let { id -> plugin.getUiButtons().singleOrNull { it.iconRes == id } }
        return button?.onClick ?: menuSlot?.let { plugin.getUiMenuEntries().getOrNull(it)?.onClick }
    }

    // Never retain a plugin callback across a reload or a disconnect.
    fun dispatch(device: Device, host: Activity) {
        resolve(device)?.invoke(host)
    }

    companion object {
        fun available(device: Device) = entries.filter { it.resolve(device) != null }
    }
}

internal data class AccessRequest(val key: String, val name: String, val optional: Boolean) {
    fun plugin(device: Device): Plugin? {
        if (!device.isPaired || !device.isReachable || !device.isPluginEnabled(key)) return null
        return if (optional) device.pluginsWithoutOptionalPermissions[key] else device.pluginsWithoutPermissions[key]
    }

    companion object {
        fun forDevice(device: Device): List<AccessRequest> {
            val required = device.pluginsWithoutPermissions.values.map { AccessRequest(it.pluginKey, it.displayName, false) }
            val optional = device.pluginsWithoutOptionalPermissions.values.map { AccessRequest(it.pluginKey, it.displayName, true) }
            return (required + optional).filter { it.plugin(device) != null }.distinctBy { it.key }
                .sortedWith(compareBy({ it.optional }, { it.name.lowercase() }))
        }
    }
}

interface ClipboardFeedback {
    fun clipboardSent()
}
