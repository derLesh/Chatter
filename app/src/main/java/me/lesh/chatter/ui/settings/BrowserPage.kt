package me.lesh.chatter.ui.settings

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import me.lesh.chatter.R
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.settings.Settings
import kotlin.math.roundToInt

/** Fixed row height of an icon service, to turn a drag distance into a number of places. */
private val SOURCE_ROW_HEIGHT = 64.dp

/** Where tapped links open: over the chat in the user's browser, how large, and which go to apps. */
@Composable
internal fun BrowserPage(settings: Settings, vm: SettingsViewModel) {
    SettingsGroup(R.string.settings_group_open_links) {
        item(R.string.settings_links_in_app) {
            SwitchItem(R.string.settings_links_in_app, settings.linksInApp, vm::setLinksInApp, R.string.settings_links_in_app_hint)
        }
        if (settings.linksInApp) {
            item(R.string.settings_links_full_screen) {
                SwitchItem(
                    R.string.settings_links_full_screen,
                    settings.linksFullScreen,
                    vm::setLinksFullScreen,
                    R.string.settings_links_full_screen_hint,
                )
            }
            if (!settings.linksFullScreen) {
                item(R.string.settings_chat_above_links) {
                    SwitchItem(
                        R.string.settings_chat_above_links,
                        settings.chatAboveLinks,
                        vm::setChatAboveLinks,
                        R.string.settings_chat_above_links_hint,
                    )
                }
            }
            item(R.string.settings_posts_in_their_app) {
                SwitchItem(
                    R.string.settings_posts_in_their_app,
                    settings.postsInTheirApp,
                    vm::setPostsInTheirApp,
                    R.string.settings_posts_in_their_app_hint,
                )
            }
        }
    }
    SettingsGroup(R.string.settings_group_link_text) {
        item(R.string.settings_full_links) { SwitchItem(R.string.settings_full_links, settings.fullLinks, vm::setFullLinks, R.string.settings_full_links_hint) }
        siteIconItems(settings, vm)
    }
}

/** The site icons switch and, while it is on, the icon services to sort and pick; also in the onboarding. */
internal fun GroupScope.siteIconItems(settings: Settings, vm: SettingsViewModel) {
    item(R.string.settings_site_icons) { SwitchItem(R.string.settings_site_icons, settings.siteIcons, vm::setSiteIcons, R.string.settings_site_icons_hint) }
    if (settings.siteIcons) item(R.string.settings_site_icon_sources) { SiteIconSources(settings, vm) }
}

/** The icon services in the order they are asked in, sorted by dragging, each with a checkbox. */
@Composable
private fun SiteIconSources(settings: Settings, vm: SettingsViewModel) {
    val stored = SiteIconSource.ordered(settings.siteIconOrder)
    // Moved here at once on a drop: the stored order arrives a moment later, and the rows would jump
    // back to where they were until then. Taken over again whenever the stored order changes.
    var order by remember(stored) { mutableStateOf(stored) }
    val move = { source: SiteIconSource, by: Int ->
        order = SiteIconSource.move(order, source, by)
        vm.moveSiteIconSource(source, by)
    }
    val rowHeightPx = with(LocalDensity.current) { SOURCE_ROW_HEIGHT.toPx() }
    var dragging by remember { mutableStateOf<SiteIconSource?>(null) }
    var dragOffset by remember { mutableFloatStateOf(0f) }
    Column(Modifier.padding(bottom = 8.dp)) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_site_icon_sources)) },
            supportingContent = { Text(stringResource(R.string.settings_site_icon_sources_hint)) },
            colors = transparentItem(),
        )
        // Each row is placed at its own height and glides there, so neither the held row on a drop
        // nor the one making way for it jumps.
        Box(Modifier.fillMaxWidth().height(SOURCE_ROW_HEIGHT * order.size)) {
            order.forEachIndexed { index, source ->
                key(source) {
                    SiteIconSourceRow(
                        source = source,
                        index = index,
                        order = order,
                        held = dragging == source,
                        target = rowTarget(index, dragging?.let(order::indexOf), dragOffset, rowHeightPx, order.lastIndex),
                        on = source in settings.siteIconSources,
                        onToggle = { vm.setSiteIconSource(source, it) },
                        onMove = { move(source, it) },
                        onDragStart = { dragging = source; dragOffset = 0f },
                        onDrag = { dragOffset += it },
                        onDragEnd = {
                            val moved = (dragOffset / rowHeightPx).roundToInt()
                            if (moved != 0) move(source, moved)
                            dragging = null
                            dragOffset = 0f
                        },
                        onDragCancel = { dragging = null; dragOffset = 0f },
                    )
                }
            }
        }
    }
}

/**
 * Where the row at [index] is drawn, in pixels from the top of the list: under the finger while it
 * is the one held at [heldIndex], else in its place, one place over while the held row is dragged
 * past it.
 */
private fun rowTarget(index: Int, heldIndex: Int?, dragOffset: Float, rowHeightPx: Float, lastIndex: Int): Float {
    if (heldIndex == null) return index * rowHeightPx
    if (index == heldIndex) return (index * rowHeightPx + dragOffset).coerceIn(0f, lastIndex * rowHeightPx)
    val to = (heldIndex + (dragOffset / rowHeightPx).roundToInt()).coerceIn(0, lastIndex)
    val place = when (index) {
        in (heldIndex + 1)..to -> index - 1
        in to..<heldIndex -> index + 1
        else -> index
    }
    return place * rowHeightPx
}

/** One icon service: drag handle, favicon, name and checkbox; the row toggles the checkbox. */
@Composable
private fun SiteIconSourceRow(
    source: SiteIconSource,
    index: Int,
    order: List<SiteIconSource>,
    held: Boolean,
    target: Float,
    on: Boolean,
    onToggle: (Boolean) -> Unit,
    onMove: (Int) -> Unit,
    onDragStart: () -> Unit,
    onDrag: (Float) -> Unit,
    onDragEnd: () -> Unit,
    onDragCancel: () -> Unit,
) {
    // Follows the finger at once while held, glides otherwise.
    val y = animateFloatAsState(target, if (held) snap() else spring(stiffness = Spring.StiffnessMediumLow), label = "provider-row")
    val moveUp = stringResource(R.string.move_up)
    val moveDown = stringResource(R.string.move_down)
    val (title, logo) = siteIconSourceText(source)
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .height(SOURCE_ROW_HEIGHT)
            .zIndex(if (held) 1f else 0f)
            .graphicsLayer { translationY = y.value }
            .background(if (held) MaterialTheme.colorScheme.surfaceContainerHighest else Color.Transparent)
            .tileClickable { onToggle(!on) }
            .semantics {
                role = Role.Checkbox
                toggleableState = ToggleableState(on)
                customActions = buildList {
                    if (index > 0) add(CustomAccessibilityAction(moveUp) { onMove(-1); true })
                    if (index < order.lastIndex) add(CustomAccessibilityAction(moveDown) { onMove(1); true })
                }
            }
            .padding(end = 4.dp),
    ) {
        Icon(
            Icons.Default.Menu,
            contentDescription = stringResource(R.string.reorder_channel),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .pointerInput(source, order) {
                    detectDragGestures(
                        onDragStart = { onDragStart() },
                        onDragEnd = onDragEnd,
                        onDragCancel = onDragCancel,
                        onDrag = { change, amount ->
                            change.consume()
                            onDrag(amount.y)
                        },
                    )
                }
                .padding(horizontal = 16.dp, vertical = 20.dp),
        )
        Image(painterResource(logo), contentDescription = null, modifier = Modifier.size(28.dp))
        Spacer(Modifier.width(16.dp))
        Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        // The row takes the tap, so the checkbox only shows the state.
        Checkbox(checked = on, onCheckedChange = null, modifier = Modifier.padding(12.dp))
    }
}

/** Name and favicon of an icon service. */
private fun siteIconSourceText(source: SiteIconSource): Pair<Int, Int> = when (source) {
    SiteIconSource.DuckDuckGo -> R.string.settings_site_icons_duckduckgo to R.drawable.icon_provider_duckduckgo
    SiteIconSource.Google -> R.string.settings_site_icons_google to R.drawable.icon_provider_google
}
