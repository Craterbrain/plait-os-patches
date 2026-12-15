/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2023 Albert Vaca Cintora <albertvaka@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.mpris

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.net.toUri
import androidx.fragment.app.Fragment
import app.plait.connect.ui.PlayerControls
import app.plait.connect.ui.ToolTheme
import java.net.MalformedURLException
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.DEFAULT_MAX_VOLUME
import org.kde.kdeconnect.helpers.DEFAULT_VOLUME_STEP
import org.kde.kdeconnect.helpers.VideoUrlsHelper
import org.kde.kdeconnect.helpers.calculateNewVolume
import org.kde.kdeconnect.plugins.mpris.MprisPlugin.MprisPlayer
import org.kde.kdeconnect_tp.R

class MprisNowPlayingFragment : Fragment(), VolumeKeyListener {
    private lateinit var plugin: MprisPlugin
    private var targetPlayer: MprisPlayer? = null
    private var targetPlayerName = ""
    private var showRemainingTime by mutableStateOf(false)
    private var revision by mutableIntStateOf(0)
    private var progress by mutableLongStateOf(0)
    private var tracking = false
    private val positionSeekUpdateHandler = Handler(Looper.getMainLooper())
    private val positionSeekUpdateRunnable = object : Runnable {
        override fun run() {
            if (view == null || tracking) return
            progress = targetPlayer?.position ?: 0
            positionSeekUpdateHandler.postDelayed(this, 1000)
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?) =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val intent = requireActivity().intent
        targetPlayerName = intent.getStringExtra(MprisActivity.EXTRA_PLAYER)
            ?: savedInstanceState?.getString("targetPlayer").orEmpty()
        intent.removeExtra(MprisActivity.EXTRA_PLAYER)
        showRemainingTime = savedInstanceState?.getBoolean("showRemainingTime") ?: false
        val id = requireArguments().getString(EXTRA_DEVICE_ID)
        plugin = KdeConnect.getInstance().getDevicePlugin<MprisPlugin>(id) ?: return requireActivity().finish()
        val interval = (plugin.preferences.getString(getString(R.string.mpris_time_key), null)
            ?: getString(R.string.mpris_time_default)).toInt()
        tracking = false
        plugin.setPlayerStatusUpdatedHandler("activity") { refresh() }
        plugin.setPlayerListUpdatedHandler("activity") { refresh() }
        positionSeekUpdateHandler.postDelayed(positionSeekUpdateRunnable, 200)
        (view as ComposeView).setContent {
            ToolTheme {
                PlayerControls(plugin.playerList, targetPlayer, interval, progress, showRemainingTime,
                    { showRemainingTime = !showRemainingTime }, ::select, ::seek, ::openUrl, revision)
            }
        }
    }

    private fun refresh() {
        activity?.runOnUiThread {
            if (view == null) return@runOnUiThread
            targetPlayer = plugin.getPlayerStatus(targetPlayerName) ?: plugin.playingPlayer
                ?: plugin.getPlayerStatus(plugin.playerList.firstOrNull())
            targetPlayer?.let { targetPlayerName = it.playerName }
            if (!tracking) progress = targetPlayer?.position ?: 0
            revision++
        }
    }

    private fun select(name: String) {
        if (name == targetPlayer?.playerName) return
        targetPlayerName = name
        refresh()
        if (targetPlayer?.isPlaying == true) MprisMediaSession.instance.playerSelected(targetPlayer)
    }

    private fun seek(value: Int?) {
        positionSeekUpdateHandler.removeCallbacks(positionSeekUpdateRunnable)
        tracking = value != null
        if (value != null) progress = value.toLong()
        else {
            targetPlayer?.sendSetPosition(progress.toInt())
            positionSeekUpdateHandler.postDelayed(positionSeekUpdateRunnable, 200)
        }
    }

    override fun onResume() {
        super.onResume()
        if (::plugin.isInitialized) {
            plugin.isControlActivityVisible = true
        }
    }

    override fun onPause() {
        if (::plugin.isInitialized) {
            plugin.isControlActivityVisible = false
        }
        super.onPause()
    }

    override fun onDestroyView() {
        positionSeekUpdateHandler.removeCallbacks(positionSeekUpdateRunnable)
        unregisterPluginHandlers()
        super.onDestroyView()
    }

    private fun unregisterPluginHandlers() {
        if (::plugin.isInitialized) {
            plugin.removePlayerListUpdatedHandler("activity")
            plugin.removePlayerStatusUpdatedHandler("activity")
        }
    }

    private fun updateVolume(step: Int) {
        val targetPlayer = targetPlayer ?: return

        val newVolume = calculateNewVolume(targetPlayer.volume, DEFAULT_MAX_VOLUME, step)

        if (targetPlayer.volume != newVolume) {
            targetPlayer.sendSetVolume(newVolume)
        }
    }

    private fun openUrl() {
        val player = targetPlayer ?: return
        val url = player.getHttpUrl() ?: return
        try {
            val uri = VideoUrlsHelper.formatUriWithSeek(
                VideoUrlsHelper.convertToAndFromYoutubeTvLinks(url), player.position).toUri()
            startActivity(Intent(Intent.ACTION_VIEW, uri))
            player.sendPause()
        } catch (_: MalformedURLException) {
            Toast.makeText(requireContext(), R.string.cant_open_url, Toast.LENGTH_LONG).show()
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.cant_open_url, Toast.LENGTH_LONG).show()
        }
    }

    override fun onVolumeUp() {
        updateVolume(DEFAULT_VOLUME_STEP)
    }

    override fun onVolumeDown() {
        updateVolume(-DEFAULT_VOLUME_STEP)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("showRemainingTime", showRemainingTime)
        if (targetPlayer != null) {
            outState.putString("targetPlayer", targetPlayerName)
        }
    }

    companion object {
        const val EXTRA_DEVICE_ID: String = "deviceId"

        fun newInstance(deviceId: String): MprisNowPlayingFragment {
            return MprisNowPlayingFragment().apply {
                arguments = Bundle().apply {
                    putString(EXTRA_DEVICE_ID, deviceId)
                }
            }
        }
    }
}
