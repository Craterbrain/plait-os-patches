/*
 * SPDX-FileCopyrightText: 2026 PlaitOS contributors
 * SPDX-License-Identifier: GPL-2.0-only OR GPL-3.0-only OR LicenseRef-KDE-Accepted-GPL
 */
package app.plait.connect.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.plait.design.*
import org.kde.kdeconnect_tp.R
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalContext
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.kde.kdeconnect.KdeConnect
import org.kde.kdeconnect.helpers.StorageHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.notifications.AppDatabase
import org.kde.kdeconnect.plugins.sftp.SftpPlugin
import org.kde.kdeconnect.plugins.sftp.SftpPlugin.StorageInfo

@Composable
internal fun CameraFeedback(settings: Boolean, dismiss: () -> Unit, open: () -> Unit) {
    PlaitScrollSheet(dismiss, stringResource(R.string.findmyphone_preference_title_flashlight)) {
        Text(stringResource(if (settings) R.string.findmyphone_open_settings_for_camera else R.string.findmyphone_camera_explanation))
        PlaitFilledButton({ dismiss(); if (settings) open() }, Modifier.fillMaxWidth()) {
            Text(stringResource(if (settings) R.string.settings else R.string.ok))
        }
    }
}

@Composable
internal fun NotificationFilter(db: AppDatabase, load: () -> List<Pair<String, String>>) {
    var query by rememberSaveable { mutableStateOf("") }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    var all by remember { mutableStateOf(db.allEnabled) }
    val enabled = remember { mutableStateMapOf<String, Boolean>() }
    val apps by produceState<List<Pair<String, String>>?>(null, db) {
        val list = withContext(Dispatchers.IO) { load().map { it to db.isEnabled(it.first) } }
        enabled.putAll(list.associate { it.first.first to it.second })
        value = list.map { it.first }
    }
    Text(stringResource(R.string.filter_apps_info))
    PlaitSearchField(query, { query = it }, "Search apps")
    val list = apps ?: return
    SettingsGroup(sidePadding = 0.dp) {
        row {
            SwitchRow(stringResource(R.string.all), all, { next ->
                db.allEnabled = next
                all = next
                enabled.keys.toList().forEach { enabled[it] = next }
            })
        }
    }
    val results = list.filter { it.second.contains(query, true) || it.first.contains(query, true) }
    if (results.isEmpty()) Text("No matching apps")
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 540.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items(results, key = { it.first }) { (pkg, name) ->
            SettingsGroup(sidePadding = 0.dp) {
                row {
                    SettingsRow(name, subtitle = pkg, onClick = { selected = pkg }, trailing = {
                        PlaitSwitch(enabled[pkg] == true, {
                            db.setEnabled(pkg, it)
                            enabled[pkg] = it
                        })
                    })
                }
            }
        }
    }
    selected?.let { pkg ->
        PlaitScrollSheet({ selected = null }, stringResource(R.string.privacy_options)) {
            Text(list.first { it.first == pkg }.second, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.set_privacy_options))
            SettingsGroup(sidePadding = 0.dp, inset = 16.dp) {
                for ((option, label) in listOf(
                    AppDatabase.PrivacyOptions.BLOCK_CONTENTS to R.string.block_contents,
                    AppDatabase.PrivacyOptions.BLOCK_IMAGES to R.string.block_images
                )) row {
                    var blocked by remember(pkg, option) { mutableStateOf(db.getPrivacy(pkg, option)) }
                    SwitchRow(stringResource(label), blocked, { db.setPrivacy(pkg, option, it); blocked = it })
                }
            }
        }
    }
}

private const val treeFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

// Android grants a tree to the app, even when several peers use it.
private fun Context.releaseUnusedTree(uri: Uri) {
    if (PreferenceManager.getDefaultSharedPreferences(this)
            .getString("share_destination_folder_uri", null) == uri.toString()) return
    val key = Plugin.getPluginKey(SftpPlugin::class.java)
    for (id in KdeConnect.getInstance().devices.keys) {
        val stored = getSharedPreferences("${id}_${key}_preferences", Context.MODE_PRIVATE)
            .getString(getString(SftpPlugin.PREFERENCE_KEY_STORAGE_INFO_LIST), null) ?: continue
        val folders = runCatching { StorageInfo.unserializeList(stored) }.getOrNull() ?: return
        if (folders.any { it.uri == uri }) return
    }
    try {
        contentResolver.releasePersistableUriPermission(uri, treeFlags)
    } catch (_: SecurityException) {
        // The user may already have revoked the grant.
    }
}

@Composable
internal fun StorageFolders(group: PreferenceGroup, initial: List<StorageInfo>, save: (List<StorageInfo>) -> Unit) {
    val context = LocalContext.current
    var folders by remember(group) { mutableStateOf(initial) }
    var selected by rememberSaveable { mutableStateOf(arrayListOf<Uri>()) }
    var editor by rememberSaveable { mutableStateOf(false) }
    var original by rememberSaveable { mutableStateOf<Uri?>(null) }
    var uri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var denied by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { picked ->
        if (picked != null) {
            uri = picked
            denied = false
            if (name.isBlank()) name = StorageHelper.getDisplayName(picked)
        }
    }
    fun edit(item: StorageInfo?) {
        original = item?.uri
        uri = original
        name = item?.displayName.orEmpty()
        denied = false
        editor = true
    }
    fun update(new: List<StorageInfo>) {
        val removed = folders.map { it.uri } - new.map { it.uri }.toSet()
        save(new)
        folders = new
        removed.forEach(context::releaseUnusedTree)
    }
    SectionLabel(group.getPreference(0).title.toString())
    if (folders.isEmpty()) Text(stringResource(R.string.sftp_no_storage_locations_configured))
    else SettingsGroup(sidePadding = 0.dp, inset = 16.dp) {
        for (folder in folders.sortedBy { it.displayName.lowercase() }) row {
            SettingsRow(folder.displayName, subtitle = folder.uri.path, onClick = { edit(folder) }, trailing = {
                PlaitCheckbox(folder.uri in selected, {
                    selected = ArrayList(if (it) selected + folder.uri else selected - folder.uri)
                })
            })
        }
    }
    if (selected.isEmpty()) PlaitFilledButton({ edit(null) }, Modifier.fillMaxWidth()) {
        Text(group.getPreference(1).title.toString())
    } else PlaitTextButton("Delete selected (${selected.size})", {
        update(folders.filterNot { it.uri in selected })
        selected = arrayListOf()
    }, Modifier.fillMaxWidth(), destructive = true)
    if (editor) PlaitScrollSheet({ editor = false }, stringResource(if (original == null)
        R.string.sftp_preference_add_storage_location_title else R.string.sftp_preference_edit_storage_location)) {
        val others = folders.filterNot { it.uri == original }
        val error = when {
            denied -> stringResource(R.string.sftp_missing_permission_error)
            others.any { it.uri == uri } -> stringResource(R.string.sftp_storage_preference_storage_location_already_configured)
            name.isBlank() -> stringResource(R.string.sftp_storage_preference_display_name_cannot_be_empty)
            others.any { it.displayName == name.trim() } -> stringResource(R.string.sftp_storage_preference_display_name_already_used)
            else -> null
        }
        SettingsRow(stringResource(R.string.sftp_storage_preference_storage_location), icon = PlaitIcon.Folder,
            subtitle = uri?.path ?: stringResource(R.string.sftp_storage_preference_click_to_select),
            onClick = { picker.launch(uri) })
        PlaitTextField(name, { name = it }, stringResource(R.string.sftp_storage_preference_display_name),
            error = if (uri == null) null else error)
        PlaitFilledButton({
            val tree = requireNotNull(uri)
            try {
                context.contentResolver.takePersistableUriPermission(tree, treeFlags)
                update(others + StorageInfo(name.trim(), tree))
                editor = false
            } catch (_: SecurityException) { denied = true }
        }, Modifier.fillMaxWidth(), enabled = uri != null && error == null) { Text("Save") }
    }
}
