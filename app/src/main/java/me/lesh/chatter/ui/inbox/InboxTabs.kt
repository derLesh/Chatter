package me.lesh.chatter.ui.inbox

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Surface
import androidx.compose.material3.TabRowDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

@Composable
internal fun InboxTabs(
    selected: Int,
    mentionUnread: Int,
    whisperUnread: Int,
    onSelect: (tab: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    InboxTabRow(selected, modifier) {
        InboxTab(R.string.inbox_tab_mentions, mentionUnread, selected == INBOX_TAB_MENTIONS) { onSelect(INBOX_TAB_MENTIONS) }
        InboxTab(R.string.inbox_tab_whispers, whisperUnread, selected == INBOX_TAB_WHISPERS) { onSelect(INBOX_TAB_WHISPERS) }
        InboxTab(R.string.inbox_tab_saved, 0, selected == INBOX_TAB_SAVED) { onSelect(INBOX_TAB_SAVED) }
    }
}

/**
 * Gives each tab the width its name and count take, plus an even share of the room left.
 * Material's fixed row gives every tab a third, too narrow on a phone for "Flüsternachrichten"
 * and a two-digit count, which then wrap. When the names alone are wider than the screen, as with
 * large fonts, the row scrolls instead.
 */
@Composable
private fun InboxTabRow(selected: Int, modifier: Modifier, tabs: @Composable () -> Unit) {
    // Colors as in PrimaryTabRow, which this row stands in for.
    Surface(modifier.fillMaxWidth(), color = TabRowDefaults.primaryContainerColor, contentColor = TabRowDefaults.primaryContentColor) {
        BoxWithConstraints {
            val available = constraints.maxWidth
            val scroll = rememberScrollState()
            val placed = remember { TabSpans() }
            LaunchedEffect(selected) {
                if (scroll.maxValue == 0 || selected !in placed.lefts.indices) return@LaunchedEffect
                val centered = placed.lefts[selected] + placed.widths[selected] / 2 - available / 2
                scroll.animateScrollTo(centered.coerceIn(0, scroll.maxValue))
            }
            SubcomposeLayout(Modifier.horizontalScroll(scroll).selectableGroup()) { constraints ->
                val measurables = subcompose(TabSlot.Tabs, tabs)
                val needed = measurables.map { it.maxIntrinsicWidth(constraints.maxHeight) }
                val spare = ((available - needed.sum()) / measurables.size).coerceAtLeast(0)
                val widths = needed.map { it + spare }
                val placeables = measurables.mapIndexed { i, tab ->
                    tab.measure(Constraints(minWidth = widths[i], maxWidth = widths[i], maxHeight = constraints.maxHeight))
                }
                val lefts = widths.runningFold(0, Int::plus).dropLast(1)
                placed.lefts = lefts
                placed.widths = widths
                val width = widths.sum()
                val height = placeables.maxOf { it.height }

                // Under the name and count only, like PrimaryTabRow's indicator: the tab's own
                // padding comes off its width.
                val tab = selected.coerceIn(lefts.indices)
                val labelWidth = (needed[tab] - TabPadding.roundToPx() * 2).coerceAtLeast(IndicatorMinWidth.roundToPx())
                val indicatorLeft = lefts[tab] + (widths[tab] - labelWidth) / 2
                val indicator = subcompose(TabSlot.Indicator) { Indicator(indicatorLeft.toDp(), labelWidth.toDp()) }
                    .map { it.measure(Constraints(maxWidth = width, maxHeight = height)) }

                layout(width, height) {
                    placeables.forEachIndexed { i, placeable -> placeable.placeRelative(lefts[i], 0) }
                    indicator.forEach { it.placeRelative(0, height - it.height) }
                }
            }
        }
    }
}

@Composable
private fun Indicator(left: Dp, width: Dp) {
    val animatedLeft by animateDpAsState(left)
    val animatedWidth by animateDpAsState(width)
    TabRowDefaults.PrimaryIndicator(Modifier.offset { IntOffset(animatedLeft.roundToPx(), 0) }, width = animatedWidth)
}

/** Where the tabs were last placed, in px from the side reading starts at, for scrolling the selected one into view. */
private class TabSpans {
    var lefts: List<Int> = emptyList()
    var widths: List<Int> = emptyList()
}

private enum class TabSlot { Tabs, Indicator }

/** Material's Tab pads its label by this much on each side. */
private val TabPadding = 16.dp

private val IndicatorMinWidth = 24.dp
