/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2014 Ahmed I. Khalil <ahmedibrahimkhali@gmail.com>
 * SPDX-FileCopyrightText: 2020 Sylvia van Os <sylvia@hackerchick.me>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.mousepad

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import app.plait.connect.ui.*
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.ui.PermissionsAlertDialogFragment
import org.kde.kdeconnect_tp.R

class BigscreenActivity : AppCompatActivity() {

    private lateinit var plugin: MousePadPlugin

    private val speechResultLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            // The results are ordered by confidence, use the first one
            val firstResult = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
            if (firstResult != null) {
                plugin.sendText(firstResult)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        plugin = KdeConnect.getInstance().getDevicePlugin<MousePadPlugin>(intent.getStringExtra(EXTRA_DEVICE_ID))
            ?: return finish()
        tool(R.string.open_mousepad_tv, plugin.device) {
            TvRemote(plugin, if (SpeechRecognizer.isRecognitionAvailable(this@BigscreenActivity)) ::voice else null) {
                startActivity(Intent(this@BigscreenActivity, MousePadActivity::class.java).apply {
                    putExtra(MousePadActivity.EXTRA_DEVICE_ID, plugin.device.deviceId)
                })
            }
        }
    }

    private fun voice() {
        if (plugin.hasMicPermission()) {
            activateSTT()
        } else {
            PermissionsAlertDialogFragment.Builder()
                .setTitle(plugin.displayName)
                .setMessage(R.string.bigscreen_optional_permission_explanation)
                .setPermissions(arrayOf(Manifest.permission.RECORD_AUDIO))
                .setReloadPluginsOnResult(false) // We will check again when the user clicks micButton again
                .create()
                .show(supportFragmentManager, null)
        }
    }

    fun activateSTT() {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(
                RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
            )
            putExtra(RecognizerIntent.EXTRA_PROMPT, R.string.bigscreen_speech_extra_prompt)
        }
        speechResultLauncher.launch(intent)
    }

    companion object {
        const val EXTRA_DEVICE_ID = "deviceId"
    }
}

