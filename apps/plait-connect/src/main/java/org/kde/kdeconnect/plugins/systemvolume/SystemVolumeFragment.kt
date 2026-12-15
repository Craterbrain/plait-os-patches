/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2018 Nicolas Fella <nicolas.fella@gmx.de>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.systemvolume

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import app.plait.connect.ui.*
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.calculateNewVolume
import org.kde.kdeconnect.plugins.mpris.VolumeKeyListener
import org.kde.kdeconnect.plugins.systemvolume.SystemVolumePlugin.SinkListener

class SystemVolumeFragment : Fragment(), Sink.UpdateListener, SinkListener, VolumeKeyListener {
    private lateinit var plugin: SystemVolumePlugin
    private var outputs by mutableStateOf<List<AudioOutput>>(emptyList())
    private var observed = emptyList<Sink>()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val id = requireArguments().getString(EXTRA_DEVICE_ID)
        val volume = KdeConnect.getInstance().getDevice(id)?.getPlugin<SystemVolumePlugin>()
        (view as ComposeView).setContent { ToolTheme { Outputs(outputs, volume) } }
        plugin = volume ?: return
        plugin.addSinkListener(this)
        sinksChanged()
        plugin.requestSinkList()
    }

    override fun onDestroyView() {
        if (::plugin.isInitialized) plugin.removeSinkListener(this)
        observed.forEach { it.removeListener(this) }
        observed = emptyList()
        super.onDestroyView()
    }

    override fun updateSink(sink: Sink) {
        activity?.runOnUiThread { if (view != null) render() }
    }

    override fun sinksChanged() {
        activity?.runOnUiThread {
            if (view == null) return@runOnUiThread
            observed.forEach { it.removeListener(this) }
            observed = plugin.sinks.toList()
            observed.forEach { it.addListener(this) }
            render()
        }
    }

    private fun render() {
        outputs = observed.map { AudioOutput(it.name, it.description, it.volume, it.maxVolume, it.mute, it.isDefault) }
    }

    override fun onVolumeUp() {
        updateDefaultSinkVolume(5)
    }

    override fun onVolumeDown() {
        updateDefaultSinkVolume(-5)
    }

    private fun updateDefaultSinkVolume(percent: Int) {
        if (!::plugin.isInitialized) {
            return
        }

        val defaultSink = getDefaultSink(plugin) ?: return

        val newVolume = calculateNewVolume(
            defaultSink.volume,
            defaultSink.maxVolume,
            percent
        )

        if (defaultSink.volume == newVolume) return

        plugin.sendVolume(defaultSink.name, newVolume)
    }

    companion object {
        private const val EXTRA_DEVICE_ID = "deviceId"

        fun newInstance(deviceId: String): SystemVolumeFragment {
            return SystemVolumeFragment().apply {
                arguments = Bundle().apply {
                    putString(EXTRA_DEVICE_ID, deviceId)
                }
            }
        }
    }
}
