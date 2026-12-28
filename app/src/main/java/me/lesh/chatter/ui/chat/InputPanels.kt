package me.lesh.chatter.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatModes
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.ui.channels.formatMinutes

internal enum class InputPanel { Menu, RecentlySent, Saved, ChatModes, Scheduled }

/**
 * Which panel lies above the input: the menu or one picked from it, one at a time so the chat keeps
 * its room. The menu's entries still take taps while it shrinks away, so what they do happens only
 * while it is still open.
 */
@Stable
internal class InputPanels(private val scope: CoroutineScope) {
    var open by mutableStateOf<InputPanel?>(null)
        private set
    val menuOpen get() = open == InputPanel.Menu

    /** What the recently sent panel shows, loaded before it opens. */
    var recent by mutableStateOf(emptyList<String>())
        private set

    // Not state: counts the menu's openings, so a list still loading for an earlier one is dropped.
    private var menuOpenings = 0

    /** Opens the menu, or closes whatever is open. */
    fun toggle() {
        if (open != null) {
            open = null
        } else {
            menuOpenings++
            open = InputPanel.Menu
        }
    }

    fun close() {
        open = null
    }

    /** Closes the open panel if it is one of [panels]. */
    fun closeIfOpen(vararg panels: InputPanel) {
        if (open in panels) open = null
    }

    /** Closes the menu and runs [action], if the menu is still open. */
    fun fromMenu(action: () -> Unit) {
        if (!menuOpen) return
        open = null
        action()
    }

    /** Swaps the menu for [panel], if the menu is still open. */
    fun openFromMenu(panel: InputPanel) {
        if (menuOpen) open = panel
    }

    /**
     * Swaps the menu for the recently sent panel once [load] has its list, so the panel unfolds at
     * its final height; unless the menu was closed, or closed and opened again, meanwhile.
     */
    fun openRecentFromMenu(load: suspend () -> List<String>) {
        if (!menuOpen) return
        val opening = menuOpenings
        scope.launch {
            val loaded = load()
            if (menuOpen && menuOpenings == opening) {
                recent = loaded
                open = InputPanel.RecentlySent
            }
        }
    }
}

@Composable
internal fun rememberInputPanels(): InputPanels {
    val scope = rememberCoroutineScope()
    return remember(scope) { InputPanels(scope) }
}

/** What the input's Saved panel offers, newest first; [onEdit] opens where they are kept. */
class SavedTexts(val snippets: List<Snippet>, val messages: List<SavedMessage>, val onEdit: () -> Unit)

/**
 * Opens the [InputMenu], and closes it or the panel picked from it. [waiting] is how many unban
 * requests wait in there, so a mod sees them without opening it.
 */
@Composable
internal fun MenuDots(open: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, waiting: Int = 0) {
    PanelToggle(open, enabled, onClick, modifier) {
        BadgedBox(badge = { if (waiting > 0 && !open) Badge { Text("$waiting") } }) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(if (open) R.string.input_menu_close else R.string.input_menu))
        }
    }
}

/** Where the dots sit across the input, so the menu can grow out of them. Read on a tap, not state. */
internal class MenuAnchor {
    var input: LayoutCoordinates? = null
    var dots: LayoutCoordinates? = null
    var menu: LayoutCoordinates? = null

    /**
     * Whether [position], from the input's top left corner, lies on the dots or on the menu, as far
     * as it has grown: while growing it still lies partly over the input.
     */
    fun onMenuOrDots(position: Offset): Boolean {
        val input = input?.takeIf { it.isAttached } ?: return false
        return listOfNotNull(dots, menu).any { it.isAttached && input.localBoundingBoxOf(it).contains(position) }
    }

    /** The dots' middle from the input's top left corner, in px; unspecified while either is not laid out. */
    fun dotsCenter(): Offset {
        val input = input?.takeIf { it.isAttached } ?: return Offset.Unspecified
        val dots = dots?.takeIf { it.isAttached } ?: return Offset.Unspecified
        return input.localPositionOf(dots, Offset(dots.size.width / 2f, dots.size.height / 2f))
    }
}

/** Marks the text field in a [FromBottomUp]. */
internal const val INPUT_FIELD = "field"

/**
 * A column that gives the [INPUT_FIELD] its height first and then the others from the lowest up, so
 * what opens above the field gets the rest. The field comes before the emote panel below it, which
 * takes a keyboard's height even where there is less.
 */
@Composable
internal fun FromBottomUp(content: @Composable () -> Unit) {
    Layout(content) { measurables, constraints ->
        var taken = 0
        val fieldFirst = measurables.withIndex().reversed().sortedByDescending { it.value.layoutId == INPUT_FIELD }
        val placeables = fieldFirst.map { (place, measurable) ->
            val left = if (constraints.hasBoundedHeight) (constraints.maxHeight - taken).coerceAtLeast(0) else Constraints.Infinity
            val placeable = measurable.measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = left))
            taken += placeable.height
            IndexedValue(place, placeable)
        }.sortedBy { it.index }.map { it.value }
        layout(constraints.constrainWidth(placeables.maxOfOrNull { it.width } ?: 0), constraints.constrainHeight(taken)) {
            var y = 0
            placeables.forEach {
                it.placeRelative(0, y)
                y += it.height
            }
        }
    }
}

/**
 * The menu growing out of the dots and back into them. [dots] is their middle from the input's top
 * left corner, below which the menu ends, so a reply or planned messages between the two are
 * allowed for. Over the chat it takes no room; otherwise it also unfolds, so what is above moves
 * along.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun GrowingFromDots(visible: Boolean, dots: Offset, overChat: Boolean, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        // On top of the reply and the field below it, where it starts out from the dots.
        modifier = Modifier.zIndex(1f).then(if (overChat) Modifier.takingNoHeight() else Modifier),
        enter = fadeIn(motion.defaultEffectsSpec()) +
            if (overChat) EnterTransition.None else expandVertically(motion.defaultSpatialSpec(), clip = false),
        exit = fadeOut(motion.fastEffectsSpec()) +
            if (overChat) ExitTransition.None else shrinkVertically(motion.fastSpatialSpec(), clip = false),
    ) {
        val scale by transition.animateFloat(
            transitionSpec = { if (targetState == EnterExitState.Visible) motion.defaultSpatialSpec() else motion.fastSpatialSpec() },
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        // Scaled here rather than with scaleIn, whose pivot is a share of a size not known before
        // the menu is laid out, while the dots lie a set distance below it.
        Box(
            Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = if (dots.isUnspecified || size.width == 0f || size.height == 0f) TransformOrigin(1f, 1f)
                else TransformOrigin(dots.x / size.width, 1f + dots.y / size.height)
            },
        ) { content() }
    }
}

/**
 * What the input does besides typing, as round buttons; left out when not given. The planned
 * messages are only there while there are any, [scheduled] of them. What does not fit in one row,
 * at least [MENU_ENTRY_MIN_WIDTH] an entry, goes on in the next, and the rows share the entries
 * evenly across the panel's width (see [menuRows]): six on a phone are three and three, not five
 * and a lone one. Above the mod entries they fill as many columns as those have. What only a mod may do ([onChatModes], [onModActivity], [onChatters]) follows below a line, in
 * the same columns.
 */
@Composable
internal fun InputMenu(
    onPickPicture: (() -> Unit)?,
    onTakePhoto: (() -> Unit)?,
    onRecentlySent: (() -> Unit)?,
    onSaved: (() -> Unit)?,
    onChatModes: (() -> Unit)?,
    onSendLater: (() -> Unit)?,
    scheduled: Int,
    onScheduled: () -> Unit,
    modifier: Modifier = Modifier,
    onModActivity: (() -> Unit)? = null,
    onChatters: (() -> Unit)? = null,
    onUnbanRequests: (() -> Unit)? = null,
    unbanRequests: Int = 0,
    onSearch: (() -> Unit)? = null,
    onCutOff: () -> Unit = {},
) {
    val entries = listOfNotNull(
        onPickPicture?.let { MenuItem(R.drawable.ic_image, stringResource(R.string.input_pick_picture), it) },
        onTakePhoto?.let { MenuItem(R.drawable.ic_photo_camera, stringResource(R.string.input_camera), it) },
        onRecentlySent?.let { MenuItem(R.drawable.ic_history, stringResource(R.string.recently_sent), it) },
        onSaved?.let { MenuItem(R.drawable.ic_bookmark_border, stringResource(R.string.saved_title), it) },
        onSendLater?.let { MenuItem(R.drawable.ic_schedule_send, stringResource(R.string.send_later), it) },
        MenuItem(R.drawable.ic_schedule, stringResource(R.string.scheduled_menu, scheduled), onScheduled).takeIf { scheduled > 0 },
        onSearch?.let { MenuItem(R.drawable.ic_search, stringResource(R.string.chat_search_menu), it) },
    )
    val modEntries = listOfNotNull(
        onChatModes?.let { MenuItem(R.drawable.ic_shield, stringResource(R.string.chat_modes), it) },
        onModActivity?.let { MenuItem(R.drawable.ic_gavel, stringResource(R.string.mod_activity_menu), it) },
        onChatters?.let { MenuItem(R.drawable.ic_group, stringResource(R.string.chatters_menu), it) },
        onUnbanRequests?.let { MenuItem(R.drawable.ic_lock_open, stringResource(R.string.unban_requests_menu), it, unbanRequests) },
    )
    InputPanelSurface(title = null, onClose = null, modifier, onCutOff) {
        BoxWithConstraints(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            val fit = (maxWidth / MENU_ENTRY_MIN_WIDTH).toInt().coerceAtLeast(1)
            val modRows = menuRows(modEntries, fit)
            val modWidth = modRows.maxOfOrNull { it.size } ?: 0
            val balanced = menuRows(entries, fit)
            // Above a wider mod row the rows fill its columns first: six under four are four and
            // two, so no column stays empty at the top.
            val rows = if (modWidth > (balanced.maxOfOrNull { it.size } ?: 0)) entries.chunked(modWidth) else balanced
            val perRow = (rows + modRows).maxOfOrNull { it.size } ?: 1
            Column {
                MenuRows(rows, perRow)
                if (rows.isNotEmpty() && modRows.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                }
                MenuRows(modRows, perRow)
            }
        }
    }
}

/** [rows] of entries in [perRow] columns of the same width. */
@Composable
private fun MenuRows(rows: List<List<MenuItem>>, perRow: Int) {
    rows.forEach { row ->
        Row {
            row.forEach { MenuEntry(it.icon, it.label, it.onClick, Modifier.weight(1f), it.count) }
            // Keeps a shorter last row in the columns above it.
            repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/** [count] shows on the entry when above zero. */
private class MenuItem(val icon: Int, val label: String, val onClick: () -> Unit, val count: Int = 0)

/**
 * [entries] in as few rows of at most [fit] as they need, the longer rows first and at most one
 * longer than the others: seven in rows of three are 3, 2 and 2.
 */
internal fun <T> menuRows(entries: List<T>, fit: Int): List<List<T>> {
    if (entries.isEmpty()) return emptyList()
    val rows = (entries.size + fit - 1) / fit
    val shorter = entries.size / rows
    val longer = entries.size % rows
    val result = ArrayList<List<T>>(rows)
    var start = 0
    repeat(rows) { i ->
        val size = if (i < longer) shorter + 1 else shorter
        result += entries.subList(start, start + size)
        start += size
    }
    return result
}

/** Room for "Gespeichert" at the usual font size, and four columns on a 360dp phone. */
private val MENU_ENTRY_MIN_WIDTH = 80.dp

/** One of the menu's round buttons. */
@Composable
private fun MenuEntry(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, count: Int = 0) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Box {
            Box(
                Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
            ) {
                Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            // Outside the circle's clip.
            if (count > 0) Badge(Modifier.align(Alignment.TopEnd)) { Text("$count") }
        }
        Text(
            label,
            // At a large font size "Gespeichert" or "Aktivität" outgrow the entry; hyphenated
            // they break where a reader expects.
            style = MaterialTheme.typography.labelMedium.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph),
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
        )
    }
}

/** Opens and closes a panel above the input; drawn in the accent color while it is open. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PanelToggle(
    open: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = modifier,
        content = icon,
    )
}

/**
 * Slow mode, followers-only, the delay for non-mods and the switches Twitch gives a mod, each one
 * tap away. A wait set by
 * command that Twitch's own list lacks still shows, selected, among the others.
 */
@Composable
internal fun ChatModesPanel(modes: RoomState, onChange: (RoomState) -> Unit, onClose: () -> Unit) {
    InputPanelSurface(R.string.chat_modes, onClose) {
        ModeTitle(R.string.chat_modes_slow)
        ChoiceRow(
            choices = (listOf(0) + ChatModes.SLOW_SECONDS + modes.slow).distinct().sorted(),
            selected = modes.slow,
            label = { if (it == 0) stringResource(R.string.chat_modes_off) else "${it}s" },
            onSelect = { onChange(modes.copy(slow = it)) },
        )
        ModeTitle(R.string.chat_modes_followers)
        ChoiceRow(
            choices = (listOf(-1) + ChatModes.FOLLOW_MINUTES + modes.followersOnly).distinct().sorted(),
            selected = modes.followersOnly,
            label = {
                when (it) {
                    -1 -> stringResource(R.string.chat_modes_off)
                    0 -> stringResource(R.string.chat_modes_any_follower)
                    else -> formatMinutes(it)
                }
            },
            onSelect = { onChange(modes.copy(followersOnly = it)) },
        )
        ModeTitle(R.string.chat_modes_non_mod_delay)
        ChoiceRow(
            choices = (listOf(0) + ChatModes.NON_MOD_DELAY_SECONDS + modes.nonModDelay).distinct().sorted(),
            selected = modes.nonModDelay,
            label = { if (it == 0) stringResource(R.string.chat_modes_off) else "${it}s" },
            onSelect = { onChange(modes.copy(nonModDelay = it)) },
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp)
                .padding(top = 4.dp, bottom = 4.dp),
        ) {
            ModeChip(R.string.chat_modes_subs, modes.subsOnly) { onChange(modes.copy(subsOnly = it)) }
            ModeChip(R.string.mode_emotes, modes.emoteOnly) { onChange(modes.copy(emoteOnly = it)) }
            ModeChip(R.string.chat_modes_unique, modes.uniqueChat) { onChange(modes.copy(uniqueChat = it)) }
        }
    }
}

@Composable
internal fun UnfoldingPanel(open: Boolean, panel: @Composable () -> Unit) {
    AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) { panel() }
}

/**
 * A panel above the input with, if given, a [title]. With [onClose] it has a handle: dragged down
 * it follows the finger and closes once pulled far or flung; a short pull springs back. What does not
 * fit in the height it gets scrolls, and [onCutOff] is told.
 */
@Composable
private fun InputPanelSurface(
    title: Int?,
    onClose: (() -> Unit)?,
    // After the margin, so it sees the panel as far as it takes touches.
    modifier: Modifier = Modifier,
    onCutOff: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    var pulled by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val closeAfter = with(density) { 64.dp.toPx() }
    val closeFaster = with(density) { 800.dp.toPx() }
    // Without onClose the drag is still taken, only to go nowhere: in the conversation's sheet it
    // would pull the whole sheet down.
    val drag = rememberDraggableState { delta -> if (onClose != null) pulled = (pulled + delta).coerceAtLeast(0f) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .then(modifier)
            // Pulled down it sinks into its own edge instead of sliding under the input.
            .clipToBounds()
            // Before the layer, so the drag is measured where the finger is and not where the panel went.
            .draggable(
                state = drag,
                orientation = Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (pulled > closeAfter || velocity > closeFaster) onClose?.invoke()
                    // Through the drag state, so touching it again stops the spring at once.
                    else drag.drag {
                        var last = pulled
                        animate(pulled, 0f) { value, _ -> dragBy(value - last); last = value }
                    }
                },
            )
            .graphicsLayer {
                translationY = pulled
                alpha = 1f - (pulled / (closeAfter * 2)).coerceAtMost(0.6f)
            },
    ) {
        Column(Modifier.padding(bottom = 4.dp)) {
            if (onClose != null) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        .align(Alignment.CenterHorizontally),
                )
            }
            if (title != null) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            } else {
                Spacer(Modifier.height(if (onClose != null) 4.dp else 8.dp))
            }
            val scroll = rememberScrollState()
            // Not measured yet, the scroll has the highest number there is.
            val cutOff = scroll.maxValue in 1..<Int.MAX_VALUE
            val currentOnCutOff by rememberUpdatedState(onCutOff)
            LaunchedEffect(cutOff) { if (cutOff) currentOnCutOff() }
            Column(
                Modifier
                    .fillMaxWidth()
                    // Scrolling needs a limit, and the preview in the settings gives none.
                    .heightIn(max = PANEL_MAX_HEIGHT)
                    .nestedScroll(KeepsLeftoverScroll)
                    // While everything fits, a drag stays the panel's.
                    .verticalScroll(scroll, enabled = cutOff),
                content = content,
            )
        }
    }
}

/** Higher than any panel gets, even at the largest font. */
private val PANEL_MAX_HEIGHT = 1000.dp

/** In the conversation's sheet, scrolling on past the panel's end would pull the sheet down. */
private object KeepsLeftoverScroll : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) = available
    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = available
}

@Composable
private fun ModeTitle(res: Int) {
    Text(
        stringResource(res),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
    )
}

/** One of several values as chips side by side, which scroll when they do not fit. */
@Composable
private fun ChoiceRow(choices: List<Int>, selected: Int, label: @Composable (Int) -> String, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(choices, key = { it }) { choice ->
            FilterChip(
                selected = choice == selected,
                onClick = { if (choice != selected) onSelect(choice) },
                label = { Text(label(choice)) },
            )
        }
    }
}

@Composable
private fun ModeChip(label: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = on,
        onClick = { onChange(!on) },
        label = { Text(stringResource(label)) },
        leadingIcon = if (on) {
            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else null,
    )
}

/**
 * The messages planned in the channel the input sends to, then those [leftBehind] by removed channels
 * with their channel's name, to take one back or drop it.
 */
@Composable
internal fun ScheduledPanel(
    messages: List<ScheduledMessage>,
    leftBehind: List<ScheduledMessage>,
    nameOf: (channel: String) -> String,
    canTakeBack: Boolean,
    onTakeBack: (ScheduledMessage) -> Unit,
    onDrop: (ScheduledMessage) -> Unit,
    onClose: () -> Unit,
) {
    InputPanelSurface(R.string.scheduled_title, onClose) {
        // Four and a half at most: the cut one shows there are more to scroll to.
        Column(Modifier.heightIn(max = 216.dp).verticalScroll(rememberScrollState())) {
            messages.forEach { message ->
                ScheduledBar(message, canTakeBack, onTakeBack = { onTakeBack(message) }, onDrop = { onDrop(message) })
            }
            leftBehind.forEach { message ->
                ScheduledBar(message, canTakeBack, onTakeBack = { onTakeBack(message) }, onDrop = { onDrop(message) }, removedChannel = nameOf(message.channel))
            }
        }
    }
}

/** The user's last messages, one line each, to send one of them again. */
@Composable
internal fun RecentlySentPanel(texts: List<String>, onPick: (String) -> Unit, onClose: () -> Unit) {
    InputPanelSurface(R.string.recently_sent, onClose) {
        if (texts.isEmpty()) {
            Text(
                stringResource(R.string.recently_sent_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        texts.forEach { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(text) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * The user's snippets, then the messages they saved, one line each, to put one into the input.
 * Four and a half lines show at most: the cut one shows there are more to scroll to.
 */
@Composable
internal fun SavedPanel(saved: SavedTexts, onPick: (String) -> Unit, onEdit: () -> Unit, onClose: () -> Unit) {
    InputPanelSurface(R.string.saved_title, onClose) {
        if (saved.snippets.isEmpty() && saved.messages.isEmpty()) {
            Text(
                stringResource(R.string.saved_panel_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        // Lazy: up to 600 lines would all be laid out on every opening.
        LazyColumn(Modifier.heightIn(max = 180.dp)) {
            items(saved.snippets, key = { "s-" + it.id }) { snippet -> PanelLine(AnnotatedString(snippet.text)) { onPick(snippet.text) } }
            items(saved.messages, key = { "m-" + it.id }) { message ->
                val line = remember(message) {
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(message.displayName) }
                        append(": ")
                        append(message.text)
                    }
                }
                PanelLine(line) { onPick(message.typed) }
            }
        }
        TextButton(onClick = onEdit, modifier = Modifier.align(Alignment.End).padding(end = 8.dp)) {
            Text(stringResource(R.string.saved_panel_edit))
        }
    }
}

@Composable
private fun PanelLine(text: AnnotatedString, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}
