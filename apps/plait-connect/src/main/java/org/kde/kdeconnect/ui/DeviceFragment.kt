/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.*
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import app.plait.connect.ui.*
import app.plait.design.PlaitAppBar
import app.plait.design.PlaitSnackbar
import app.plait.design.PlaitTheme
import kotlinx.coroutines.launch
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.base.BaseFragment
import org.kde.kdeconnect_tp.R
import org.kde.kdeconnect_tp.databinding.ActivityDeviceBinding

class DeviceFragment : BaseFragment<ActivityDeviceBinding>() {
    companion object {
        private const val ACCESS = "access"
        fun newInstance(deviceId: String) = DeviceFragment().apply {
            arguments = Bundle().apply { putString(MainActivity.EXTRA_DEVICE_ID, deviceId) }
        }
    }

    val deviceId by lazy { requireNotNull(requireArguments().getString(MainActivity.EXTRA_DEVICE_ID)) }
    private val current get() = KdeConnect.getInstance().getDevice(deviceId)
    private val listener = Device.PluginsChangedListener { scheduleRefresh() }
    private val listenerKey = "DeviceFragment@" + System.identityHashCode(this)
    private var observed: Device? = null
    private var overview by mutableStateOf<DeviceOverview?>(null)
    private var offlineName by mutableStateOf("")
    private val messages = SnackbarHostState()

    override fun onInflateBinding(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
        ActivityDeviceBinding.inflate(inflater, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.deviceView.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                PlaitTheme {
                    Box(Modifier.fillMaxSize()) {
                        val peer = overview
                        if (peer != null) {
                            DeviceScreen(peer, ::home,
                                settings = { startActivity(PluginSettingsActivity.createIntent(requireContext(), deviceId)) },
                                execute = { action -> current?.let { action.dispatch(it, requireActivity()) } },
                                request = ::requestAccess,
                                unpair = {
                                    current?.unpair()
                                    home()
                                })
                        } else if (offlineName.isNotEmpty()) {
                            Column {
                                PlaitAppBar(offlineName, onBack = ::home)
                                Disconnected(offlineName)
                            }
                        }
                        SnackbarHost(messages, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(12.dp)) {
                            PlaitSnackbar(it)
                        }
                    }
                }
            }
        }
    }

    private var leaving = false

    private fun home() {
        if (leaving) return
        leaving = true
        (requireActivity() as MainActivity).onDeviceSelected(null)
    }

    fun clipboardSent() {
        viewLifecycleOwner.lifecycleScope.launch { messages.showSnackbar(getString(R.string.connect_clipboard_sent)) }
    }

    private fun requestAccess(request: AccessRequest) {
        val device = current ?: return
        val plugin = request.plugin(device) ?: return
        if (childFragmentManager.findFragmentByTag(ACCESS) != null) return
        val dialog = if (request.optional) plugin.optionalPermissionExplanationDialog else plugin.permissionExplanationDialog
        (dialog as? AlertDialogFragment)?.bindRequest(request, deviceId)
        dialog.show(childFragmentManager, ACCESS)
    }

    override fun onStart() {
        super.onStart()
        KdeConnect.getInstance().addDeviceListChangedCallback(listenerKey) { scheduleRefresh() }
        refresh()
    }

    private fun scheduleRefresh() {
        view?.post { if (isResumed && !parentFragmentManager.isStateSaved) refresh() }
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        val device = current
        if (observed !== device) {
            observed?.removePluginsChangedListener(listener)
            observed = device
            device?.addPluginsChangedListener(listener)
        }
        if (device == null || !device.isPaired) {
            if (isResumed) home()
            return
        }
        offlineName = device.name
        overview = if (device.isReachable) DeviceOverview.read(device) else null
        if (!device.isReachable) {
            (childFragmentManager.findFragmentByTag(ACCESS) as? AlertDialogFragment)?.dismiss()
        }
    }

    override fun onStop() {
        KdeConnect.getInstance().removeDeviceListChangedCallback(listenerKey)
        observed?.removePluginsChangedListener(listener)
        observed = null
        super.onStop()
    }
}
