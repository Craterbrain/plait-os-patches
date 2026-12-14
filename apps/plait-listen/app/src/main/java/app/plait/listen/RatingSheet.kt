package app.plait.listen

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.plait.design.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun RatingSheet(trackId: String, onDismiss: () -> Unit, initial: Int? = null,
    saveRemote: (suspend (Int) -> Unit)? = null, onError: () -> Unit) {
    val context = LocalContext.current
    val db = remember(context) { ListenDatabase.get(context) }
    val scope = rememberCoroutineScope()
    var rating by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    LaunchedEffect(db, trackId) {
        try {
            rating = if (saveRemote != null) initial ?: 0 else withContext(Dispatchers.IO) {
                db.ratingOrNull(trackId) ?: initial ?: 0
            }
        } catch (_: SQLiteException) {
            onDismiss()
            onError()
        }
    }

    PlaitSheet(onDismiss = { if (!saving) onDismiss() }, title = "Rate song") {
        val current = rating
        if (current == null) {
            Text("Loading rating…")
        } else {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                SettingsGroup(sidePadding = 0.dp) {
                    for (stars in 0..5) row {
                        val chosen = stars == current
                        SettingsRow(
                            title = when (stars) { 0 -> "No rating"; 1 -> "1 star"; else -> "$stars stars" },
                            icon = if (chosen && stars > 0) PlaitIcon.StarFill else PlaitIcon.Star,
                            modifier = Modifier.semantics { selected = chosen },
                            value = if (chosen) "Selected" else null,
                            chevron = false,
                            onClick = if (saving) null else ({
                                saving = true
                                scope.launch {
                                    try {
                                        saveRemote?.invoke(stars)
                                        withContext(Dispatchers.IO) { db.setRating(trackId, stars) }
                                        onDismiss()
                                    } catch (e: kotlinx.coroutines.CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        onDismiss()
                                        onError()
                                    } finally {
                                        saving = false
                                    }
                                }
                            }),
                        )
                    }
                }
            }
        }
    }
}
