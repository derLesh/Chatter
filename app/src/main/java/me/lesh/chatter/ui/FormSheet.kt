package me.lesh.chatter.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.lesh.chatter.R

/**
 * A bottom sheet for one short task: a title, an optional line about it, the items of [content],
 * and [cancelLabel] and [confirmLabel] fixed at the bottom, in reach of the thumb and above the keyboard.
 * The rest scrolls, so the buttons stay in view in landscape or with large text. Where the keyboard
 * leaves too little height for that, they stand beside the rest.
 *
 * Every way out slides the sheet down before [onDismiss], and the chosen action runs only after
 * that: logging out the last account would otherwise take the screen away mid-slide.
 * [focusOnOpen] takes the focus and the keyboard once the sheet is open. [content] gets `finish`,
 * which slides the sheet away and then runs its action, like the confirm button does.
 * [titleAction] sits right of the title, such as a button that deletes what the sheet edits.
 * [onCancel] runs, after [onDismiss], when the sheet closes without an action: Cancel, back, a tap
 * or swipe outside it, or because it makes way for a chat asked for from outside. Only then what was
 * typed into [draft] is kept.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormSheet(
    title: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
    destructive: Boolean = false,
    cancelLabel: String = stringResource(R.string.cancel),
    text: String? = null,
    focusOnOpen: FocusRequester? = null,
    onCancel: () -> Unit = {},
    draft: FormDraft? = null,
    titleAction: (@Composable (finish: (() -> Unit) -> Unit) -> Unit)? = null,
    content: LazyListScope.(finish: (() -> Unit) -> Unit) -> Unit = {},
) {
    KeepAppWhileOpen()
    // Full height right away: a half-open sheet would put the buttons under the keyboard.
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // Held from the tap until the sheet is gone; a second tap would add the channel or the word twice.
    var pendingAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    // Back, a tap outside or on the handle can take over the slide and end it through
    // onDismissRequest, so the action runs on whichever dismissal comes, and only once.
    val dismissed: () -> Unit = {
        val action = pendingAction ?: onCancel
        pendingAction = null
        draft?.forget()
        onDismiss()
        action()
    }
    MakesWay {
        // Already closing for an action, which still has to run.
        if (pendingAction == null) {
            onDismiss()
            onCancel()
        }
    }

    ModalBottomSheet(
        onDismissRequest = dismissed,
        sheetState = sheetState,
        // Dragged back up, the sheet would stay open with its buttons waiting for the close.
        sheetGesturesEnabled = pendingAction == null,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        dragHandle = { if (lowAboveKeyboard()) LowDragHandle() else BottomSheetDefaults.DragHandle() },
    ) {
        // Read inside the sheet's window; outside they would be the screen's.
        val keyboard = LocalSoftwareKeyboardController.current
        val focus = LocalFocusManager.current
        val close = { action: () -> Unit ->
            if (pendingAction == null) {
                pendingAction = action
                focus.clearFocus()
                keyboard?.hide()
                scope.launch { sheetState.hide() }.invokeOnCompletion { cause ->
                    // Cancelled means Material took over the slide and dismisses the sheet itself.
                    if (cause == null) {
                        if (sheetState.isVisible) pendingAction = null else dismissed()
                    }
                }
            }
        }
        // Swiped down, the keyboard would outlive the sheet and the screen behind would jump.
        LaunchedEffect(sheetState) {
            snapshotFlow { sheetState.targetValue == SheetValue.Hidden }
                .filter { it }
                .collect {
                    focus.clearFocus()
                    keyboard?.hide()
                }
        }
        // Asked before the sheet's window has the focus, the field takes it but the keyboard stays shut.
        if (focusOnOpen != null) {
            LaunchedEffect(Unit) {
                snapshotFlow { sheetState.currentValue == SheetValue.Expanded }.first { it }
                focusOnOpen.requestFocus()
                keyboard?.show()
            }
        }
        val low = lowAboveKeyboard()
        // Beside the content a long label wraps.
        val labelAlign = TextAlign.Center.takeIf { low }
        val cancelButton: @Composable (Modifier) -> Unit = { modifier ->
            SheetCancelButton(cancelLabel, { close(onCancel) }, modifier, labelAlign)
        }
        val confirmButton: @Composable (Modifier) -> Unit = { modifier ->
            SheetConfirmButton(confirmLabel, { close(onConfirm) }, modifier, confirmEnabled, destructive, labelAlign)
        }
        Row(Modifier.padding(bottom = if (low) 8.dp else 24.dp)) {
            // The list keeps its place in here either way, so the field in it keeps the focus.
            Column(Modifier.weight(1f)) {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    modifier = Modifier.weight(1f, fill = false),
                ) {
                    item(key = OwnRow.Title) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                title,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                            titleAction?.invoke(close)
                        }
                    }
                    text?.let { item(key = OwnRow.Text) { SheetText(it) } }
                    content(close)
                }
                if (!low) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 24.dp),
                    ) {
                        cancelButton(Modifier.weight(1f))
                        confirmButton(Modifier.weight(1f))
                    }
                }
            }
            if (low) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .padding(end = 20.dp)
                        .widthIn(max = 200.dp)
                        .width(IntrinsicSize.Max),
                ) {
                    confirmButton(Modifier.fillMaxWidth())
                    cancelButton(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/**
 * Whether the keyboard leaves the sheet so little height, as on a phone held sideways, that buttons
 * below the content would leave no room for the field being typed in.
 */
@Composable
private fun lowAboveKeyboard(): Boolean {
    val window = LocalWindowInfo.current
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val low by remember(window, keyboard, density) {
        derivedStateOf { window.containerSize.height - keyboard.getBottom(density) < with(density) { LOW_SHEET.roundToPx() } }
    }
    return low
}

private val LOW_SHEET = 300.dp

@Composable
private fun LowDragHandle() {
    Box(
        Modifier
            .padding(vertical = 8.dp)
            .size(width = 32.dp, height = 4.dp)
            .background(MaterialTheme.colorScheme.onSurfaceVariant, CircleShape),
    )
}

@Composable
internal fun SheetCancelButton(label: String, onClick: () -> Unit, modifier: Modifier, labelAlign: TextAlign? = null) {
    OutlinedButton(
        onClick = onClick,
        // The default outline nearly vanishes on the sheet's surface.
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = modifier.heightIn(min = 48.dp),
    ) { Text(label, textAlign = labelAlign) }
}

@Composable
internal fun SheetConfirmButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    enabled: Boolean = true,
    destructive: Boolean = false,
    labelAlign: TextAlign? = null,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        // Disabled, the default grey on grey hardly reads as a button with a label.
        colors = ButtonDefaults.buttonColors(
            containerColor = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
            contentColor = if (destructive) MaterialTheme.colorScheme.onError else MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = modifier.heightIn(min = 48.dp),
    ) { Text(label, textAlign = labelAlign) }
}

/** The field of a [FormSheet] that looks up someone by name. */
internal fun LazyListScope.nameField(label: Int, name: String, onName: (String) -> Unit, focus: FocusRequester, onDone: () -> Unit) {
    item(key = "field") {
        OutlinedTextField(
            value = name,
            onValueChange = onName,
            singleLine = true,
            label = { Text(stringResource(label)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).focusRequester(focus),
        )
    }
}

/** Why there is nobody under the [nameField]. */
internal fun LazyListScope.noneFound(text: Int) {
    item(key = "none") {
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
        )
    }
}

/** A paragraph in a [FormSheet] below its title, such as what a confirmation is about. */
@Composable
fun SheetText(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = color,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/**
 * Keys of the sheet's own rows. A string key such as "title" would crash the sheet as soon as
 * [FormSheet]'s content picks the same one; no content can make an item of this private type.
 * An enum, because a lazy list key has to fit into a Bundle. Its hash is another one in every
 * process, so nothing in these rows can be saved; see [SavedPlace].
 */
private enum class OwnRow { Title, Text }
