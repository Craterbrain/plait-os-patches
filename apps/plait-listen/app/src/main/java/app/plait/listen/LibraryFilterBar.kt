package app.plait.listen

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.plait.design.*

@Composable
internal fun FilterOptionsSheet(dismiss: () -> Unit, sort: (() -> Unit)? = null, save: () -> Unit) {
    PlaitScrollSheet(dismiss, title = "Filter options") {
        SettingsGroup(sidePadding = 0.dp) {
            if (sort != null) row { SettingsRow("Sort by…", onClick = sort) }
            row { SettingsRow("Save as smart playlist", icon = PlaitIcon.QueueMusic, onClick = save, chevron = false) }
        }
    }
}


@Composable
internal fun FilteringLibrary() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        PlaitSpinner(Modifier.semantics { contentDescription = "Filtering library" })
    }
}
