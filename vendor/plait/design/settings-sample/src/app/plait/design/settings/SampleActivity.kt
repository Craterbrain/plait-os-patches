package app.plait.design.settings

import android.graphics.drawable.LayerDrawable
import android.os.Bundle
import android.view.Gravity
import androidx.preference.Preference
import androidx.preference.PreferenceGroup
import com.android.settingslib.collapsingtoolbar.CollapsingToolbarBaseActivity
import com.android.settingslib.widget.ActionButtonsPreference
import com.android.settingslib.widget.ExpressiveDesignEnabledProvider
import com.android.settingslib.widget.SettingsBasePreferenceFragment

class SampleActivity : CollapsingToolbarBaseActivity(), ExpressiveDesignEnabledProvider {
    override fun isExpressiveDesignEnabled() = true

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.content_frame, SampleFragment()).commit()
        }
    }
}

class SampleFragment : SettingsBasePreferenceFragment() {
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.sample)
        tiles(preferenceScreen)
        findPreference<ActionButtonsPreference>("actions")
            ?.setButton1Text(R.string.open)?.setButton1Icon(R.drawable.ps_export)
            ?.setButton2Text(R.string.uninstall)?.setButton2Icon(R.drawable.ps_delete)
            ?.setButton3Text(R.string.stop)?.setButton3Icon(R.drawable.ps_close)?.setButton3Enabled(false)
        findPreference<com.android.settingslib.widget.BannerMessagePreference>("banner")
            ?.setAttentionLevel(com.android.settingslib.widget.BannerMessagePreference.AttentionLevel.HIGH)
            ?.setPositiveButtonText(R.string.open)?.setNegativeButtonText(R.string.stop)
        findPreference<com.android.settingslib.widget.UsageProgressBarPreference>("usage")?.apply {
            setUsageSummary("64 GB used"); setTotalSummary("256 GB total"); setPercent(64, 256)
        }
        findPreference<com.android.settingslib.widget.SettingsSpinnerPreference>("spinner")?.setAdapter(
            com.android.settingslib.widget.SettingsSpinnerAdapter<String>(requireContext()).apply {
                addAll("Battery", "Screen time")
            })
    }

    /** As Settings' PlaitIconStyler: the icon on a tonal tile. */
    private fun tiles(group: PreferenceGroup) {
        for (i in 0 until group.preferenceCount) {
            val p: Preference = group.getPreference(i)
            if (p is PreferenceGroup) tiles(p)
            val icon = p.icon?.mutate() ?: continue
            icon.setTint(requireContext().getColor(R.color.plait_on_primary_container))
            val size = resources.getDimensionPixelSize(R.dimen.plait_tile_size)
            p.icon = LayerDrawable(arrayOf(requireContext().getDrawable(R.drawable.plait_tonal_tile), icon)).apply {
                setLayerSize(0, size, size)
                setLayerSize(1, size * 3 / 5, size * 3 / 5)
                setLayerGravity(1, Gravity.CENTER)
            }
        }
    }
}
