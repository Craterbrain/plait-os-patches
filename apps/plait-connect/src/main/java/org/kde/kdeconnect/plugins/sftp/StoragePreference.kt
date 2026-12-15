/*
 * SPDX-FileCopyrightText: 2018 Erik Duisters <e.duisters1@gmail.com>
 *
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package org.kde.kdeconnect.plugins.sftp

import android.content.Context
import android.provider.DocumentsContract
import android.util.AttributeSet
import androidx.preference.DialogPreference

class StoragePreference(context: Context, attrs: AttributeSet? = null) :
    DialogPreference(
        context, attrs
    ) {
    var storageInfo: SftpPlugin.StorageInfo? = null
        private set
    init {
        isPersistent = false
    }

    fun setStorageInfo(storageInfo: SftpPlugin.StorageInfo) {
        if (this.storageInfo != null && (this.storageInfo == storageInfo)) {
            return
        }

        if (callChangeListener(storageInfo)) {
            setStorageInfoInternal(storageInfo)
        }
    }

    private fun setStorageInfoInternal(storageInfo: SftpPlugin.StorageInfo) {
        this.storageInfo = storageInfo

        title = storageInfo.displayName
        summary = DocumentsContract.getTreeDocumentId(storageInfo.uri)
    }

    override fun setDefaultValue(defaultValue: Any?) {
        require(defaultValue == null || defaultValue is SftpPlugin.StorageInfo) {
            "StoragePreference defaultValue must be null or an instance of StfpPlugin.StorageInfo"
        }
        super.setDefaultValue(defaultValue)
    }

    override fun onSetInitialValue(defaultValue: Any?) {
        if (defaultValue != null) {
            setStorageInfoInternal(defaultValue as SftpPlugin.StorageInfo)
        }
    }

}
