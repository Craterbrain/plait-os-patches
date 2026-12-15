/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2014 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.Observer
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.plait.connect.ui.ConnectBridge
import app.plait.connect.ui.DiscoveryScreen
import app.plait.design.PlaitTheme
import org.kde.kdeconnect.BackgroundService
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.base.BaseFragment
import org.kde.kdeconnect.helpers.DeviceHelper
import org.kde.kdeconnect.helpers.TrustedNetworkHelper
import org.kde.kdeconnect.ui.compose.screen.pairing.PairingViewModel
import org.kde.kdeconnect_tp.R
import org.kde.kdeconnect_tp.databinding.DevicesListBinding

/** Android permission and discovery lifecycle host for the Plait device list. */
class PairingFragment : BaseFragment<DevicesListBinding>() {

    private val viewModel by viewModels<PairingViewModel>()

    // Single instance so we don't create one observer per updateDeviceList call
    private val connectivityObserver = Observer<Boolean> { updateConnectivityInfoHeader(it) }

    override fun onInflateBinding(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): DevicesListBinding = DevicesListBinding.inflate(inflater, container, false)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        bridge = ConnectBridge(
            viewModel,
            savedInstanceState ?: arguments,
            openPeer = { id, justPaired ->
                @Suppress("DEPRECATION")
                if (justPaired) view.announceForAccessibility(getString(R.string.pair_succeeded))
                (activity as? MainActivity)?.onDeviceSelected(id)
            }
        )
        refreshName()
        createComposeView()
    }

    private lateinit var bridge: ConnectBridge
    private var phoneName by mutableStateOf("")

    fun refreshName() {
        phoneName = DeviceHelper.getDeviceName(requireContext())
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (::bridge.isInitialized) bridge.save(outState)
    }

    private fun hasRequestedPermission(permission: String): Boolean {
        return context
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.getBoolean(permission, false)
            ?: false
    }

    private fun markPermissionRequested(permission: String) {
        context
            ?.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            ?.edit {
                putBoolean(permission, true)
            }
    }

    private fun createComposeView() {
        binding.composeView.apply {
            setContent {
                PlaitTheme {
                    val state by viewModel.pairingUiState.collectAsStateWithLifecycle()

                    DiscoveryScreen(
                        uiState = state,
                        phoneName = phoneName,
                        bridge = bridge,
                        settings = { (activity as MainActivity).openSettings() },
                        about = { (activity as MainActivity).openAbout() },
                        trusted = { startActivity(Intent(activity, TrustedNetworksActivity::class.java)) },
                        onWifiSettingsClick = {
                            startActivity(Intent(Settings.ACTION_WIFI_SETTINGS))
                        },
                        onNotificationSettingsClick = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                val hasRequestedBefore = hasRequestedPermission(Manifest.permission.POST_NOTIFICATIONS)
                                val shouldShowRationale = ActivityCompat.shouldShowRequestPermissionRationale(requireActivity(), Manifest.permission.POST_NOTIFICATIONS)
                                if (hasRequestedBefore && !shouldShowRationale) {
                                    openAppDetailsSettings()
                                } else {
                                    markPermissionRequested(Manifest.permission.POST_NOTIFICATIONS)
                                    notificationsPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            } else {
                                openAppDetailsSettings()
                            }
                        },
                        onLocalNetworkPermissionClick = @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN) {
                            val hasRequestedBefore = hasRequestedPermission(Manifest.permission.ACCESS_LOCAL_NETWORK)
                            val shouldShowRationale = ActivityCompat.shouldShowRequestPermissionRationale(requireActivity(), Manifest.permission.ACCESS_LOCAL_NETWORK)
                            if (hasRequestedBefore && !shouldShowRationale) {
                                openAppDetailsSettings()
                            } else {
                                markPermissionRequested(Manifest.permission.ACCESS_LOCAL_NETWORK)
                                localNetworkPermissionLauncher.launch(Manifest.permission.ACCESS_LOCAL_NETWORK)
                            }
                        },
                        onRefresh = { viewModel.onRefresh() }
                    )
                }
            }
        }
    }

    private val notificationsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                updatePermissionsHeader()
                KdeConnect.getInstance().reloadAllDevicePlugins()
            }
        }

    private val localNetworkPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                updatePermissionsHeader()
                BackgroundService.ForceRefreshConnections(requireContext())
            }
        }

    private val appSettingsLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            updatePermissionsHeader()
            KdeConnect.getInstance().reloadAllDevicePlugins()
            BackgroundService.ForceRefreshConnections(requireContext())
        }

    private fun openAppDetailsSettings() {
        val intent = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", requireContext().packageName, null)
        )
        appSettingsLauncher.launch(intent)
    }

    private fun updateDeviceList() {
        if (!hasBinding || parentFragmentManager.isStateSaved) return
        val service = BackgroundService.instance
        if (service == null) {
            updateConnectivityInfoHeader(isConnectedToNonCellularNetwork = true)
        } else {
            // Observed here rather than in onViewCreated() because the service may not exist yet at that point
            service.isConnectedToNonCellularNetwork.observe(viewLifecycleOwner, connectivityObserver)
            updateConnectivityInfoHeader(service.isConnectedToNonCellularNetwork.value ?: true)
        }

        updatePermissionsHeader()

        bridge.update(KdeConnect.getInstance().devices.values.filter { it.isReachable || it.isPaired })
    }

    private fun updateConnectivityInfoHeader(isConnectedToNonCellularNetwork: Boolean) {
        viewModel.updateConnectivity(
            isWifiAvailable = isConnectedToNonCellularNetwork,
            isTrustedNetwork = TrustedNetworkHelper.isTrustedNetwork(requireContext())
        )
    }

    fun updatePermissionsHeader() {
        val hasNotificationsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                || ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) == PERMISSION_GRANTED

        val hasLocalNetworkPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN
                || ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_LOCAL_NETWORK) == PERMISSION_GRANTED

        viewModel.updatePermissions(
            hasNotificationsPermission = hasNotificationsPermission,
            hasLocalNetworkPermission = hasLocalNetworkPermission,
        )
    }

    override fun onStart() {
        super.onStart()
        KdeConnect.getInstance().addDeviceListChangedCallback("PairingFragment") {
            activity?.runOnUiThread {
                if (isAdded && lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) updateDeviceList()
            }
        }
        BackgroundService.ForceRefreshConnections(requireContext()) // force a network re-discover
        updateDeviceList()
    }

    override fun onResume() {
        super.onResume()
        updateDeviceList()
    }

    override fun onStop() {
        bridge.stop()
        KdeConnect.getInstance().removeDeviceListChangedCallback("PairingFragment")
        super.onStop()
    }

    companion object {
        private const val PREFS_NAME = "permission_prefs"
    }
}
