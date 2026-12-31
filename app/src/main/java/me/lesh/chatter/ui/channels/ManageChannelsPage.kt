package me.lesh.chatter.ui.channels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import coil3.ImageLoader
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.channels.displayName
import me.lesh.chatter.settings.ChannelOrder
import kotlin.math.roundToInt

/** Fixed row height, to turn a drag distance into a number of positions. */
private val ROW_HEIGHT = 64.dp

/**
 * Manages the channel list: reorder by dragging, rename, remove, add. Combined chats are in the
 * same list and can be moved, edited and removed. The list always shows the user's own order,
 * whatever [order] the chat sorts by.
 */
@Composable
fun ManageChannelsPage(
    pages: List<String>,
    order: ChannelOrder,
    groups: Map<String, ChannelGroup>,
    info: Map<String, ChannelInfo>,
    muted: Set<String>,
    hiddenUnread: Set<String>,
    imageLoader: ImageLoader,
    onMove: (String, Int) -> Unit,
    onNotify: (String, Boolean) -> Unit,
    onNotificationSettings: (String) -> Unit,
    onUnreadVisible: (String, Boolean) -> Unit,
    onRename: (String) -> Unit,
    onRemove: (String) -> Unit,
    onAdd: () -> Unit,
    onCombine: () -> Unit,
    onEditGroup: (String) -> Unit,
) {
    // Combined chats whose channels are not loaded yet are left out instead of shown empty.
    val channels = pages.filter { !ChannelGroup.isKey(it) || it in groups }
    val ownOrderBreaksTies = order != ChannelOrder.Own && order != ChannelOrder.Alphabetical
    val density = LocalDensity.current
    val rowHeightPx = with(density) { ROW_HEIGHT.toPx() }
    var dragging by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    // Moves count positions in the stored list, where a hidden combined chat still takes a place;
    // converting here keeps a drag landing where the rows showed.
    val move = { page: String, moved: Int ->
        val to = channels[(channels.indexOf(page) + moved).coerceIn(0, channels.lastIndex)]
        onMove(page, pages.indexOf(to) - pages.indexOf(page))
    }
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    val dragHandle = { page: String ->
        Modifier.pointerInput(page, channels) {
            detectDragGestures(
                onDragStart = { dragging = page; dragOffset = 0f },
                onDragEnd = {
                    val moved = (dragOffset / rowHeightPx).roundToInt()
                    if (moved != 0) move(page, moved)
                    dragging = null
                    dragOffset = 0f
                },
                onDragCancel = { dragging = null; dragOffset = 0f },
                onDrag = { change, amount ->
                    change.consume()
                    dragOffset += amount.y
                },
            )
        }.semantics {
            val index = channels.indexOf(page)
            customActions = buildList {
                if (index > 0) add(CustomAccessibilityAction(moveUp) { move(page, -1); true })
                if (index < channels.lastIndex) add(CustomAccessibilityAction(moveDown) { move(page, 1); true })
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (channels.isNotEmpty()) {
            Text(
                stringResource(if (order == ChannelOrder.Own) R.string.live_channels_in_list else R.string.channels_own_order),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 16.dp, bottom = if (ownOrderBreaksTies) 2.dp else 6.dp),
            )
            if (ownOrderBreaksTies) Text(
                stringResource(R.string.channels_own_order_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 6.dp),
            )
        }
        channels.forEachIndexed { index, login ->
            // A row keeps the focus of a screen reader when it moves.
            key(login) {
                val held = dragging == login
                // While a row is held, the others slide aside to show where it would land.
                val shift = if (dragging == null || held) 0f else {
                    val from = channels.indexOf(dragging)
                    val to = (from + (dragOffset / rowHeightPx).roundToInt()).coerceIn(0, channels.lastIndex)
                    when {
                        index in (from + 1)..to -> -rowHeightPx
                        index in to..<from -> rowHeightPx
                        else -> 0f
                    }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shape = tileShape(index, channels.size),
                    shadowElevation = if (held) 8.dp else 0.dp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(ROW_HEIGHT)
                        .zIndex(if (held) 1f else 0f)
                        .graphicsLayer { translationY = if (held) dragOffset else shift },
                ) {
                    val group = groups[login]
                    if (group != null) GroupRow(
                        group = group,
                        info = info,
                        imageLoader = imageLoader,
                        onEdit = { onEditGroup(login) },
                        onRemove = { onRemove(login) },
                        dragHandle = dragHandle(login),
                    ) else ChannelRow(
                        login = login,
                        info = info[login],
                        notify = login !in muted,
                        inTitleBar = login !in hiddenUnread,
                        imageLoader = imageLoader,
                        onNotify = { onNotify(login, it) },
                        onNotificationSettings = { onNotificationSettings(login) },
                        onUnreadVisible = { onUnreadVisible(login, it) },
                        onRename = { onRename(login) },
                        onRemove = { onRemove(login) },
                        dragHandle = dragHandle(login),
                    )
                }
            }
        }
    }
    Button(onClick = onAdd, modifier = Modifier.fillMaxWidth()) {
        Icon(Icons.Default.Add, contentDescription = null)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.add_channel))
    }
    if (pages.count { !ChannelGroup.isKey(it) } >= 2) {
        OutlinedButton(onClick = onCombine, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_combine_chats), contentDescription = null)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.combine_channels))
        }
    }
}

/** A combined chat row: its channels' pictures and names, and a menu. */
@Composable
// The modifier is for the drag handle, not the row.
@Suppress("ModifierParameter")
private fun GroupRow(
    group: ChannelGroup,
    info: Map<String, ChannelInfo>,
    imageLoader: ImageLoader,
    onEdit: () -> Unit,
    onRemove: () -> Unit,
    dragHandle: Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
    ) {
        Icon(
            Icons.Default.Menu,
            contentDescription = stringResource(R.string.reorder_channel_named, group.displayName(info)),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = dragHandle.padding(horizontal = 12.dp),
        )
        GroupAvatar(group.channels, info, imageLoader, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                group.displayName(info),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // With a custom name, the channels are listed below it.
            if (group.name.isNotBlank()) {
                Text(
                    group.channels.joinToString(" \u00B7 ") { info[it]?.displayName ?: it },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        var menu by remember { mutableStateOf(false) }
        Box {
            RowAction(Icons.Default.MoreVert, stringResource(R.string.channel_options_one, group.displayName(info)), { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.edit)) },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = { menu = false; onEdit() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_channel)) },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = { menu = false; onRemove() },
                )
            }
        }
    }
}

@Composable
// The modifier is for the drag handle, not the row.
@Suppress("ModifierParameter")
private fun ChannelRow(
    login: String,
    info: ChannelInfo?,
    notify: Boolean,
    inTitleBar: Boolean,
    imageLoader: ImageLoader,
    onNotify: (Boolean) -> Unit,
    onNotificationSettings: () -> Unit,
    onUnreadVisible: (Boolean) -> Unit,
    onRename: () -> Unit,
    onRemove: () -> Unit,
    dragHandle: Modifier,
) {
    val name = info?.displayName ?: login
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(end = 4.dp),
    ) {
        Icon(
            Icons.Default.Menu,
            contentDescription = stringResource(R.string.reorder_channel_named, name),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = dragHandle.padding(horizontal = 12.dp),
        )
        ChannelAvatar(info, imageLoader, 36.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // The login is only shown when a custom name hides it.
            if (!name.equals(login, ignoreCase = true)) {
                Text(
                    login,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        // Lit: mentions here notify. Dimmed: they only count towards the badge.
        RowAction(
            icon = Icons.Default.Notifications,
            label = stringResource(R.string.channel_notify, name),
            tint = if (notify) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
            onClick = { onNotify(!notify) },
            on = notify,
        )
        // Rename, remove and the title bar option share a menu; four icons would leave no room for
        // the name.
        var menu by remember { mutableStateOf(false) }
        Box {
            RowAction(Icons.Default.MoreVert, stringResource(R.string.channel_options_one, name), { menu = true })
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.rename_channel)) },
                    leadingIcon = { Icon(Icons.Default.Edit, null) },
                    onClick = { menu = false; onRename() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.channel_notification_settings)) },
                    leadingIcon = { Icon(Icons.Default.Notifications, null) },
                    onClick = { menu = false; onNotificationSettings() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.channel_in_title_bar)) },
                    leadingIcon = { if (inTitleBar) Icon(Icons.Default.Check, null) },
                    onClick = { menu = false; onUnreadVisible(!inTitleBar) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_channel)) },
                    leadingIcon = { Icon(Icons.Default.Delete, null) },
                    onClick = { menu = false; onRemove() },
                )
            }
        }
    }
}

/** [on] is only set for a button that turns something on and off; a screen reader then says which it is. */
@Composable
private fun RowAction(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    on: Boolean? = null,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (on == null) Modifier.clickable(onClick = onClick) else Modifier.toggleable(on, role = Role.Switch) { onClick() }),
    ) {
        Icon(icon, contentDescription = label, tint = tint)
    }
}

/** Rounded like the settings tiles: strong outer corners, slight ones between rows. */
private fun tileShape(index: Int, count: Int): RoundedCornerShape {
    val outer = 24.dp
    val inner = 4.dp
    return RoundedCornerShape(
        topStart = if (index == 0) outer else inner,
        topEnd = if (index == 0) outer else inner,
        bottomStart = if (index == count - 1) outer else inner,
        bottomEnd = if (index == count - 1) outer else inner,
    )
}
