package me.lesh.chatter.ui.chat

import android.graphics.drawable.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabIndicatorScope
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.sp
import coil3.DrawableImage
import coil3.ImageLoader
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmojiGroup
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteOwner
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.TwitchEmoteGroup
import me.lesh.chatter.emotes.groupTwitchEmotes
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/** What the picker offers: an emote with its image, or an emoji drawn by the system font. */
internal sealed interface PickerItem {
    val key: String

    class EmoteItem(val emote: Emote) : PickerItem {
        override val key get() = "e:" + emote.provider.name + emote.id + emote.name
    }

    class EmojiItem(val emoji: Emoji) : PickerItem {
        override val key get() = "j:" + emoji.value
    }
}

/** What a section is called. [Channel], [Twitch] and [EmojiGroupTitle] also give the side column its picture. */
internal sealed interface SectionTitle {
    class Text(val res: Int) : SectionTitle
    class Channel(val owner: EmoteOwner) : SectionTitle
    data object Twitch : SectionTitle
    class EmojiGroupTitle(val group: EmojiGroup) : SectionTitle
}

/** A run of the grid, under a [title] if it has one. */
internal class PickerSection(val key: String, val title: SectionTitle?, val items: List<PickerItem>)

/**
 * [reloadable]: its emotes come from lists that can be loaded again; emoji do not.
 * [sideColumn]: a column on the left jumps to each section.
 */
internal class PickerTab(
    val title: Int,
    val sections: List<PickerSection>,
    val reloadable: Boolean = true,
    val sideColumn: Boolean = false,
) {
    val isEmpty: Boolean get() = sections.all { it.items.isEmpty() }

    /** Grid index of each section's first entry: its title, or its first item without one. */
    val sectionStarts: List<Int> =
        sections.runningFold(0) { at, s -> at + (if (s.title != null) 1 else 0) + s.items.size }.dropLast(1)

    companion object {
        /** A tab without headers. */
        fun plain(title: Int, items: List<PickerItem>) = PickerTab(title, listOf(PickerSection("all", null, items)))
    }
}

/**
 * Emotes in tabs, tapped or swiped: recently used, then one per provider with channel
 * emotes first, then emoji in their groups. Twitch emotes are grouped by channel, Twitch's own
 * last, and emoji by group, each with a column to jump between them; [owners] names the channels.
 * Below the emotes, [onReload] loads them again. A key over their corner takes back what was
 * [typed] last.
 *
 * It opens in place of the keyboard, below the input (see [InputBar]), so the message stays in
 * sight while picking. The tabs besides the first are built once it has [settled] there.
 */
@Composable
fun EmotePicker(
    emotes: List<Emote>,
    owners: Map<String, EmoteOwner>,
    emoji: List<Emoji>,
    recent: List<String>,
    imageLoader: ImageLoader,
    /** Read only by the delete key, so a pick composes nothing else again. */
    typed: () -> TextFieldValue,
    onPick: (Emote) -> Unit,
    onPickEmoji: (Emoji) -> Unit,
    onDeleteBackward: () -> Unit,
    onReload: suspend () -> Unit,
    modifier: Modifier = Modifier,
    settled: () -> Boolean = { true },
) {
    val lists = remember(emotes, owners, emoji) { PickerLists.of(emotes, owners, emoji) }
    val recentOrder = remember { RecentOrder(recent) }
    val tabs = remember(lists, recentOrder.shown) { lists.tabs(recentOrder.shown) }
    val pager = rememberPagerState(initialPage = if (recent.isEmpty()) 1 else 0) { tabs.size }
    val recentGrid = rememberLazyGridState()
    val latestRecent by rememberUpdatedState(recent)
    LaunchedEffect(pager) {
        snapshotFlow { latestRecent to pager.showsPage(0) }.collect { (latest, inSight) ->
            // The grid would stay with the emote it had at its top and hide the ones now in front.
            if (recentOrder.update(latest, inSight)) recentGrid.requestScrollToItem(0)
        }
    }
    var reloading by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val reload: () -> Unit = {
        scope.launch {
            reloading = true
            try {
                onReload()
            } finally {
                reloading = false
            }
        }
    }

    // A page costs several frames the first time it is built, which a swipe would show as a
    // stutter. So the others are built one per frame and kept, but only once the picker has
    // finished sliding in: built during the slide, they would make the slide stutter instead.
    var pagesKept by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        snapshotFlow(settled).first { it }
        while (pagesKept < tabs.lastIndex) {
            withFrameNanos {}
            pagesKept++
        }
    }

    Column(modifier) {
        // Fixed: a scrolling row hid the last tabs with nothing to show they were there. The
        // smaller label fits six, and transparent takes the panel's color.
        PrimaryTabRow(
            selectedTabIndex = pager.currentPage,
            containerColor = Color.Transparent,
            indicator = { TabRowDefaults.PrimaryIndicator(Modifier.followPager(this, pager), width = Dp.Unspecified) },
        ) {
            tabs.forEachIndexed { i, tab ->
                Tab(
                    selected = pager.currentPage == i,
                    onClick = { scope.launch { pager.animateScrollToPage(i) } },
                    text = {
                        Text(
                            stringResource(tab.title),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            autoSize = TextAutoSize.StepBased(SMALLEST_TAB_LABEL, MaterialTheme.typography.labelMedium.fontSize, 0.5.sp),
                            modifier = Modifier.intoTabPadding(),
                        )
                    },
                )
            }
        }
        Box(Modifier.weight(1f)) {
            HorizontalPager(
                pager,
                Modifier.fillMaxSize(),
                beyondViewportPageCount = pagesKept,
                verticalAlignment = Alignment.Top,
            ) { page ->
                val inSight = remember(page) { derivedStateOf { pager.showsPage(page) } }
                val grid = if (page == 0) recentGrid else rememberLazyGridState()
                PickerPage(tabs[page], grid, reloading, reload, imageLoader, inSight, onPick, onPickEmoji)
            }
            DeleteKey(typed, onDeleteBackward, Modifier.align(Alignment.BottomEnd).padding(DELETE_KEY_MARGIN))
        }
    }
}

private val DELETE_KEY_SIZE = 48.dp
private val DELETE_KEY_MARGIN = 8.dp

/**
 * Always there, and gray with nothing to delete: if it appeared with the first pick, a second tap
 * on an emote in this corner would hit it.
 */
@Composable
private fun DeleteKey(typed: () -> TextFieldValue, onDelete: () -> Unit, modifier: Modifier = Modifier) {
    val selection = typed().selection
    FilledIconButton(
        onClick = onDelete,
        enabled = selection.max > 0,
        // Opaque when disabled too, as emotes scroll behind it.
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ),
        modifier = modifier.size(DELETE_KEY_SIZE),
    ) {
        Icon(
            painterResource(R.drawable.ic_backspace),
            contentDescription = stringResource(if (selection.collapsed) R.string.emotes_delete_last else R.string.emotes_delete_selected),
        )
    }
}

/** True as well for a page being swiped in or out. */
private fun PagerState.showsPage(page: Int): Boolean = abs(getOffsetDistanceInPages(page)) < 1f

/**
 * The order the recent tab shows its emotes in. A pick moves its emote to the front, but not while
 * the tab is in sight: the next tap on the same spot would pick another one.
 */
internal class RecentOrder(latest: List<String>) {
    var shown by mutableStateOf(latest)
        private set

    /** Returns whether [shown] changed. */
    fun update(latest: List<String>, inSight: Boolean): Boolean {
        if (inSight || latest == shown) return false
        shown = latest
        return true
    }
}

/**
 * The picker's tabs. Every pick changes the recent ones, so only their tab is made anew then: the
 * others stay the same objects, and their pages have nothing to draw again.
 */
internal class PickerLists private constructor(
    private val emotes: List<Emote>,
    private val owners: Map<String, EmoteOwner>,
    private val emoji: List<Emoji>,
) {
    private val byName = emotes.associateBy { it.name }
    private val emojiByValue = emoji.associateBy { it.value }

    private val providers = listOf(
        twitchTab(emotes.filter { it.provider == EmoteProvider.Twitch }, owners),
        PickerTab.plain(R.string.provider_seventv, of(EmoteProvider.SevenTv)),
        PickerTab.plain(R.string.emotes_bttv, of(EmoteProvider.Bttv)),
        PickerTab.plain(R.string.emotes_ffz, of(EmoteProvider.Ffz)),
        PickerTab(
            R.string.emoji,
            emoji.groupBy { it.group }.map { (group, list) ->
                PickerSection("g:" + group.name, SectionTitle.EmojiGroupTitle(group), list.map { PickerItem.EmojiItem(it) })
            },
            reloadable = false,
            sideColumn = true,
        ),
    )

    private fun of(provider: EmoteProvider) = emotes.filter { it.provider == provider }.sortedWith(CHANNEL_FIRST).map { PickerItem.EmoteItem(it) }

    /** [recent] are the names or emoji last picked, newest first. */
    fun tabs(recent: List<String>): List<PickerTab> {
        val items = recent.mapNotNull { name ->
            byName[name]?.let { PickerItem.EmoteItem(it) } ?: emojiByValue[name]?.let { PickerItem.EmojiItem(it) }
        }
        return listOf(PickerTab.plain(R.string.emotes_recent, items)) + providers
    }

    companion object {
        private val CHANNEL_FIRST = compareByDescending<Emote> { it.isChannel }.thenBy { it.name.lowercase() }

        /**
         * Those built last: the picker opens anew each time, and sorting a channel's emotes again
         * would take frames from its slide.
         */
        private var last: PickerLists? = null

        fun of(emotes: List<Emote>, owners: Map<String, EmoteOwner>, emoji: List<Emoji>): PickerLists =
            last?.takeIf { it.emotes == emotes && it.owners == owners && it.emoji == emoji }
                ?: PickerLists(emotes, owners, emoji).also { last = it }
    }
}

/** At twice the text size still as large as the label at the usual one. */
private val SMALLEST_TAB_LABEL = 6.sp

/** A tab keeps 16dp free on both sides of its label, half of a sixth of the row. This leaves 2dp. */
private fun Modifier.intoTabPadding(): Modifier = layout { measurable, constraints ->
    val label = measurable.measure(constraints.offset(horizontal = 28.dp.roundToPx()))
    val width = constraints.constrainWidth(label.width)
    layout(width, label.height) { label.place((width - label.width) / 2, 0) }
}

/**
 * The row's own indicator only moves once the pager is halfway and then springs past the tab, so
 * this one is placed straight from the pager's position instead.
 */
private fun Modifier.followPager(scope: TabIndicatorScope, pager: PagerState): Modifier = with(scope) {
    this@followPager.tabIndicatorLayout { measurable, constraints, tabs ->
        val position = (pager.currentPage + pager.currentPageOffsetFraction).coerceIn(0f, tabs.lastIndex.toFloat())
        val from = tabs[floor(position).toInt()]
        val to = tabs[ceil(position).toInt()]
        val fraction = position - floor(position)
        // Like the row's own indicator: left is where the label starts, not the tab.
        val width = lerp(from.contentWidth, to.contentWidth, fraction).roundToPx()
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(placeable.width, placeable.height) { placeable.place(lerp(from.left, to.left, fraction).roundToPx(), 0) }
    }
}

@Composable
private fun PickerPage(
    tab: PickerTab,
    grid: LazyGridState,
    reloading: Boolean,
    reload: () -> Unit,
    imageLoader: ImageLoader,
    inSight: State<Boolean>,
    onPick: (Emote) -> Unit,
    onPickEmoji: (Emoji) -> Unit,
) {
    if (tab.isEmpty) {
        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(stringResource(R.string.emotes_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (tab.reloadable) ReloadButton(reloading, reload)
        }
        return
    }
    val reloadButton: @Composable () -> Unit = { ReloadButton(reloading, reload) }
    if (tab.sideColumn) {
        // Channel names arrive after the emotes. The grid would keep the section it showed and
        // end up far down, so new sections start it at the top again.
        key(tab.sections.map { it.key }) {
            GridWithSideColumn(tab, imageLoader, inSight, onPick, onPickEmoji, reloadButton)
        }
    } else {
        PickerGrid(tab, grid, imageLoader, inSight, onPick, onPickEmoji, reloadButton)
    }
}

/** One section per channel by name, then Twitch's own; a single group needs no headers. */
private fun twitchTab(emotes: List<Emote>, owners: Map<String, EmoteOwner>): PickerTab {
    val sections = groupTwitchEmotes(emotes, owners).map { group ->
        val items = group.emotes.map { PickerItem.EmoteItem(it) }
        when (group) {
            is TwitchEmoteGroup.Channel -> PickerSection("c:" + group.owner.id, SectionTitle.Channel(group.owner), items)
            is TwitchEmoteGroup.OtherChannels -> PickerSection("other", SectionTitle.Text(R.string.emotes_other_channels), items)
            is TwitchEmoteGroup.Twitch -> PickerSection("twitch", SectionTitle.Twitch, items)
        }
    }
    return if (sections.size > 1) PickerTab(R.string.provider_twitch, sections, sideColumn = true)
    else PickerTab.plain(R.string.provider_twitch, sections.flatMap { it.items })
}

@Composable
private fun PickerGrid(
    tab: PickerTab,
    state: LazyGridState,
    imageLoader: ImageLoader,
    inSight: State<Boolean>,
    onPick: (Emote) -> Unit,
    onPickEmoji: (Emoji) -> Unit,
    reloadButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(52.dp),
        state = state,
        // At its end the grid scrolls clear of the delete key.
        contentPadding = PaddingValues(start = 8.dp, top = 8.dp, end = 8.dp, bottom = DELETE_KEY_SIZE + DELETE_KEY_MARGIN * 2),
        modifier = modifier,
    ) {
        tab.sections.forEach { section ->
            section.title?.let { title ->
                item(key = "h:" + section.key, span = { GridItemSpan(maxLineSpan) }) { SectionHeader(title) }
            }
            pickerItems(section.items, imageLoader, inSight, onPick, onPickEmoji)
        }
        if (tab.reloadable) item(key = "reload", span = { GridItemSpan(maxLineSpan) }) {
            Box(contentAlignment = Alignment.Center) { reloadButton() }
        }
    }
}

/**
 * The grid with a column of its sections on the left. The column marks the section being read and
 * scrolls the grid to the one tapped.
 */
@Composable
private fun GridWithSideColumn(
    tab: PickerTab,
    imageLoader: ImageLoader,
    inSight: State<Boolean>,
    onPick: (Emote) -> Unit,
    onPickEmoji: (Emoji) -> Unit,
    reloadButton: @Composable () -> Unit,
) {
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val readSection by remember(tab) {
        derivedStateOf {
            // A short last section never reaches the top, so the end of the grid counts as it.
            if (!grid.canScrollForward && grid.canScrollBackward) tab.sections.lastIndex
            else tab.sectionStarts.indexOfLast { it <= grid.firstVisibleItemIndex }.coerceAtLeast(0)
        }
    }
    // Short sections at the end share one scroll position, so the tapped one stays marked until
    // the user scrolls by hand.
    var tappedSection by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(grid) {
        grid.interactionSource.interactions.collect { if (it is DragInteraction.Start) tappedSection = null }
    }
    Row(Modifier.fillMaxSize()) {
        SectionColumn(tab.sections, tappedSection ?: readSection, imageLoader, inSight) { i ->
            tappedSection = i
            scope.launch { grid.animateScrollToItem(tab.sectionStarts[i]) }
        }
        VerticalDivider()
        PickerGrid(tab, grid, imageLoader, inSight, onPick, onPickEmoji, reloadButton, Modifier.weight(1f))
    }
}

@Composable
private fun SectionColumn(
    sections: List<PickerSection>,
    current: Int,
    imageLoader: ImageLoader,
    inSight: State<Boolean>,
    onSelect: (Int) -> Unit,
) {
    val state = rememberLazyListState()
    LaunchedEffect(current) {
        val info = state.layoutInfo
        val shown = info.visibleItemsInfo.any { it.index == current && it.offset >= 0 && it.offset + it.size <= info.viewportEndOffset }
        if (!shown) state.animateScrollToItem(current)
    }
    val firstNotSubscribed = sections.indexOfFirst { (it.title as? SectionTitle.Channel)?.owner?.subscribed != true }
    LazyColumn(
        state = state,
        contentPadding = PaddingValues(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.width(60.dp).fillMaxHeight(),
    ) {
        itemsIndexed(sections, key = { _, s -> s.key }) { i, section ->
            val selected = i == current
            val label = section.title?.label().orEmpty()
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                // Sets the subscriptions apart from channels whose follower or bits emotes the user has.
                if (i == firstNotSubscribed && i > 0) HorizontalDivider(Modifier.width(32.dp).padding(vertical = 6.dp))
                Box(
                    contentAlignment = Alignment.Center,
                    modifier = Modifier
                        .padding(vertical = 2.dp)
                        .size(48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable { onSelect(i) }
                        .semantics {
                            contentDescription = label
                            this.selected = selected
                        },
                ) {
                    SectionIcon(section, selected, imageLoader, inSight)
                }
            }
        }
    }
}

/** A channel's avatar, the Twitch logo, an emoji group's emoji, or the first emote where there is none. */
@Composable
private fun SectionIcon(section: PickerSection, selected: Boolean, imageLoader: ImageLoader, inSight: State<Boolean>) {
    val title = section.title
    if (title is SectionTitle.EmojiGroupTitle) {
        // The button already says the group's name.
        Text(title.group.symbol, fontSize = 24.sp, modifier = Modifier.clearAndSetSemantics {})
        return
    }
    if (title is SectionTitle.Twitch) {
        Icon(
            painterResource(R.drawable.ic_site_twitch),
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        return
    }
    val avatar = (title as? SectionTitle.Channel)?.owner?.avatarUrl
    if (avatar != null) {
        AsyncImage(
            model = avatar,
            contentDescription = null,
            imageLoader = imageLoader,
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
        )
    } else {
        PickerEmoteImage(
            emote = (section.items.firstOrNull() as? PickerItem.EmoteItem)?.emote,
            contentDescription = null,
            imageLoader = imageLoader,
            inSight = inSight,
            modifier = Modifier.size(32.dp),
        )
    }
}

/** The title with a line after it, so the end of one section and the start of the next show. */
@Composable
private fun SectionHeader(title: SectionTitle) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Text(
            title.label(),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        HorizontalDivider(Modifier.padding(start = 12.dp).weight(1f))
    }
}

@Composable
private fun SectionTitle.label(): String = when (this) {
    is SectionTitle.Text -> stringResource(res)
    is SectionTitle.Channel -> owner.name
    SectionTitle.Twitch -> stringResource(R.string.provider_twitch)
    is SectionTitle.EmojiGroupTitle -> stringResource(group.title)
}

/** Small and grey: needed when an emote is missing, not every time the picker opens. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReloadButton(reloading: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        enabled = !reloading,
        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
        modifier = Modifier.padding(top = 8.dp),
    ) {
        if (reloading) LoadingIndicator(Modifier.size(24.dp))
        else Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.reload_emotes), style = MaterialTheme.typography.labelMedium)
    }
}

private fun LazyGridScope.pickerItems(
    items: List<PickerItem>,
    imageLoader: ImageLoader,
    inSight: State<Boolean>,
    onPick: (Emote) -> Unit,
    onPickEmoji: (Emoji) -> Unit,
) {
    items(items, key = { it.key }) { item ->
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(52.dp)
                .clickable {
                    when (item) {
                        is PickerItem.EmoteItem -> onPick(item.emote)
                        is PickerItem.EmojiItem -> onPickEmoji(item.emoji)
                    }
                }
                .padding(6.dp),
        ) {
            when (item) {
                is PickerItem.EmoteItem -> PickerEmoteImage(
                    emote = item.emote,
                    contentDescription = item.emote.name,
                    imageLoader = imageLoader,
                    inSight = inSight,
                    modifier = Modifier.size(40.dp),
                )
                is PickerItem.EmojiItem -> Text(
                    item.emoji.value,
                    fontSize = 28.sp,
                    modifier = Modifier.semantics { contentDescription = ":" + item.emoji.shortcodes.first() + ":" },
                )
            }
        }
    }
}

/** An emote that moves only while its tab is [inSight]. */
@Composable
private fun PickerEmoteImage(
    emote: Emote?,
    contentDescription: String?,
    imageLoader: ImageLoader,
    inSight: State<Boolean>,
    modifier: Modifier = Modifier,
) {
    var animation by remember(emote?.url, imageLoader) { mutableStateOf<Animatable?>(null) }
    AsyncImage(
        model = emote?.let { emoteRequest(it) },
        contentDescription = contentDescription,
        imageLoader = imageLoader,
        onSuccess = { animation = (it.result.image as? DrawableImage)?.drawable as? Animatable },
        modifier = modifier,
    )
    animation?.let { PlayWhile(inSight, it) }
}

/**
 * The RenderThread animates even what nothing draws, and has the window drawn for every frame. So
 * the emotes of tabs that are kept but out of sight are stopped. Reads [inSight] in a composable of
 * its own, so a swipe does not recompose the images.
 */
@Composable
private fun PlayWhile(inSight: State<Boolean>, animation: Animatable) {
    val play = inSight.value
    LaunchedEffect(animation, play) { if (play) animation.start() else animation.stop() }
}

private val EmojiGroup.title: Int
    get() = when (this) {
        EmojiGroup.Smileys -> R.string.emoji_smileys
        EmojiGroup.People -> R.string.emoji_people
        EmojiGroup.Animals -> R.string.emoji_animals
        EmojiGroup.Food -> R.string.emoji_food
        EmojiGroup.Travel -> R.string.emoji_travel
        EmojiGroup.Activities -> R.string.emoji_activities
        EmojiGroup.Objects -> R.string.emoji_objects
        EmojiGroup.Symbols -> R.string.emoji_symbols
        EmojiGroup.Flags -> R.string.emoji_flags
    }

/** What stands for the group in the side column; old emoji, so every phone draws them. */
private val EmojiGroup.symbol: String
    get() = when (this) {
        EmojiGroup.Smileys -> "😀"
        EmojiGroup.People -> "👋"
        EmojiGroup.Animals -> "🐶"
        EmojiGroup.Food -> "🍔"
        EmojiGroup.Travel -> "🚗"
        EmojiGroup.Activities -> "⚽"
        EmojiGroup.Objects -> "💡"
        EmojiGroup.Symbols -> "❤️"
        EmojiGroup.Flags -> "🏁"
    }
