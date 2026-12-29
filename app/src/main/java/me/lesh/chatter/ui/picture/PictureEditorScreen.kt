package me.lesh.chatter.ui.picture

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import me.lesh.chatter.R
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.PictureSender
import me.lesh.chatter.ui.ShowNotices
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.theme.SystemBarIcons
import me.lesh.chatter.upload.OpenPicture

/** The editor over the send screen; what goes wrong while saving shows in a pill, as it does there. */
@Composable
internal fun PictureEditorHost(editing: PictureEditing, session: PictureEditing.Session, sender: PictureSender) {
    val messages = remember { SnackbarHostState() }
    ShowNotices(sender, messages)
    // Black in the light theme too, whose dark icons would vanish on it.
    SystemBarIcons(light = false)
    Box(Modifier.fillMaxSize()) {
        PictureEditorScreen(session.editor, session.open, editing.isSaving, onDone = editing::save, onDiscard = editing::discard)
        MessagePillHost(messages, Modifier.align(Alignment.TopCenter).windowInsetsPadding(editorInsets()).padding(top = TOP_BAR))
    }
}

/**
 * The picture as large as fits between the two bars, a finger on it doing what the tool below says
 * and two fingers zooming in. The colors slide along the right edge, as in other messengers.
 */
@Composable
internal fun PictureEditorScreen(editor: PictureEditor, open: OpenPicture, saving: Boolean, onDone: () -> Unit, onDiscard: () -> Unit) {
    val density = LocalDensity.current
    val insets = editorInsets()
    val direction = LocalLayoutDirection.current
    var screen by remember { mutableStateOf(Size.Zero) }
    val zoom = remember(editor) { EditorZoom() }
    val painter = remember(open) { open.marks() }
    // While a finger draws, the controls make way for what is under them.
    var touching by remember { mutableStateOf(false) }
    // Not saved: once Android ended the app the picture is gone, and the next one was never asked about.
    var askingToDiscard by retain { mutableStateOf(false) }

    // On its side a phone has no height to spare: the options then sit beside the tools.
    val flat = with(density) { screen.height < FLAT_BELOW.toPx() && screen.width >= FLAT_FROM.toPx() }
    val bottomBars = if (flat) TOOL_BAR else TOOL_BAR + TOOL_OPTIONS
    val viewport = with(density) {
        val room = if (editor.tool == EditTool.Crop) CROP_MARGIN.toPx() else 0f
        Rect(
            left = insets.getLeft(density, direction) + room,
            top = insets.getTop(density) + TOP_BAR.toPx() + room,
            right = screen.width - insets.getRight(density, direction) - room,
            bottom = screen.height - insets.getBottom(density) - bottomBars.toPx() - room,
        )
    }
    // Cropping shows the whole picture, or what was cut off could not be brought back.
    val crop = editor.edit.crop.takeIf { editor.tool != EditTool.Crop }
    val view = PictureView(editor.size, editor.edit.quarterTurns, crop, viewport, zoom.zoom, zoom.pan)
    val newTextSize = with(density) { TYPED_SIZE.toPx() }
    val finishTyping = {
        editor.finishTyping(TextPlace(view.middle(), newTextSize / view.scale, minOf(viewport.width, view.frame.width) * TEXT_WIDTH / view.scale))
    }
    val leave = {
        when {
            saving -> Unit
            editor.typing != null -> finishTyping()
            editor.isChanged -> askingToDiscard = true
            else -> onDiscard()
        }
    }
    BackHandler(onBack = leave)
    val undo = {
        val before = editor.edit
        editor.undo()
        // Zoomed into the crop, the whole picture could end up off the screen.
        if (editor.edit.crop != before.crop || editor.edit.quarterTurns != before.quarterTurns) zoom.reset()
    }

    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { screen = it.toSize() }) {
        EditorCanvas(
            editor = editor,
            open = open,
            painter = painter,
            zoom = zoom,
            view = view,
            viewport = viewport,
            enabled = !saving && editor.typing == null,
            onTouch = { touching = it },
        )
        val typing = editor.typing
        if (typing != null) {
            TypedText(typing, onChange = { editor.typing = typing.copy(value = it) }, onDone = finishTyping)
        }
        val shown by animateFloatAsState(if (touching) 0f else 1f, label = "controls")
        // Zoomed in, the picture lies under the controls, and they have to read on a light one too.
        if (zoom.zoom > 1f) {
            Box(
                Modifier.fillMaxSize().graphicsLayer { alpha = shown }.background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.7f),
                        0.18f to Color.Transparent,
                        0.7f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.8f),
                    ),
                ),
            )
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shown }.windowInsetsPadding(insets)) {
            TopBar(
                editor,
                saving,
                onClose = leave,
                onUndo = undo,
                onDone = if (typing != null) finishTyping else onDone,
                modifier = Modifier.align(Alignment.TopCenter),
            )
            if (editor.tool == EditTool.Draw || editor.tool == EditTool.Text) {
                ColorSlider(
                    at = editor.colorAt,
                    onPick = editor::pickColor,
                    onPicked = editor::keep,
                    modifier = Modifier
                        .align(Alignment.CenterEnd)
                        // Out from under the keyboard, and centered between the bars.
                        .imePadding()
                        .padding(top = TOP_BAR, bottom = if (typing != null) 8.dp else bottomBars)
                        .heightIn(max = SLIDER_HEIGHT),
                )
            }
            if (typing == null) {
                val options = @Composable { ToolOptions(editor, enabled = !saving, onTurn = { zoom.reset(); editor.turn() }) }
                val tools = @Composable { modifier: Modifier ->
                    ToolBar(editor.tool, enabled = !saving, modifier) {
                        // The crop frame needs the whole picture in view, and a new crop another size.
                        if (it == EditTool.Crop || editor.tool == EditTool.Crop) zoom.reset()
                        editor.pick(it)
                    }
                }
                val atBottom = Modifier.align(Alignment.BottomCenter).padding(8.dp)
                if (flat) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = atBottom) {
                        // Measured after the options, which take what they need first.
                        tools(Modifier.weight(1f, fill = false).widthIn(max = 400.dp))
                        options()
                    }
                } else {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = atBottom.widthIn(max = 600.dp).fillMaxWidth(),
                    ) {
                        options()
                        tools(Modifier)
                    }
                }
            }
        }
    }
    if (askingToDiscard) {
        FormSheet(
            title = stringResource(R.string.picture_edit_discard),
            confirmLabel = stringResource(R.string.picture_edit_discard_confirm),
            cancelLabel = stringResource(R.string.picture_edit_discard_cancel),
            destructive = true,
            onConfirm = onDiscard,
            onDismiss = { askingToDiscard = false },
        )
    }
}

@Composable
private fun editorInsets() = WindowInsets.systemBars.union(WindowInsets.displayCutout)

@Composable
private fun TopBar(editor: PictureEditor, saving: Boolean, onClose: () -> Unit, onUndo: () -> Unit, onDone: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.fillMaxWidth().height(TOP_BAR).padding(start = 4.dp, end = 12.dp),
    ) {
        // While typing, Done is the way on, and what was typed can be undone after it.
        if (editor.typing == null) {
            IconButton(onClick = onClose, enabled = !saving) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.picture_close), tint = Color.White)
            }
        }
        Spacer(Modifier.weight(1f))
        if (editor.typing == null) {
            val canUndo = editor.canUndo && !saving
            IconButton(onClick = onUndo, enabled = canUndo) {
                Icon(
                    painterResource(R.drawable.ic_undo),
                    contentDescription = stringResource(R.string.undo),
                    tint = Color.White.copy(alpha = if (canUndo) 1f else 0.4f),
                )
            }
        }
        // Tapped again while saving, it does nothing; turned off, it would be hard to see on black.
        Button(onClick = onDone) {
            if (saving) {
                CircularProgressIndicator(Modifier.size(18.dp), color = MaterialTheme.colorScheme.onPrimary, strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(R.string.picture_edit_done))
        }
    }
}

/** What the tool in hand can be set to. */
@Composable
private fun ToolOptions(editor: PictureEditor, enabled: Boolean, onTurn: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.height(48.dp).horizontalScroll(rememberScrollState()),
    ) {
        when (editor.tool) {
            EditTool.Crop -> {
                OptionButton(R.string.picture_edit_rotate, enabled, onTurn) {
                    Icon(painterResource(R.drawable.ic_rotate_right), contentDescription = null, modifier = Modifier.size(18.dp))
                }
                if (editor.edit.crop != null) OptionButton(R.string.picture_edit_crop_reset, enabled, editor::resetCrop)
            }
            EditTool.Draw -> Brushes(editor.brush, editor.color) { editor.brush = it }
            EditTool.Pixelate -> Brushes(editor.pixelBrush, Color.White) { editor.pixelBrush = it }
            EditTool.Text -> {
                OptionButton(R.string.picture_edit_text_add, enabled, editor::typeNew) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                }
                if (editor.selectedText != null) {
                    FilledTonalIconButton(onClick = editor::typeSelected, enabled = enabled) {
                        Icon(Icons.Default.Edit, contentDescription = stringResource(R.string.picture_edit_text_change))
                    }
                    FilledTonalIconButton(onClick = editor::deleteSelectedText, enabled = enabled) {
                        Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.picture_edit_text_delete))
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionButton(label: Int, enabled: Boolean, onClick: () -> Unit, icon: (@Composable () -> Unit)? = null) {
    FilledTonalButton(onClick = onClick, enabled = enabled) {
        icon?.let {
            it()
            Spacer(Modifier.width(8.dp))
        }
        Text(stringResource(label))
    }
}

/** The brushes as dots as wide as what they draw. */
@Composable
private fun Brushes(selected: BrushSize, color: Color, onPick: (BrushSize) -> Unit) {
    BrushSize.entries.forEach { size ->
        val label = stringResource(
            when (size) {
                BrushSize.Thin -> R.string.picture_edit_brush_thin
                BrushSize.Medium -> R.string.picture_edit_brush_medium
                BrushSize.Thick -> R.string.picture_edit_brush_thick
            },
        )
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(48.dp)
                .clip(CircleShape)
                .selectable(selected == size, role = Role.RadioButton, onClick = { onPick(size) })
                .semantics { contentDescription = label },
        ) {
            if (selected == size) Box(Modifier.size(40.dp).border(2.dp, Color.White, CircleShape))
            // The rim keeps a black dot visible on the black around the picture.
            Box(Modifier.size(size.width).background(color, CircleShape).border(1.dp, Color.White.copy(alpha = 0.6f), CircleShape))
        }
    }
}

@Composable
private fun ToolBar(selected: EditTool, enabled: Boolean, modifier: Modifier = Modifier, onPick: (EditTool) -> Unit) {
    Surface(
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            EditTool.entries.forEach { tool ->
                val (icon, label) = when (tool) {
                    EditTool.Crop -> R.drawable.ic_crop to R.string.picture_edit_crop
                    EditTool.Draw -> R.drawable.ic_brush to R.string.picture_edit_draw
                    EditTool.Pixelate -> R.drawable.ic_pixelate to R.string.picture_edit_pixelate
                    EditTool.Text -> R.drawable.ic_title to R.string.picture_edit_text
                }
                val isSelected = tool == selected
                Surface(
                    selected = isSelected,
                    onClick = { onPick(tool) },
                    enabled = enabled,
                    shape = RoundedCornerShape(24.dp),
                    color = if (isSelected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                    contentColor = if (isSelected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 8.dp, horizontal = 2.dp)) {
                        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
                        Text(stringResource(label), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Every color in one strip: touching it picks, sliding along it changes the color on the way. */
@Composable
private fun ColorSlider(at: Float, onPick: (Float) -> Unit, onPicked: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.picture_edit_color)
    Box(
        modifier
            .width(48.dp)
            .fillMaxSize()
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(at, 0f..1f)
                setProgress {
                    onPick(it)
                    onPicked()
                    true
                }
            }
            .pointerInput(onPick, onPicked) {
                awaitEachGesture {
                    val inset = SLIDER_THUMB.toPx() / 2
                    fun pickAt(y: Float) = onPick((y - inset) / (size.height - 2 * inset).coerceAtLeast(1f))
                    val down = awaitFirstDown()
                    pickAt(down.position.y)
                    do {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        pickAt(change.position.y)
                        change.consume()
                    } while (change.pressed)
                    onPicked()
                }
            },
    ) {
        Box(
            Modifier
                .align(Alignment.Center)
                .padding(vertical = SLIDER_THUMB / 2)
                .width(12.dp)
                .fillMaxSize()
                .clip(CircleShape)
                .background(Brush.verticalGradient(SLIDER_COLORS))
                .border(1.dp, Color.White, CircleShape),
        )
        Box(
            Modifier
                .align { thumb, space, _ ->
                    IntOffset((space.width - thumb.width) / 2, ((space.height - thumb.height) * at).toInt())
                }
                .size(SLIDER_THUMB)
                .background(sliderColor(at), CircleShape)
                .border(3.dp, Color.White, CircleShape),
        )
    }
}

/** The text being typed, over the darkened picture; a tap beside it is Done. */
@Composable
private fun TypedText(draft: TextDraft, onChange: (TextFieldValue) -> Unit, onDone: () -> Unit) {
    val focus = remember { FocusRequester() }
    val label = stringResource(R.string.picture_edit_text)
    LaunchedEffect(Unit) { focus.requestFocus() }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.6f))
            .pointerInput(onDone) { detectTapGestures { onDone() } }
            .windowInsetsPadding(editorInsets())
            .imePadding()
            // Clear of the bar at the top and the colors at the side.
            .padding(top = TOP_BAR, start = 56.dp, end = 56.dp),
    ) {
        BasicTextField(
            value = draft.value,
            onValueChange = onChange,
            textStyle = TextStyle(color = draft.color, fontSize = TYPED_SIZE, lineHeight = 38.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center),
            cursorBrush = SolidColor(Color.White),
            modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = label },
        )
    }
}

private val TOP_BAR = 64.dp

private val TOOL_BAR = 88.dp
private val TOOL_OPTIONS = 56.dp
private val FLAT_BELOW = 480.dp

/** The width that takes. */
private val FLAT_FROM = 560.dp

/** Around the crop frame, so its handles can be reached without setting off the back gesture. */
private val CROP_MARGIN = 28.dp
private val SLIDER_HEIGHT = 280.dp
private val SLIDER_THUMB = 28.dp
private val TYPED_SIZE = 32.sp

/** The share of the picture's width a new text may fill before it wraps. */
private const val TEXT_WIDTH = 0.85f
