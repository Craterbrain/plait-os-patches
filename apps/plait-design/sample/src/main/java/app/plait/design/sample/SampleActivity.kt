package app.plait.design.sample

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import app.plait.design.ListRow
import app.plait.design.PlaitTheme
import app.plait.design.PlaitTopBar
import app.plait.design.SettingsGroup

/**
 * The gallery: every part of plait-design, a page at a time, on the system's colours. tools/contrast.py opens each page
 * (`am start --es page <name>`) and measures it; by hand, pick a page from the list.
 */
class SampleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val start = intent.getStringExtra("page")
        setContent {
            PlaitTheme(dynamicColor = intent.getStringExtra("colors") != "graphite") {
                var page by remember { mutableStateOf(start) }
                val scheme = MaterialTheme.colorScheme
                val x = PlaitTheme.extras
                SideEffect {
                    val extras = mapOf("success" to x.success, "successContainer" to x.successContainer, "warning" to x.warning, "warningContainer" to x.warningContainer)
                    (roles(scheme) + extras).forEach { (k, v) -> Log.i("PlaitScheme", "$k=%08X".format(v.toArgb())) }
                }
                androidx.activity.compose.BackHandler(page != null && start == null) { page = null }
                Column(Modifier.fillMaxSize().background(scheme.surface).systemBarsPadding().verticalScroll(rememberScrollState())) {
                    val show = PAGES[page]
                    if (show != null) show() else {
                        PlaitTopBar("Plait Design", showAppVersion = true)
                        SettingsGroup { PAGES.keys.forEach { name -> row { ListRow(name, onClick = { page = name }) } } }
                    }
                }
            }
        }
    }
}

private fun roles(c: ColorScheme): Map<String, Color> = mapOf(
    "primary" to c.primary, "onPrimary" to c.onPrimary, "primaryContainer" to c.primaryContainer, "onPrimaryContainer" to c.onPrimaryContainer,
    "secondaryContainer" to c.secondaryContainer, "onSecondaryContainer" to c.onSecondaryContainer, "tertiary" to c.tertiary,
    "surface" to c.surface, "onSurface" to c.onSurface, "onSurfaceVariant" to c.onSurfaceVariant,
    "surfaceContainerLow" to c.surfaceContainerLow, "surfaceContainer" to c.surfaceContainer, "surfaceContainerHigh" to c.surfaceContainerHigh,
    "surfaceContainerHighest" to c.surfaceContainerHighest, "outline" to c.outline, "outlineVariant" to c.outlineVariant, "error" to c.error, "onError" to c.onError,
)
