package app.plait.design

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Drag to reorder rows of a LazyColumn by a handle. [onMove] gets LazyColumn indices (headers included) and must
 * move the item at once, so the dragged row's key lands where the finger is; [movable] says which keys take part.
 */
class ReorderState internal constructor(
    private val list: LazyListState,
    private val movable: (Any) -> Boolean,
    /** Keys that are positions (a playlist may hold a song twice): the dragged row takes its new place's key. */
    private val positionalKeys: Boolean,
    private val onMove: (from: Int, to: Int) -> Unit,
) {
    var dragging by mutableStateOf<Any?>(null)
        private set
    internal var offset by mutableFloatStateOf(0f)
        private set

    private var gestureKey: Any? = null

    internal fun start(key: Any) {
        gestureKey = key
        dragging = key
        offset = 0f
    }

    internal fun drag(dy: Float) {
        offset += dy
        val items = list.layoutInfo.visibleItemsInfo
        val current = items.firstOrNull { it.key == dragging } ?: return
        val middle = (current.offset + offset + current.size / 2f).toInt()
        val target = items.firstOrNull {
            it.key != dragging && movable(it.key) && middle in it.offset until it.offset + it.size
        } ?: return
        onMove(current.index, target.index)
        offset += current.offset - target.offset
        if (positionalKeys) dragging = target.key
    }

    internal fun endGesture(key: Any) {
        if (gestureKey != key) return
        gestureKey = null
        dragging = null
        offset = 0f
    }
}

/** Remembers reorder state for [list] and whether its row keys are positional. */
@Composable
fun rememberReorderState(
    list: LazyListState,
    movable: (Any) -> Boolean,
    positionalKeys: Boolean = false,
    onMove: (from: Int, to: Int) -> Unit,
): ReorderState {
    val move by rememberUpdatedState(onMove)
    val canMove by rememberUpdatedState(movable)
    return remember(list, positionalKeys) { ReorderState(list, { canMove(it) }, positionalKeys) { a, b -> move(a, b) } }
}

/** Lifts the row that is being dragged above the others and keeps it under the finger. */
fun Modifier.reorderRow(state: ReorderState, key: Any): Modifier {
    val lifted = state.dragging == key
    return this.zIndex(if (lifted) 1f else 0f).graphicsLayer {
        translationY = if (lifted) state.offset else 0f
        shadowElevation = if (lifted) 8f else 0f
    }
}

/** The handle: drag it to move the row; screen readers get "Move up" and "Move down" instead. */
@Composable
fun PlaitReorderHandle(state: ReorderState, key: Any, moveUp: (() -> Unit)?, moveDown: (() -> Unit)?) {
    val haptics = LocalHapticFeedback.current
    PlaitIcon(
        PlaitIcon.DragHandle, "Drag to reorder",
        Modifier.size(40.dp)
            .pointerInput(key, state) {
                try {
                    detectDragGestures(
                        onDragStart = {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            state.start(key)
                        },
                        onDragEnd = { state.endGesture(key) },
                        onDragCancel = { state.endGesture(key) },
                    ) { change, amount ->
                        change.consume()
                        state.drag(amount.y)
                    }
                } finally {
                    state.endGesture(key)
                }
            }
            .semantics {
                customActions = listOfNotNull(
                    moveUp?.let { CustomAccessibilityAction("Move up") { it(); true } },
                    moveDown?.let { CustomAccessibilityAction("Move down") { it(); true } },
                )
            }
            .padding(8.dp),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
