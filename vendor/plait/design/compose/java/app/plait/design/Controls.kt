package app.plait.design

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextFieldColors
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * The controls apps used to take straight from Material, each with its own colours. Every pair here is a role and its
 * on-role, so it stays readable for any wallpaper; tools/contrast.py checks that on the emulator.
 */

/** A count on an icon (unread, missed): the accent with its own text colour. Nothing at 0, "99+" past 99. */
@Composable
fun PlaitBadge(count: Int, modifier: Modifier = Modifier) {
    if (count <= 0) return
    val c = MaterialTheme.colorScheme
    Box(
        modifier.sizeIn(minWidth = 18.dp, minHeight = 18.dp).background(c.primary, CircleShape).padding(horizontal = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(if (count > 99) "99+" else "$count", style = MaterialTheme.typography.labelMedium, color = c.onPrimary, maxLines = 1)
    }
}

/**
 * An action in a bottom bar or a row: a 40 dp tonal tile in a 48 dp touch target; [main] is the one solid action.
 * [size] is the touch target: a player's big Play button is 72 dp.
 */
@Composable
fun PlaitActionTile(
    @DrawableRes icon: Int,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    main: Boolean = false,
    enabled: Boolean = true,
    size: Dp = 48.dp,
) {
    val c = MaterialTheme.colorScheme
    val large = size > 48.dp
    val background = if (!enabled) c.surfaceContainerHighest else if (main) c.primary else c.primaryContainer
    val tint = if (!enabled) c.onSurface.copy(alpha = 0.38f) else if (main) c.onPrimary else c.onPrimaryContainer
    IconButton(onClick, modifier.size(size), enabled = enabled) {
        Box(Modifier.size(size - 8.dp).background(background, RoundedCornerShape(if (large) 22.dp else 12.dp)), contentAlignment = Alignment.Center) {
            PlaitIcon(icon, label, Modifier.size(if (large) 32.dp else 24.dp), tint)
        }
    }
}

/** A quiet icon action inside a row or a card (remove, clear): no tile, in the second-line colour. */
@Composable
fun PlaitIconButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) =
    IconButton(onClick, modifier) { PlaitIcon(icon, label, tint = MaterialTheme.colorScheme.onSurfaceVariant) }

/** A confirmation. [confirm] says what happens ("Remove", not "OK"); [destructive] colours it as an error. */
@Composable
fun PlaitDialog(
    title: String,
    confirm: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    dismiss: String? = "Cancel",
    destructive: Boolean = false,
    confirmEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    PlaitDialog(
        title = title, onDismissRequest = onDismiss,
        confirmButton = { PlaitTextButton(confirm, onConfirm, enabled = confirmEnabled, destructive = destructive) },
        dismissButton = dismiss?.let { { PlaitTextButton(it, onDismiss) } },
        content = content,
    )
}

/**
 * The same dialog for one with buttons of its own (several answers, or an outside tap that means something other than the
 * dismiss button). Fill the slots with [PlaitTextButton]s.
 */
@Composable
fun PlaitDialog(
    title: String?,
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    dismissButton: (@Composable () -> Unit)? = null,
    icon: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val c = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismissRequest,
        icon = icon,
        title = title?.let { { Text(it, style = MaterialTheme.typography.titleLarge) } },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp), content = content) },
        confirmButton = confirmButton,
        dismissButton = dismissButton,
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = c.surfaceContainerHigh, titleContentColor = c.onSurface, textContentColor = c.onSurfaceVariant,
    )
}

/** Something to read, and one button to close it. */
@Composable
fun PlaitMessageDialog(message: String, onDismiss: () -> Unit, title: String? = null, button: String = "OK") =
    PlaitDialog(title, onDismiss, confirmButton = { PlaitTextButton(button, onDismiss) }) { Text(message) }

/** A text-only action: in a dialog, or at the end of a card. [flush] drops its side padding, to line up with the text above. */
@Composable
fun PlaitTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true,
    destructive: Boolean = false, flush: Boolean = false) {
    val c = MaterialTheme.colorScheme
    if (flush) {
        // Not a TextButton: that centres a short label in its minimum width, which would indent it
        Box(modifier.heightIn(min = 48.dp).clickable(enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.CenterStart) {
            Text(text, style = MaterialTheme.typography.labelLarge,
                color = when { !enabled -> c.onSurface.copy(alpha = 0.38f); destructive -> c.error; else -> c.primary })
        }
        return
    }
    TextButton(
        onClick, modifier, enabled, shape = MaterialTheme.shapes.medium,
        colors = ButtonDefaults.textButtonColors(contentColor = if (destructive) c.error else c.primary),
    ) { Text(text, style = MaterialTheme.typography.labelLarge) }
}

/** One of two or three choices that are always all in view; [selected] is an index into [labels]. */
@Composable
fun PlaitSegmented(labels: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier,
    enabled: (Int) -> Boolean = { true }) {
    val c = MaterialTheme.colorScheme
    SingleChoiceSegmentedButtonRow(modifier.fillMaxWidth()) {
        labels.forEachIndexed { i, label ->
            SegmentedButton(
                selected = i == selected, onClick = { onSelect(i) }, enabled = enabled(i),
                shape = SegmentedButtonDefaults.itemShape(i, labels.size, MaterialTheme.shapes.medium),
                colors = SegmentedButtonDefaults.colors(
                    activeContainerColor = c.primaryContainer, activeContentColor = c.onPrimaryContainer, activeBorderColor = c.outline,
                    inactiveContainerColor = c.surface, inactiveContentColor = c.onSurface, inactiveBorderColor = c.outline,
                ),
            ) { Text(label, style = MaterialTheme.typography.labelLarge) }
        }
    }
}

/** A choice to tick, or one of several ([radio]); the whole row answers. Goes in a sheet, a dialog or a [SettingsGroup]. */
@Composable
fun PlaitChoiceRow(title: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, subtitle: String? = null,
    radio: Boolean = false) {
    val c = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().heightIn(min = 48.dp).then(
            if (radio) Modifier.selectable(selected, role = Role.RadioButton, onClick = onClick)
            else Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { onClick() }),
        ).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (radio) PlaitRadioButton(selected, null, Modifier.padding(start = 12.dp)) else PlaitCheckbox(selected, null, Modifier.padding(start = 12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = c.onSurface)
            if (subtitle != null) Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant)
        }
    }
}

/** A hairline, for the few places that are not a [SettingsGroup] (which draws its own). */
@Composable
fun PlaitDivider(modifier: Modifier = Modifier) =
    HorizontalDivider(modifier, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))

/** The strip above the bottom bar that holds a section's daily action, in thumb reach. */
@Composable
fun PlaitBottomStrip(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) =
    Surface(modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerLow, contentColor = MaterialTheme.colorScheme.onSurface) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
        )
    }

/** An overflow menu, on the raised surface; fill it with [PlaitMenuItem]s. */
@Composable
fun PlaitMenu(expanded: Boolean, onDismiss: () -> Unit, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) =
    DropdownMenu(expanded, onDismiss, modifier, shape = MaterialTheme.shapes.large,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh, content = content)

@Composable
fun PlaitMenuItem(text: String, onClick: () -> Unit, @DrawableRes icon: Int? = null, destructive: Boolean = false, enabled: Boolean = true) {
    val c = MaterialTheme.colorScheme
    val fg = if (!enabled) c.onSurface.copy(alpha = 0.38f) else if (destructive) c.error else c.onSurface
    DropdownMenuItem(
        text = { Text(text, style = MaterialTheme.typography.bodyLarge, color = fg) }, onClick = onClick, enabled = enabled,
        leadingIcon = icon?.let { { PlaitIcon(it, null, Modifier.size(24.dp), if (destructive || !enabled) fg else c.onSurfaceVariant) } },
    )
}

/** A field to type in. [error] replaces [help] and turns the outline to the error colour. */
@Composable
fun PlaitTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String?,
    modifier: Modifier = Modifier,
    help: String? = null,
    error: String? = null,
    enabled: Boolean = true,
    singleLine: Boolean = true,
    placeholder: String? = null,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    textStyle: TextStyle = LocalTextStyle.current,
    trailing: (@Composable () -> Unit)? = null,
) {
    val under = error ?: help
    OutlinedTextField(
        value, onValueChange, modifier.fillMaxWidth(), enabled = enabled, singleLine = singleLine, isError = error != null,
        minLines = minLines, maxLines = maxLines, textStyle = textStyle, trailingIcon = trailing,
        label = label?.let { { Text(it) } },
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = under?.let { { Text(it, style = MaterialTheme.typography.labelMedium) } },
        visualTransformation = visualTransformation, keyboardOptions = keyboardOptions, keyboardActions = keyboardActions,
        shape = MaterialTheme.shapes.medium,
        colors = fieldColors(),
    )
}

/** The same field for an app that sets the selection (a rename that starts with the whole name selected). */
@Composable
fun PlaitTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) = OutlinedTextField(
    value, onValueChange, modifier.fillMaxWidth(), singleLine = true, label = { Text(label) },
    keyboardOptions = keyboardOptions, keyboardActions = keyboardActions, shape = MaterialTheme.shapes.medium, colors = fieldColors(),
)

@Composable
private fun fieldColors(): TextFieldColors {
    val c = MaterialTheme.colorScheme
    return OutlinedTextFieldDefaults.colors(
        unfocusedBorderColor = c.outline, focusedBorderColor = c.primary,
        unfocusedLabelColor = c.onSurfaceVariant, focusedLabelColor = c.primary, unfocusedSupportingTextColor = c.onSurfaceVariant,
    )
}

/** A slider. The unfilled part is `outlineVariant`: visible on every surface, and well apart from the accent. */
@Composable
fun PlaitSlider(value: Float, onValueChange: (Float) -> Unit, modifier: Modifier = Modifier, range: ClosedFloatingPointRange<Float> = 0f..1f,
    enabled: Boolean = true, steps: Int = 0, onValueChangeFinished: (() -> Unit)? = null) {
    val c = MaterialTheme.colorScheme
    Slider(value, onValueChange, modifier, enabled, range, steps, onValueChangeFinished,
        colors = SliderDefaults.colors(thumbColor = c.primary, activeTrackColor = c.primary, inactiveTrackColor = c.outlineVariant))
}

@Composable
fun PlaitCheckbox(checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Checkbox(checked, onCheckedChange, modifier,
        colors = CheckboxDefaults.colors(checkedColor = c.primary, checkmarkColor = c.onPrimary, uncheckedColor = c.onSurfaceVariant))
}

@Composable
fun PlaitRadioButton(selected: Boolean, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    RadioButton(selected, onClick, modifier,
        colors = RadioButtonDefaults.colors(selectedColor = c.primary, unselectedColor = c.onSurfaceVariant))
}

/** How far something is: [progress] 0..1, or null while that is not known. */
@Composable
fun PlaitProgressBar(progress: Float?, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    if (progress != null) LinearProgressIndicator({ progress }, modifier.fillMaxWidth(), c.primary, c.surfaceContainerHighest,
        gapSize = 0.dp, drawStopIndicator = {})
    else LinearProgressIndicator(modifier.fillMaxWidth(), c.primary, c.surfaceContainerHighest)
}

@Composable
fun PlaitSpinner(modifier: Modifier = Modifier, size: Dp = 32.dp) =
    CircularProgressIndicator(modifier.size(size), MaterialTheme.colorScheme.primary, strokeWidth = if (size < 32.dp) 3.dp else 4.dp)

/** A job's state as a ring around [icon]: [progress] 0..1. */
@Composable
fun PlaitProgressRing(progress: Float, @DrawableRes icon: Int, modifier: Modifier = Modifier, size: Dp = 150.dp) {
    val c = MaterialTheme.colorScheme
    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        CircularProgressIndicator({ progress }, Modifier.size(size), c.primary, 8.dp, c.surfaceContainerHighest, StrokeCap.Round)
        TonalTile(icon, size = size * 0.84f, shape = CircleShape)
    }
}

/** For a SnackbarHost: `SnackbarHost(state) { PlaitSnackbar(it) }`. */
@Composable
fun PlaitSnackbar(data: SnackbarData) =
    PlaitSnackbar(data.visuals.message, data.visuals.actionLabel, { data.performAction() })

@Composable
fun PlaitSnackbar(message: String, action: String? = null, onAction: () -> Unit = {}, modifier: Modifier = Modifier) {
    val c = MaterialTheme.colorScheme
    Snackbar(
        modifier, shape = MaterialTheme.shapes.medium, containerColor = c.surfaceContainerHighest, contentColor = c.onSurface,
        action = action?.let { { TextButton(onAction) { Text(it, color = c.primary) } } },
    ) { Text(message, style = MaterialTheme.typography.bodyMedium) }
}

/** A list with nothing in it: what is missing, why, and the one thing to do about it. */
@Composable
fun PlaitEmptyState(@DrawableRes icon: Int, title: String, modifier: Modifier = Modifier, text: String? = null, action: String? = null,
    onAction: () -> Unit = {}) {
    val c = MaterialTheme.colorScheme
    Column(modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        TonalTile(icon, size = 64.dp, shape = RoundedCornerShape(20.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = c.onSurface, textAlign = TextAlign.Center)
        if (text != null) Text(text, style = MaterialTheme.typography.bodyMedium, color = c.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) PlaitFilledButton(onAction, Modifier.heightIn(min = 48.dp)) { Text(action) }
    }
}
