package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * One button in a [ConnectedButtons] row; [icon] is left out where the label says enough. With
 * [choices] the button shows a ▾ and opens them instead of doing [onClick]. With [iconOnly] only
 * [icon] shows, [label] is what TalkBack reads, and the button keeps a fixed width while the others
 * share the rest of the row.
 */
internal class ButtonAction(
    val label: Int,
    val icon: ImageVector? = null,
    val danger: Boolean = false,
    val choices: List<ButtonChoice> = emptyList(),
    val iconOnly: Boolean = false,
    val onClick: () -> Unit = {},
)

/** One entry in the menu of a [ButtonAction] with choices; [arg] fills a %1$s in [label]. */
internal class ButtonChoice(val label: Int, val arg: String? = null, val onClick: () -> Unit)

/**
 * A row of buttons joined into one group (Material 3 Expressive): round outer corners, tight inner
 * ones, and the pressed button turns squarer. [tonal] fills them, otherwise they are outlined;
 * [compact] makes a lower row with smaller text, for actions that should not take much room.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ConnectedButtons(
    actions: List<ButtonAction>,
    tonal: Boolean,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        modifier = modifier.fillMaxWidth(),
    ) {
        actions.forEachIndexed { i, action ->
            val joined = when {
                actions.size == 1 -> null
                i == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                i == actions.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            val shapes = joined?.let { ButtonShapes(it.shape, it.pressedShape) } ?: ButtonDefaults.shapes()
            val width = if (action.iconOnly) Modifier.width(ICON_ONLY_WIDTH) else Modifier.weight(1f)
            val size = width.heightIn(min = minHeight(compact))
            if (action.choices.isNotEmpty()) {
                ChoicesButton(action, shapes, tonal, compact, size)
            } else {
                PartButton(action, shapes, tonal, compact, size, onClick = action.onClick) {
                    ButtonContent(action, compact)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PartButton(
    action: ButtonAction,
    shapes: ButtonShapes,
    tonal: Boolean,
    compact: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    val padding = if (compact) CompactRowPadding else RowPadding
    if (tonal) {
        FilledTonalButton(onClick = onClick, shapes = shapes, contentPadding = padding, modifier = modifier, content = content)
    } else {
        val color = if (action.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
        OutlinedButton(
            onClick = onClick,
            shapes = shapes,
            contentPadding = padding,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = color),
            modifier = modifier,
            content = content,
        )
    }
}

/** A button that opens its [ButtonAction.choices], marked with a ▾ after its label. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChoicesButton(action: ButtonAction, shapes: ButtonShapes, tonal: Boolean, compact: Boolean, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        // The box hands no minimum height down, so the button would fall back to its own, taller one.
        val fill = Modifier.fillMaxWidth().heightIn(min = minHeight(compact))
        PartButton(action, shapes, tonal, compact, fill, onClick = { open = true }) {
            ButtonContent(action, compact)
            Icon(
                Icons.Default.KeyboardArrowDown,
                contentDescription = null,
                modifier = Modifier.padding(start = 2.dp).size(if (compact) 16.dp else 18.dp),
            )
        }
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                action.choices.forEachIndexed { i, choice ->
                    DropdownMenuItem(
                        text = { Text(if (choice.arg == null) stringResource(choice.label) else stringResource(choice.label, choice.arg)) },
                        shape = MenuDefaults.itemShape(i, action.choices.size).shape,
                        onClick = { open = false; choice.onClick() },
                    )
                }
            }
        }
    }
}

@Composable
private fun ButtonContent(action: ButtonAction, compact: Boolean) {
    if (action.iconOnly && action.icon != null) {
        Icon(action.icon, contentDescription = stringResource(action.label), modifier = Modifier.size(if (compact) 18.dp else 20.dp))
        return
    }
    action.icon?.let {
        Icon(it, contentDescription = null, modifier = Modifier.size(if (compact) 16.dp else 18.dp))
        Spacer(Modifier.width(6.dp))
    }
    val style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge
    val label = stringResource(action.label)
    // In dp, so a label can still shrink to fit under the largest system text size.
    val minSize = with(LocalDensity.current) { MIN_LABEL_SIZE.toSp() }
    val measurer = rememberTextMeasurer()
    BoxWithConstraints {
        // With large text on a small phone, "10 Min." would turn into "10 …": first the label shrinks,
        // and where even that is too wide it takes a second line, so "1 Min." never reads like "1 Tag".
        val fitsOnOneLine = remember(label, style, minSize, constraints.maxWidth) {
            !measurer.measure(
                label,
                style.copy(fontSize = minSize),
                maxLines = 1,
                constraints = Constraints(maxWidth = constraints.maxWidth),
            ).hasVisualOverflow
        }
        Text(
            label,
            style = style,
            textAlign = TextAlign.Center,
            maxLines = if (fitsOnOneLine) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            autoSize = TextAutoSize.StepBased(minFontSize = minSize, maxFontSize = style.fontSize),
        )
    }
}

private val MIN_LABEL_SIZE = 11.dp

/** Wide enough to hit with a thumb, narrow enough to leave the labelled buttons their room. */
private val ICON_ONLY_WIDTH = 56.dp

private fun minHeight(compact: Boolean) = if (compact) 32.dp else 40.dp

private val RowPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
private val CompactRowPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
