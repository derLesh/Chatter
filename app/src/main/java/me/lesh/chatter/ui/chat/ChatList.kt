package me.lesh.chatter.ui.chat

import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNot
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.ai.CatchUp
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatStatus
import me.lesh.chatter.chat.missedMentions
import me.lesh.chatter.ui.BetaBadge
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.pill.PillContent
import me.lesh.chatter.ui.pill.PillSurface
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.StatusPill

/** The message list for UI Automator. The benchmark module repeats the name. */
const val CHAT_LIST_TAG = "chat"

/**
 * The message list of a channel or combined chat. Newest at the bottom (reverseLayout); follows new
 * messages unless the user scrolled up.
 *
 * [onBadgeHold] receives a badge held in a message, to offer hiding its kind. [holdAnywhere]: see
 * [MessageRow].
 *
 * [channels] marks messages with their channel, by login; only combined chats pass it. [partners]
 * marks Shared Chat partner messages, by channel id, on every page.
 *
 * [readMark] is how far the page was read when the user last left it; newer messages get a line and
 * a chip that jumps there (see [ReadMark]). Only the page in front passes [onSeen], which receives
 * the newest message on screen, and [onMentionsSeen], which receives the visible mentions by id and,
 * for a Shared Chat copy, by [ChatItem.sharedId] too. [missedMentions] are the ones never on screen, by
 * [ChatItem.mentionKey]; a button goes through those in this chat, and another one through the
 * messages AutoMod holds until they are decided.
 * [lineFoundFor] is the mark whose line the user already found, so the chip stays away when the chat
 * comes back; [onLineFound] receives the next one.
 * [onCatchUp] offers a summary of a long stretch of new messages and receives them, oldest first.
 *
 * [glideWatch] is told how well the chat glides with [smoothScrolling]; pausing it is up to the caller.
 *
 * [place] is where the chat opens instead of at its newest message; [onLeave] receives where it was
 * read further up when it leaves the screen, or null if it followed its newest message.
 *
 * [sentHere] is the [ChatItem.listKey] of a message sent from this window: once it is in the chat, that
 * goes to its newest message and calls [onSentShown].
 *
 * While it is [slidingIn], the older rows follow over the next frames; see [OpeningRows].
 *
 * [status] shows a pill above the input while the connection comes back or the history loads;
 * between those it names the outside services in [unreachable]. While there is no message,
 * [emptyReason] says why in the middle.
 *
 * [jumpTo] is the id of a message to scroll to and flash; [onJumped] then says whether it was still
 * there, and the caller clears [jumpTo].
 *
 * [bottomInset] is the height of an input floating over the list; the newest message and the
 * button back to it stay above it. Read while measuring, so a growing input moves the list without
 * composing it again. [overlayInset] is all that floats over the list's bottom, which the pills and
 * that button stay above: more than [bottomInset] while a reply card floats over the chat.
 * [topInset] is the height of what floats over the top, such as a pinned message; the chips there and
 * the messages the chat jumps to stay below it, the oldest too, and a row behind it does not count as seen.
 */
@Composable
fun ChatList(
    messages: StateFlow<List<ChatItem>>,
    style: ChatStyle,
    imageLoader: ImageLoader,
    onGesture: (ChatItem, MessageGesture) -> Unit,
    modifier: Modifier = Modifier,
    smoothScrolling: Boolean = false,
    glideWatch: GlideWatch? = null,
    onEmoteClick: ((EmoteTap) -> Unit)? = null,
    onBadgeHold: ((Badge) -> Unit)? = null,
    holdAnywhere: Boolean = false,
    channels: Map<String, ChannelMark>? = null,
    partners: Map<String, ChannelMark> = emptyMap(),
    readMark: ReadMark? = null,
    onSeen: ((ReadMark) -> Unit)? = null,
    lineFoundFor: ReadMark? = null,
    onLineFound: (ReadMark) -> Unit = {},
    place: ReadingPlace? = null,
    onLeave: (ReadingPlace?) -> Unit = {},
    sentHere: String? = null,
    onSentShown: () -> Unit = {},
    onMentionsSeen: ((Set<String>) -> Unit)? = null,
    missedMentions: Set<String> = emptySet(),
    onCatchUp: ((List<ChatItem>) -> Unit)? = null,
    status: ChatStatus? = null,
    unreachable: List<String> = emptyList(),
    emptyReason: EmptyChatReason? = null,
    jumpTo: String? = null,
    onJumped: (found: Boolean) -> Unit = {},
    bottomInset: () -> Dp = { 0.dp },
    overlayInset: () -> Dp = bottomInset,
    topInset: () -> Dp = { 0.dp },
    slidingIn: () -> Boolean = { false },
    /** Shown above the status, so neither covers the input or the other. */
    snackbar: SnackbarHostState? = null,
    /** A pill of the caller's for this chat, above the others. */
    ownPill: @Composable () -> Unit = {},
) {
    // Deleted messages are already filtered by the repository.
    val latest = messages.collectAsStateWithLifecycle()
    val chat = remember(messages) { HeldChat(latest) }
    val shown by chat
    // The rows are laid out from the list that was composed last. Read from [shown], they could be
    // ahead of it, and a row number worked out here would then be another message's.
    val items by rememberUpdatedState(shown)
    val listState = rememberLazyListState()
    val currentSlidingIn by rememberUpdatedState(slidingIn)
    val opening = remember(listState) {
        Snapshot.withoutReadObservation {
            val atNewest = place == null && listState.firstVisibleItemIndex == 0 && listState.firstVisibleItemScrollOffset == 0
            OpeningRows(all = !atNewest || !slidingIn())
        }
    }
    val scope = rememberCoroutineScope()
    val currentChat by rememberUpdatedState(chat)
    val follow = remember { ChatFollow(held = { currentChat.isHeld }) }
    // For the button; one effect per time away, not one per batch of messages.
    val newSinceLeft = remember { NewSinceLeft() }
    HoldReadingPlace(items, listState, follow, newSinceLeft, start = place, onLeave = onLeave)
    LaunchedEffect(opening) {
        opening.fill(
            count = { items.size },
            laidOut = { listState.layoutInfo.totalItemsCount },
            screenFull = { listState.canScrollForward },
            allNeeded = { currentChat.isHeld || listState.isScrollInProgress || !currentSlidingIn() },
        )
    }
    LaunchedEffect(follow.leftNewest) {
        if (!follow.leftNewest) newSinceLeft.startOver() else snapshotFlow { items }.collect(newSinceLeft::countIn)
    }
    val unseen = remember(items, readMark) { readMark?.unseenIn(items) }
    // The chip helps find the line; once the line was on screen or the user scrolled to the bottom,
    // it is done.
    val currentMark by rememberUpdatedState(readMark)
    var chipDoneFor by remember { mutableStateOf(lineFoundFor) }
    val currentOnLineFound by rememberUpdatedState(onLineFound)
    LaunchedEffect(chipDoneFor) { chipDoneFor?.let(currentOnLineFound) }
    val lineIndex = unseen?.let { items.size - 1 - it.first }
    val lineShown by remember(listState, lineIndex) {
        derivedStateOf { lineIndex != null && listState.layoutInfo.visibleItemsInfo.any { it.index == lineIndex } }
    }
    LaunchedEffect(lineShown, readMark) { if (lineShown) chipDoneFor = currentMark }
    // Until then the chip would flash up for a line that is about to come on screen.
    val lineOffered by remember(listState, opening, lineIndex) {
        derivedStateOf { lineIndex != null && opening.offered(lineIndex, laidOut = listState.layoutInfo.totalItemsCount) }
    }
    // Back at the place the chat was left at further up, the line comes right after it.
    val lineBelow by remember(listState, lineIndex) {
        derivedStateOf { lineIndex != null && lineIndex < listState.firstVisibleItemIndex }
    }

    /** Decides anew whether the chat follows, by where the list is now. */
    fun followsFromHere(): Boolean {
        follow.settledAt(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset, listState.bottomKey)
        return follow.following
    }
    LaunchedEffect(listState) {
        // The chat follows again once the user's scrolling touches the bottom, even if new messages
        // push that row up before the scrolling ends.
        snapshotFlow { if (listState.isScrollInProgress && !listState.canScrollBackward) listState.bottomKey else null }
            .filterNotNull()
            .collect(follow::followFrom)
    }
    LaunchedEffect(listState) {
        // Only the user's scrolling is ever seen here: ours jumps within one step and is over again.
        snapshotFlow { listState.isScrollInProgress }.dropWhile { !it }.filterNot { it }.collect { _ ->
            if (!followsFromHere()) return@collect
            chipDoneFor = currentMark
            // What came while the user was scrolling did not take the list along. In a coroutine of
            // its own, as scrolling again ends it.
            if (listState.bottomKey != items.lastOrNull()?.listKey) launch {
                listState.scrollToItem(0)
                follow.followFrom(items.lastOrNull()?.listKey)
            }
        }
    }
    val currentOnSeen by rememberUpdatedState(onSeen)
    if (onSeen != null) LaunchedEffect(listState) {
        // reverseLayout: the first visible row is the newest on screen. Checked by key, like the
        // mentions below: until the layout catches up, the old index points at a newer message.
        snapshotFlow {
            val index = listState.firstVisibleItemIndex
            val row = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }
            items.getOrNull(items.size - 1 - index)?.takeIf { it.listKey == row?.key }
        }
            .filterNotNull()
            .distinctUntilChanged { a, b -> a.id == b.id }
            .collect { currentOnSeen?.invoke(ReadMark(it.id, it.timestamp)) }
    }
    val currentTopInset by rememberUpdatedState(topInset)
    val density = LocalDensity.current
    val coveredAbove by rememberUpdatedState { with(density) { currentTopInset().roundToPx() } }
    val currentOnMentionsSeen by rememberUpdatedState(onMentionsSeen)
    val currentMissedMentions by rememberUpdatedState(missedMentions)
    if (onMentionsSeen != null) LaunchedEffect(listState) {
        snapshotFlow {
            // Checked by key: a new message shifts every index before the layout catches up.
            val layout = listState.layoutInfo
            layout.rowsOnScreen(coveredAbove()).flatMapTo(HashSet()) { row ->
                val item = items.getOrNull(items.size - 1 - row.index)?.takeIf { it.listKey == row.key }
                if (item == null || (!item.isMention && item.mentionKey !in currentMissedMentions)) emptyList()
                else listOfNotNull(item.id, item.sharedId)
            }
        }
            .filter { it.isNotEmpty() }
            .distinctUntilChanged()
            .collect { currentOnMentionsSeen?.invoke(it) }
    }
    // Always a jump to the newest message; with smooth scrolling on, [ChatGlide] draws the way there.
    // Not while the user scrolls, which it would cut short.
    val window = LocalActivity.current?.window
    val glide = if (!smoothScrolling) null else remember(glideWatch, window) {
        ChatGlide(listState, scope, if (window != null && glideWatch != null) GlideFrames(window, glideWatch) else null)
    }
    val pace = remember { ArrivalPace() }
    // Before the new rows are laid out, so that no frame shows them anywhere else. Many at once
    // also move a chat that did not fill the screen, which then looks like the user scrolling up.
    DisposableEffect(items) {
        // followsFromHere: the scrolling may have ended just now, unnoticed so far, and a jump would undo it.
        if (follow.following && items.isNotEmpty() && !listState.isScrollInProgress && followsFromHere()) {
            if (glide != null && pace.isCalmAfter(follow.arrivedIn(items), SystemClock.uptimeMillis())) glide.startFrom(follow.newestShown)
            listState.requestScrollToItem(0)
            follow.followFrom(items.last().listKey)
        }
        // Already here, as nothing jumps after the rows are laid out.
        chat.settled(items)
        onDispose {}
    }

    var flashing by remember { mutableStateOf<String?>(null) }
    val flash = remember { Animatable(0f) }
    val currentOnJumped by rememberUpdatedState(onJumped)
    val currentStatus by rememberUpdatedState(status)

    suspend fun showAndFlash(target: String, rows: List<ChatItem>) {
        val index = rows.size - 1 - rows.indexOfLast { it.id == target }
        opening.buildAll()
        follow.leave()
        glide?.end()
        listState.scrollToRow(index, below = 0.5f, coveredAbove = coveredAbove())
        // At the bottom, as after a jump to one of the newest messages, only what comes from now on is
        // new. It takes the message along to the middle, or that would stay half behind the buttons.
        if (!listState.canScrollBackward) {
            newSinceLeft.startOverAt(rows)
            follow.carry(rows[rows.lastIndex - index].listKey, newest = rows.last().listKey)
        }
        chipDoneFor = currentMark
        // Its own coroutine: clearing jumpTo restarts the effect below, which must not cut the flash short.
        scope.launch {
            flashing = target
            flash.snapTo(0f)
            flash.animateTo(1f, tween(FLASH_IN_MS))
            flash.animateTo(0f, tween(FLASH_OUT_MS))
            flashing = null
        }
    }
    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        // From [items], not [messages]: the rows are laid out from them, and so is the index below.
        val found = awaitListWith(
            id = target,
            lists = snapshotFlow { items },
            historyLoading = snapshotFlow { currentStatus == ChatStatus.LoadingHistory },
        )
        if (found == null) {
            listState.scrollToItem(0)
            follow.followFrom(items.lastOrNull()?.listKey)
            currentOnJumped(false)
            return@LaunchedEffect
        }
        showAndFlash(target, found)
        currentOnJumped(true)
    }
    CarryJumpedMessage(items, chat, listState, follow, newSinceLeft, glide) { coveredAbove() }
    val missedHere = remember(items, missedMentions) { items.missedMentions(missedMentions) }
    val heldHere = remember(items) { items.heldOffScreen(emptyList()) }
    val heldOffScreen by remember(listState, heldHere) {
        derivedStateOf { if (heldHere.isEmpty()) 0 else heldHere.heldOffScreen(listState.layoutInfo.keysOnScreen(coveredAbove())).size }
    }
    val currentOnSentShown by rememberUpdatedState(onSentShown)
    // Below the effects that hold the place read, whose scrolling it replaces before the rows are laid out.
    DisposableEffect(items, sentHere) {
        if (sentHere != null && items.any { it.listKey == sentHere }) {
            if (follow.leftNewest || listState.isScrollInProgress) {
                listState.requestScrollToItem(0)
                follow.followFrom(items.last().listKey)
                chipDoneFor = currentMark
            }
            currentOnSentShown()
        }
        onDispose {}
    }
    val flashColor = style.mentionBackground.copy(alpha = FLASH_ALPHA)
    val currentBottomInset by rememberUpdatedState(bottomInset)
    val currentOverlayInset by rememberUpdatedState(overlayInset)
    val contentPadding = remember(density) { ListPadding(listState, density, { currentTopInset() }, { currentBottomInset() }) }

    Box(modifier) {
        LazyColumn(
            state = listState,
            reverseLayout = true,
            contentPadding = contentPadding,
            // UI Automator only sees a Compose test tag when exposed as a resource id; the baseline
            // profile and the macrobenchmark use it to find the list.
            modifier = (glide?.modifier ?: Modifier)
                .fillMaxSize()
                .semantics { testTagsAsResourceId = true }
                .testTag(CHAT_LIST_TAG)
                .holdsStill(chat),
        ) {
            // reverseLayout: index i is the i-th newest message.
            val count = items.size
            items(
                count = opening.of(count),
                key = { items[count - 1 - it].listKey },
                contentType = { items[count - 1 - it].kind },
            ) { index ->
                val item = items[count - 1 - index]
                // Behind the row, whose own background is see-through, so the text stays readable.
                val rowModifier = if (item.id == flashing) Modifier.drawBehind { drawRect(flashColor, alpha = flash.value) } else Modifier
                // Where it was written; for a partner's message not the channel it arrived in. A
                // whisper was written in none.
                val mark = if (item.whisper != null) null else item.sourceRoomId?.let(partners::get) ?: channels?.get(item.channel)
                if (index == lineIndex) {
                    // Part of the row, not its own row: the keys stay the messages' and the line
                    // stays above its message.
                    Column(rowModifier) {
                        UnseenLine()
                        MessageRow(item, style, imageLoader, onGesture, onEmoteClick, mark, onBadgeHold, holdAnywhere = holdAnywhere)
                    }
                } else {
                    Box(rowModifier) { MessageRow(item, style, imageLoader, onGesture, onEmoteClick, mark, onBadgeHold, holdAnywhere = holdAnywhere) }
                }
            }
        }
        if (items.isEmpty()) EmptyChat(emptyReason, topInset, overlayInset)
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            // Before the rows for a tap, like the button below.
            modifier = Modifier
                .align(Alignment.TopCenter)
                .zIndex(1f)
                .offset { IntOffset(0, currentTopInset().roundToPx()) }
                .padding(top = 8.dp),
        ) {
            if (unseen != null && lineIndex != null && chipDoneFor != readMark && lineOffered && !lineShown) {
                UnseenChip(
                    unseen = unseen,
                    below = lineBelow,
                    onClick = {
                        scope.launch {
                            opening.buildAll()
                            follow.leave()
                            glide?.end()
                            listState.scrollToRow(lineIndex, below = 1f, coveredAbove = coveredAbove())
                            chipDoneFor = currentMark
                        }
                    },
                )
                if (onCatchUp != null && unseen.count >= CatchUp.MIN_MESSAGES) {
                    CatchUpChip { onCatchUp(items.subList(unseen.first, items.size).toList()) }
                }
            }
        }
        // Above the input, where the eye is while writing. zIndex has a tap tried on the button
        // before the rows below it, whatever order they were last placed in.
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .zIndex(1f)
                .offset { IntOffset(0, -currentOverlayInset().roundToPx()) }
                .padding(bottom = 12.dp),
        ) {
            ownPill()
            snackbar?.let { MessagePillHost(it) }
            // The empty chat says it itself, and for longer.
            val saidInside = status == ChatStatus.HistoryFailed && items.isEmpty() && emptyReason == EmptyChatReason.LoadingFailed
            StatusPill(chatStatusPill(status.takeUnless { saidInside }, unreachable), settleDelayMs = STATUS_PILL_DELAY_MS)
            ChatButtons(
                // After a jump the list can stand at the bottom, where there is nowhere to go yet.
                leftNewest = follow.leftNewest && listState.canScrollBackward,
                newMessages = newSinceLeft.count,
                onNewest = {
                    scope.launch {
                        listState.scrollToItem(0)
                        follow.followFrom(items.lastOrNull()?.listKey)
                        chipDoneFor = currentMark
                    }
                },
                missedMentions = missedHere.size,
                onMissedMention = {
                    missedHere.firstOrNull()?.let { oldest ->
                        scope.launch {
                            showAndFlash(oldest.id, items)
                            // One far taller than the screen never has its middle there, and the button would stay on it.
                            currentOnMentionsSeen?.invoke(setOfNotNull(oldest.id, oldest.sharedId))
                        }
                    }
                },
                heldMessages = heldOffScreen,
                onHeldMessage = {
                    items.nextHeld(listState.layoutInfo.keysOnScreen(coveredAbove()))?.let { scope.launch { showAndFlash(it.id, items) } }
                },
            )
        }
    }
}

/**
 * The rows with their middle above the input and below the top [coveredAbove] pixels, newest first.
 * They count from the input up.
 */
private fun LazyListLayoutInfo.rowsOnScreen(coveredAbove: Int): List<LazyListItemInfo> =
    visibleItemsInfo.filter { it.offset + it.size / 2 in 0..viewportEndOffset - coveredAbove }

private fun LazyListLayoutInfo.keysOnScreen(coveredAbove: Int): List<Any> = rowsOnScreen(coveredAbove).map { it.key }

/** The key of the lowest row on screen. */
internal val LazyListState.bottomKey: String?
    get() = layoutInfo.visibleItemsInfo.firstOrNull { it.index == firstVisibleItemIndex }?.key as? String

private const val STATUS_PILL_DELAY_MS = 1_000L

private const val FLASH_IN_MS = 150
private const val FLASH_OUT_MS = 1_200
/** The highlight color at this alpha, stronger than a mention's own background. */
private const val FLASH_ALPHA = 0.5f

/** The line above the first message that arrived while the user was away. */
@Composable
private fun UnseenLine() {
    val color = MaterialTheme.colorScheme.error
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        HorizontalDivider(Modifier.weight(1f), color = color)
        Text(
            stringResource(R.string.unseen_line),
            color = color,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(start = 6.dp),
        )
    }
}

/**
 * What the pill over the chat says: the chat's own status first, since while the connection is
 * gone every outside service fails with it, then the services that did not answer.
 */
@Composable
private fun chatStatusPill(status: ChatStatus?, unreachable: List<String>): PillContent? = when {
    status != null -> PillContent(
        stringResource(
            when (status) {
                ChatStatus.Connecting -> R.string.chat_connecting
                ChatStatus.Reconnecting -> R.string.reconnect_connecting
                ChatStatus.WaitingForNetwork -> R.string.reconnect_waiting_network
                ChatStatus.LoadingMissed -> R.string.reconnect_loading_history
                ChatStatus.LoadingHistory -> R.string.chat_history_loading
                ChatStatus.HistoryFailed -> R.string.chat_history_failed
            },
        ),
        when (status) {
            ChatStatus.WaitingForNetwork -> PillTone.Offline
            ChatStatus.HistoryFailed -> PillTone.Warning
            else -> PillTone.Busy
        },
    )
    unreachable.isNotEmpty() -> PillContent(
        pluralStringResource(R.plurals.service_unreachable, unreachable.size, unreachable.joinToString(", ")),
        PillTone.Warning,
    )
    else -> null
}

/** How much arrived while away; tapping jumps to the start of it. */
@Composable
private fun UnseenChip(unseen: Unseen, below: Boolean, onClick: () -> Unit) {
    PillSurface(Modifier, onClick) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Icon(
                if (below) Icons.Default.KeyboardArrowDown else Icons.Default.KeyboardArrowUp,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                if (unseen.cutOff) pluralStringResource(R.plurals.unseen_messages_more, unseen.count, unseen.count)
                else pluralStringResource(R.plurals.unseen_messages, unseen.count, unseen.count),
                style = MaterialTheme.typography.labelLarge,
            )
        }
    }
}

/** Asks for a summary of what arrived while away; see [CatchUp]. */
@Composable
private fun CatchUpChip(onClick: () -> Unit) {
    PillSurface(onClick = onClick, color = MaterialTheme.colorScheme.tertiaryContainer) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 12.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
        ) {
            Icon(ImageVector.vectorResource(R.drawable.ic_auto_awesome), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.catch_up_action), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(8.dp))
            BetaBadge()
        }
    }
}

/**
 * The list's padding, with the insets asked for only when the list is measured. A floating input
 * brings its own gap, as wide as the one to the keyboard, so the list adds none on top.
 */
private class ListPadding(
    private val list: LazyListState,
    private val density: Density,
    private val topInset: () -> Dp,
    private val bottomInset: () -> Dp,
) : PaddingValues {
    override fun calculateTopPadding() = maxOf(4.dp, topInset(), Snapshot.withoutReadObservation { roomAboveOldest() })

    /**
     * What is scrolled free above the oldest message. It stays when a pinned message goes, or the
     * chat would move under whoever reads there or is about to tap Allow.
     */
    private fun roomAboveOldest(): Dp {
        val layout = list.layoutInfo
        val oldest = layout.visibleItemsInfo.lastOrNull()?.takeIf { it.index == layout.totalItemsCount - 1 }
        if (oldest == null || !list.canScrollBackward) return 0.dp
        return with(density) { (layout.viewportEndOffset - oldest.offset - oldest.size).toDp() }
    }

    override fun calculateBottomPadding() = maxOf(4.dp, bottomInset())
    override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
    override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
}
