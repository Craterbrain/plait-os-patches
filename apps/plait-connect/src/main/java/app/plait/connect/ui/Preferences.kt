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
import android.os.Bundle
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.preference.*
import androidx.recyclerview.widget.RecyclerView
import org.kde.kdeconnect.Device
import org.kde.kdeconnect.DeviceStats
import org.kde.kdeconnect.helpers.DeviceHelper
import org.kde.kdeconnect.plugins.Plugin
import org.kde.kdeconnect.plugins.PluginFactory
import kotlin.math.roundToInt

internal fun Fragment.settingsView(
    title: String,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) = ComposeView(requireContext()).apply {
    setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
    setContent {
        ToolTheme {
            Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface)
                .navigationBarsPadding().imePadding()) {
                PlaitAppBar(title, onBack = { activity?.onBackPressedDispatcher?.onBackPressed() }, actions = actions)
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp), content = content)
            }
        }
    }
}

internal fun Fragment.pluginList(device: Device, open: (Plugin) -> Unit) =
    settingsView(getString(R.string.device_menu_plugins), actions = {
        var stats by remember { mutableStateOf<String?>(null) }
        PlaitActionTile(PlaitIcon.Info, stringResource(R.string.plugin_stats), {
            stats = DeviceStats.getStatsForDevice(device.deviceId)
        })
        stats?.let {
            PlaitScrollSheet({ stats = null }, stringResource(R.string.plugin_stats)) {
                SelectionContainer { Text(it) }
            }
        }
    }) {
        val online by device.isReachableFlow.collectAsStateWithLifecycle()
        SectionLabel(device.name)
        SettingsGroup(sidePadding = 0.dp, inset = 16.dp) {
            for (key in PluginFactory.sortPluginList(device.supportedPlugins)) row {
                val info = PluginFactory.getPluginInfo(key)
                var enabled by remember(device, key) { mutableStateOf(device.isPluginEnabled(key)) }
                val details = enabled && online && device.isPaired && info.hasSettings
                fun toggle(value: Boolean) {
                    device.setPluginEnabled(key, value)
                    enabled = device.isPluginEnabled(key)
                }
                SettingsRow(info.displayName, subtitle = info.description, chevron = details,
                    onClick = {
                        if (details) device.getPluginIncludingWithoutPermissions(key)?.let(open)
                        else toggle(!enabled)
                    }, trailing = { PlaitSwitch(enabled, ::toggle) })
            }
        }
    }

// AndroidX owns inflation, dependency propagation, default values and plugin listeners.
// Only the ComposeView joins the window. No preference view holders are displayed.
abstract class PlaitPreferences : PreferenceFragmentCompat() {
    protected open val heading get() = getString(R.string.settings)
    protected open val scopeLabel: String? get() = null
    private var revision by mutableIntStateOf(0)

    override fun onCreateAdapter(preferenceScreen: PreferenceScreen): RecyclerView.Adapter<*> =
        super.onCreateAdapter(preferenceScreen).also {
            it.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
                override fun onChanged() { revision++ }
                override fun onItemRangeChanged(positionStart: Int, itemCount: Int) { revision++ }
            })
        }

    override fun onResume() {
        super.onResume()
        revision++
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): android.view.View {
        super.onCreateView(inflater, container, savedInstanceState)
        return settingsView(heading) {
            scopeLabel?.let { SectionLabel(it) }
            Preferences(preferenceScreen, revision)
            Extras()
        }
    }

    @Composable protected open fun Extras() {}

    @Composable
    protected open fun ColumnScope.Preferences(group: PreferenceGroup, version: Int) {
        val children = remember(group, version) {
            (0 until group.preferenceCount).map(group::getPreference).filter { it.isVisible }
        }
        var index = 0
        while (index < children.size) {
            val category = children[index] as? PreferenceGroup
            if (category != null) {
                category.title?.let { SectionLabel(it.toString()) }
                category.summary?.let { Text(it.toString()) }
                Preferences(category, version)
                index++
            } else {
                val start = index
                while (index < children.size && children[index] !is PreferenceGroup) index++
                SettingsGroup(sidePadding = 0.dp, inset = 16.dp) {
                    children.subList(start, index).forEach { p -> row { Control(p) } }
                }
            }
        }
    }

    @Composable
    private fun Control(p: Preference) {
        // AndroidX mutates preferences in place. Read the generation in the row's
        // own restart scope so Compose cannot skip it on identity equality.
        val enabled = remember(p, revision) { p.isEnabled && p.isSelectable }
        val title = p.title?.toString().orEmpty()
        val modifier = Modifier.alpha(if (p.isEnabled) 1f else .5f)
        var dialog by rememberSaveable(p.key) { mutableStateOf(false) }
        when (p) {
            is TwoStatePreference -> {
                val summary = (if (p.isChecked) p.summaryOn else p.summaryOff) ?: p.summary
                if (enabled) SwitchRow(title, p.isChecked, {
                    if (p.callChangeListener(it)) {
                        p.isChecked = it
                        revision++
                    }
                }, modifier, summary?.toString())
                else SettingsRow(title, modifier, subtitle = summary?.toString(), trailing = {
                    PlaitSwitch(p.isChecked, null)
                })
            }
            is SeekBarPreference -> {
                var progress by remember(p.value) { mutableFloatStateOf(p.value.toFloat()) }
                SettingsRow(title, modifier, subtitle = p.summary?.toString(), value = progress.roundToInt().toString())
                PlaitSlider(progress, { progress = it }, Modifier.padding(horizontal = 16.dp),
                    range = p.min.toFloat()..p.max.toFloat(), enabled = enabled,
                    steps = (p.max - p.min - 1).coerceAtLeast(0), onValueChangeFinished = {
                        val next = progress.roundToInt()
                        if (p.callChangeListener(next)) p.value = next
                        progress = p.value.toFloat()
                    })
            }
            else -> SettingsRow(title, modifier, subtitle = (p.summary ?: (p as? ListPreference)?.entry)?.toString(),
                onClick = if (!enabled) null else ({
                    if (p is ListPreference || p is EditTextPreference) dialog = true else p.performClick()
                }))
        }
        if (dialog && p is DialogPreference) PlaitScrollSheet({ dialog = false }, p.dialogTitle?.toString() ?: title) {
            p.dialogMessage?.let { Text(it.toString()) }
            when (p) {
                is ListPreference -> p.entries.forEachIndexed { index, entry ->
                    val value = p.entryValues[index].toString()
                    PlaitChoiceRow(entry.toString(), p.value == value, {
                        if (p.callChangeListener(value)) {
                            p.value = value
                            revision++
                        }
                        dialog = false
                    }, radio = true)
                }
                is EditTextPreference -> {
                    var text by rememberSaveable { mutableStateOf(p.text.orEmpty()) }
                    val name = p.key == DeviceHelper.KEY_DEVICE_NAME_PREFERENCE
                    val invalid = name && (text.isBlank() || text.length > DeviceHelper.MAX_DEVICE_NAME_LENGTH ||
                        DeviceHelper.filterDeviceNameInput(text, 0, text.length) != null)
                    PlaitTextField(text, { text = it }, title, singleLine = name,
                        error = if (invalid) stringResource(R.string.invalid_device_name) else null)
                    PlaitFilledButton({
                        if (p.callChangeListener(text)) {
                            p.text = text
                            revision++
                            dialog = false
                        }
                    }, Modifier.fillMaxWidth(), enabled = !invalid) { Text(p.positiveButtonText.toString()) }
                }
            }
        }
    }
}

@Composable
internal fun PermissionSheet(title: Int, message: Int, dismiss: () -> Unit, request: () -> Unit) {
    PlaitScrollSheet(dismiss, stringResource(title)) {
        Text(stringResource(message))
        PlaitFilledButton(request, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ok)) }
        PlaitTextButton(stringResource(R.string.cancel), dismiss, Modifier.fillMaxWidth())
    }
}

@Composable
internal fun MissingPicker(dismiss: () -> Unit) {
    PlaitScrollSheet(dismiss, stringResource(R.string.no_file_browser)) {
        PlaitFilledButton(dismiss, Modifier.fillMaxWidth()) { Text(stringResource(R.string.ok)) }
    }
}
