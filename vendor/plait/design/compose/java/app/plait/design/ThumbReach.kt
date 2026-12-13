package app.plait.design

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/*
 * The parts of the thumb-reach screens (the README's "Section lists within thumb reach" and "Player and detail screens
 * within thumb reach"): the title row, the chip strip that collapses with the bottom bar, and a page's action bar.
 */

/** A root screen's 56 dp title row: the section's name, the app's name and version after it, and [actions] at the right. */
@Composable
fun PlaitSectionTitle(title: String, appName: String, modifier: Modifier = Modifier, actions: @Composable RowScope.() -> Unit = {}) {
    val context = LocalContext.current
    val version = remember(context) {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    Row(modifier.fillMaxWidth().height(56.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface, maxLines = 1)
        Text("$appName $version".trim(), Modifier.weight(1f).padding(start = 10.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        actions()
    }
}

/** The row of chips under the title, 40 dp, scrolling sideways; [height] shrinks to 0 as it collapses. [trailing] stays at the end. */
@Composable
fun PlaitChipStrip(height: Dp, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null, content: @Composable RowScope.() -> Unit) {
    if (height == 0.dp) return
    Box(modifier.fillMaxWidth().height(height).then(if (height < 40.dp) Modifier.clipToBounds() else Modifier)) {
        Row(Modifier.align(Alignment.CenterStart).fillMaxWidth().requiredHeight(40.dp).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, content = content)
            trailing?.invoke()
        }
    }
}

/** A [PlaitFilterChip] for a [PlaitChipStrip]: 32 dp to look at, 48 dp to touch. */
@Composable
fun PlaitStripChip(label: String, selected: Boolean, onClick: () -> Unit) =
    StripText(16) { PlaitFilterChip(label, selected, onClick, Modifier.minimumInteractiveComponentSize().height(32.dp)) }

/** The strip's one creation chip ("New"), which opens a sheet. */
@Composable
fun PlaitStripNewChip(label: String = "New", onClick: () -> Unit) = StripText(18) { PlaitActionChip(label, onClick) }

/** The chips' label on a line that fits the strip. */
@Composable
private fun StripText(lineHeight: Int, content: @Composable () -> Unit) {
    val typography = MaterialTheme.typography
    MaterialTheme(typography = typography.copy(labelLarge = typography.labelLarge.copy(lineHeight = lineHeight.sp)), content = content)
}

/** An icon in a [PlaitChipStrip] (sort, shuffle): a 40 x 32 dp pill, 48 dp to touch. */
@Composable
fun PlaitStripIcon(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    val c = MaterialTheme.colorScheme
    Box(Modifier.minimumInteractiveComponentSize().clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp, 32.dp).background(c.surfaceContainerHighest, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
            PlaitIcon(icon, label, Modifier.size(20.dp), c.onSurfaceVariant)
        }
    }
}

/** A page's own actions in a 76 dp bar, in thumb reach, with its floating button at the end. */
@Composable
fun PlaitPageBar(actions: @Composable RowScope.() -> Unit, modifier: Modifier = Modifier, insetBottom: Boolean = false, fab: @Composable () -> Unit) {
    // A bar of its own (the bottom bar's surface), so the page's list ends at its edge instead of running under the actions.
    // 40 dp tile + 4 + 16 dp label = 60 dp, centred with the 56 dp FAB in a 76 dp bar.
    Box(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
        .then(if (insetBottom) Modifier.navigationBarsPadding() else Modifier)) {
        Row(modifier.fillMaxWidth().height(76.dp).padding(start = 8.dp, end = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, content = actions)
            fab()
        }
    }
}

/** A tile with its name under it: a player's action row (44 x 36 dp), or a [PlaitPageBar] (40 x 40 dp, in columns of at least 88 dp). */
@Composable
fun PlaitLabelTile(label: String, @DrawableRes icon: Int, onClick: () -> Unit, modifier: Modifier = Modifier,
    width: Dp = 44.dp, height: Dp = 36.dp, enabled: Boolean = true, active: Boolean = false) {
    val c = MaterialTheme.colorScheme
    val playerAction = height == 36.dp
    // Page actions get 88 dp columns, wider when a label needs it ("Mark as finished"), so labels are never cut off
    Column(
        modifier.then(if (playerAction) Modifier.width(48.dp) else Modifier.widthIn(min = 88.dp)).heightIn(min = 48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Box(Modifier.size(width, height).background(if (active) c.primary else c.primaryContainer, RoundedCornerShape(12.dp)),
            contentAlignment = Alignment.Center) {
            PlaitIcon(icon, null, Modifier.size(22.dp),
                if (!enabled) c.onPrimaryContainer.copy(alpha = .38f) else if (active) c.onPrimary else c.onPrimaryContainer)
        }
        // The label sits 4 dp under the tile at its natural 16 sp line, so descenders are never clipped
        // (a 36 dp tile + 4 + 16 = 56 dp action row; the tile keeps its 48 dp touch column).
        Spacer(Modifier.height(4.dp))
        val standardScale = LocalDensity.current.fontScale <= 1f
        val labelWidth = if (playerAction) Modifier.wrapContentWidth(unbounded = true) else Modifier.padding(horizontal = 4.dp)
        Text(label, labelWidth.then(if (standardScale) Modifier.height(16.dp) else Modifier), style = MaterialTheme.typography.labelMedium,
            color = c.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

const val COLLAPSE_SETTLE_MS = 150

fun collapseAfterScroll(amount: Float, consumedY: Float, max: Int, atTop: Boolean = false): Float =
    if (atTop) 0f else (amount - consumedY).coerceIn(0f, max.toFloat())

fun collapseTarget(amount: Float, max: Int): Float = if (amount * 2 >= max) max.toFloat() else 0f

/** The heights of the chips, the mini player and the bottom bar after [amount] px: top and bottom give up the same. */
fun collapseHeights(amount: Float, chips: Int, mini: Int, bar: Int, barRange: Int): List<Int> {
    val shrink = amount.roundToInt().coerceIn(0, chips)
    val barShrink = if (chips == 0) 0 else (shrink.toFloat() * barRange / chips).roundToInt()
    return listOf(chips - shrink, mini - (shrink - barShrink), bar - barShrink)
}

/**
 * How far the top and bottom have collapsed, in px, following the list's scroll direction: any scroll up brings them
 * back, the top of the list always shows them, and a scroll that ends part-way settles to the nearer end.
 */
class PlaitCollapse(val max: Int, scope: CoroutineScope, private val atTop: () -> Boolean) {
    var amount by mutableFloatStateOf(0f)
        private set
    private var pending: Job? = null

    fun reset() {
        pending?.cancel()
        amount = 0f
    }

    val connection = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (consumed.y == 0f && available.y <= 0f) return Offset.Zero
            pending?.cancel()
            amount = collapseAfterScroll(amount, consumed.y, max, atTop = atTop())
            // Wheel and accessibility scrolls may have no fling callback.
            if (amount > 0f && amount < max) pending = scope.launch { delay(180); settle() }
            return Offset.Zero
        }

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
            pending?.cancel()
            if (atTop()) reset() else pending = scope.launch { settle() }
            return Velocity.Zero
        }
    }

    private suspend fun settle() {
        val target = if (atTop()) 0f else collapseTarget(amount, max)
        if (amount != target) animate(amount, target, animationSpec = tween(COLLAPSE_SETTLE_MS)) { value, _ -> amount = value }
    }
}
