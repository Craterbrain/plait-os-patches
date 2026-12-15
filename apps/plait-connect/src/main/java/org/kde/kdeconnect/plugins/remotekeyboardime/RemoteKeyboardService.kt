/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2017 Holger Kaelberer <holger.k@elberer.de>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.plugins.remotekeyboardime

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import androidx.core.content.getSystemService
import androidx.lifecycle.*
import androidx.savedstate.*
import app.plait.connect.ui.KeyboardStrip
import org.kde.kdeconnect.ui.MainActivity
import org.kde.kdeconnect.ui.PluginSettingsActivity
import org.kde.kdeconnect_tp.R

open class RemoteKeyboardService : InputMethodService(), LifecycleOwner, SavedStateRegistryOwner {
    private val registry = LifecycleRegistry(this)
    private val savedState = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = registry
    override val savedStateRegistry get() = savedState.savedStateRegistry
    private var connected by mutableStateOf(false)

    /**
     * Whether this InputMethod is currently visible.
     */
    var visible: Boolean = false

    val handler: Handler = Handler(Looper.getMainLooper())

    fun updateInputView() {
        connected = RemoteKeyboardIMEPlugin.isConnected()
    }

    override fun onCreate() {
        savedState.performRestore(null)
        registry.currentState = Lifecycle.State.CREATED
        super.onCreate()
        visible = false
        instance = this
        Log.d("RemoteKeyboardService", "Remote keyboard initialized")
    }

    override fun onDestroy() {
        super.onDestroy()
        // InputMethodService can finish a visible input view during super.onDestroy().
        registry.currentState = Lifecycle.State.DESTROYED
        visible = false
        instance = null
        Log.d("RemoteKeyboardService", "Destroyed")
    }

    override fun onCreateInputView(): View {
        updateInputView()
        window.window?.decorView?.apply {
            setViewTreeLifecycleOwner(this@RemoteKeyboardService)
            setViewTreeSavedStateRegistryOwner(this@RemoteKeyboardService)
        }
        return ComposeView(this).apply {
            setContent { KeyboardStrip(connected, ::onPress) }
        }
    }

    override fun onStartInputView(attribute: EditorInfo, restarting: Boolean) {
//        Log.d("RemoteKeyboardService", "onStartInputView");
        super.onStartInputView(attribute, restarting)
        registry.currentState = Lifecycle.State.RESUMED
        updateInputView()
        visible = true
        val instances = RemoteKeyboardIMEPlugin.acquireInstances()
        try {
            for (i in instances) {
                i.notifyKeyboardState(true)
            }
        } finally {
            RemoteKeyboardIMEPlugin.releaseInstances()
        }

        window?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
//        Log.d("RemoteKeyboardService", "onFinishInputView");
        super.onFinishInputView(finishingInput)
        registry.currentState = Lifecycle.State.CREATED
        visible = false
        val instances = RemoteKeyboardIMEPlugin.acquireInstances()
        try {
            for (i in instances) {
                i.notifyKeyboardState(false)
            }
        } finally {
            RemoteKeyboardIMEPlugin.releaseInstances()
        }

        window?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun onPress(primaryCode: Int) {
        when (primaryCode) {
            0 -> { // "hide keyboard"
                requestHideSelf(0)
            }
            1 -> { // "settings"
                val instances = RemoteKeyboardIMEPlugin.acquireInstances()
                try {
                    if (instances.size == 1) { // single instance of RemoteKeyboardPlugin -> access its settings
                        val plugin = instances[0]
                        val intent = PluginSettingsActivity.createIntent(this, plugin.deviceId, plugin.pluginKey).apply {
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK
                        }
                        startActivity(intent)
                    } else { // != 1 instance of plugin -> show main activity view
                        val intent = Intent(this, MainActivity::class.java).apply {
                            putExtra(MainActivity.FLAG_FORCE_OVERVIEW, true)
                            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                        }
                        startActivity(intent)
                        if (instances.isEmpty()) {
                            Toast.makeText(this, R.string.remotekeyboard_not_connected, Toast.LENGTH_SHORT).show()
                        } else { // instances.size > 1
                            Toast.makeText(this, R.string.remotekeyboard_multiple_connections, Toast.LENGTH_SHORT).show()
                        }
                    }
                } finally {
                    RemoteKeyboardIMEPlugin.releaseInstances()
                }
            }
            2 -> { // "keyboard"
                val imm = getSystemService<InputMethodManager>()
                imm?.showInputMethodPicker()
            }
            3 -> { // "connected"?
                if (RemoteKeyboardIMEPlugin.isConnected()) {
                    Toast.makeText(this, R.string.remotekeyboard_connected, Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, R.string.remotekeyboard_not_connected, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    companion object {
        /**
         * Reference to our instance
         * null if this InputMethod is not currently selected.
         */
        var instance: RemoteKeyboardService? = null
    }
}
