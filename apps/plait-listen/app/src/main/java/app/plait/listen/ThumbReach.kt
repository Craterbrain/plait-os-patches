package app.plait.listen

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import app.plait.design.*

@Composable
internal fun ThumbLibraryTitle(section: LibrarySection, settings: () -> Unit) =
    PlaitSectionTitle(section.label, "Listen", Modifier.testTag("top_title")) {
        PlaitActionTile(PlaitIcon.Settings, "Settings", settings)
    }

@Composable
internal fun ThumbLibraryNav(section: LibrarySection, height: Dp, fraction: Float,
    select: (LibrarySection) -> Unit, search: () -> Unit) {
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
        .navigationBarsPadding().consumeWindowInsets(WindowInsets.navigationBars)) {
        PlaitNavigationBar(Modifier.height(height).testTag("bottom_bar")) {
            LibrarySection.entries.forEach { destination ->
                PlaitNavItem(section == destination, { select(destination) }, destination.icon, destination.label, collapsed = fraction)
            }
            PlaitNavItem(false, search, PlaitIcon.Search, "Search", collapsed = fraction, modifier = Modifier.testTag("nav_search"))
        }
    }
}
