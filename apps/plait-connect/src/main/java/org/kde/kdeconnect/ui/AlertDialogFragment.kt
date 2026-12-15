/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-FileCopyrightText: 2019 Erik Duisters <e.duisters1@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */

package org.kde.kdeconnect.ui

import android.app.Dialog
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.view.Window
import androidx.activity.ComponentDialog
import androidx.annotation.StringRes
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.fragment.app.DialogFragment
import app.plait.connect.ui.AccessRequest
import app.plait.connect.ui.AccessSheet
import app.plait.design.PlaitTheme
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect_tp.R

open class AlertDialogFragment : DialogFragment() {
    var callback: Callback? = null

    internal fun bindRequest(request: AccessRequest, id: String) {
        requireArguments().apply {
            putString(KEY_PEER, id)
            putString(KEY_PLUGIN, request.key)
            putString(KEY_NAME, request.name)
            putBoolean(KEY_OPTIONAL, request.optional)
        }
    }

    private fun accept() {
        val args = requireArguments()
        val key = args.getString(KEY_PLUGIN)
        if (key != null) {
            val peer = KdeConnect.getInstance().getDevice(args.getString(KEY_PEER)) ?: return dismiss()
            val request = AccessRequest(key, args.getString(KEY_NAME).orEmpty(), args.getBoolean(KEY_OPTIONAL))
            val plugin = request.plugin(peer) ?: return dismiss()
            // Consent callbacks belong to the current plugin instance and cannot survive recreation.
            if (javaClass == AlertDialogFragment::class.java) {
                val fresh = plugin.permissionExplanationDialog as? AlertDialogFragment ?: return dismiss()
                if (fresh.javaClass != javaClass ||
                    fresh.requireArguments().getInt(KEY_MESSAGE_RES_ID) != args.getInt(KEY_MESSAGE_RES_ID)
                ) return dismiss()
                callback = fresh.callback
            }
        }
        if (callback?.onPositiveButtonClicked() != false) dismiss()
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val args = requireArguments()
        val message = args.getInt(KEY_MESSAGE_RES_ID)
        val consent = message == R.string.contacts_per_device_confirmation
        val title = if (consent) KdeConnect.getInstance().getDevice(args.getString(KEY_PEER))?.name
            else args.getInt(KEY_TITLE_RES_ID).takeIf { it != 0 }?.let { getString(it) } ?: args.getString(KEY_TITLE)
        val positive = when {
            consent -> R.string.connect_share_contacts
            this is PermissionsAlertDialogFragment -> R.string.connect_continue
            else -> args.getInt(KEY_POSITIVE_BUTTON_TEXT_RES_ID)
        }
        val negative = args.getInt(KEY_NEGATIVE_BUTTON_TEXT_RES_ID).takeIf { it != 0 }?.let { getString(it) }
        return ComponentDialog(requireContext()).apply {
            requestWindowFeature(Window.FEATURE_NO_TITLE)
            window?.let {
                it.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
                it.setGravity(Gravity.BOTTOM)
                WindowCompat.setDecorFitsSystemWindows(it, false)
            }
            setCanceledOnTouchOutside(true)
            setContentView(ComposeView(context).apply {
                setContent {
                    PlaitTheme {
                        AccessSheet(title, getString(message), getString(positive), negative, ::accept) {
                            callback?.onNegativeButtonClicked()
                            this@AlertDialogFragment.dismiss()
                        }
                    }
                }
            })
        }
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    override fun onCancel(dialog: DialogInterface) {
        super.onCancel(dialog)
        callback?.onCancel()
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        callback?.onDismiss()
    }

    abstract class AbstractBuilder<B : AbstractBuilder<B, F>, F : DialogFragment> {
        protected val args = Bundle()

        abstract fun getThis(): B

        fun setTitle(@StringRes titleResId: Int): B {
            args.putInt(KEY_TITLE_RES_ID, titleResId)
            return getThis()
        }

        fun setTitle(title: String): B {
            args.putString(KEY_TITLE, title)
            return getThis()
        }

        fun setMessage(@StringRes messageResId: Int): B {
            args.putInt(KEY_MESSAGE_RES_ID, messageResId)
            return getThis()
        }

        fun setPositiveButton(@StringRes positiveButtonResId: Int): B {
            args.putInt(KEY_POSITIVE_BUTTON_TEXT_RES_ID, positiveButtonResId)
            return getThis()
        }

        fun setNegativeButton(@StringRes negativeButtonResId: Int): B {
            args.putInt(KEY_NEGATIVE_BUTTON_TEXT_RES_ID, negativeButtonResId)
            return getThis()
        }

        protected abstract fun createFragment(): F

        fun create(): F {
            val fragment = createFragment()
            fragment.arguments = args
            return fragment
        }
    }

    open class Builder : AbstractBuilder<Builder, AlertDialogFragment>() {
        override fun getThis(): Builder = this

        override fun createFragment(): AlertDialogFragment = AlertDialogFragment()
    }

    abstract class Callback {
        // Return true to close the dialog, or false to keep it open
        open fun onPositiveButtonClicked(): Boolean = true
        open fun onNegativeButtonClicked() {}
        open fun onDismiss() {}
        open fun onCancel() {}
    }

    companion object {
        private const val KEY_TITLE_RES_ID = "TitleResId"
        private const val KEY_TITLE = "Title"
        private const val KEY_MESSAGE_RES_ID = "MessageResId"
        private const val KEY_POSITIVE_BUTTON_TEXT_RES_ID = "PositiveButtonResId"
        private const val KEY_NEGATIVE_BUTTON_TEXT_RES_ID = "NegativeButtonResId"
        private const val KEY_PEER = "accessPeer"
        private const val KEY_NAME = "accessName"
        private const val KEY_PLUGIN = "accessPlugin"
        private const val KEY_OPTIONAL = "accessOptional"
    }
}
