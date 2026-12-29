package me.lesh.chatter.ui.chat

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.ButtonShapes
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil3.ImageLoader
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.request.allowHardware
import coil3.toBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.Penalty
import me.lesh.chatter.chat.Suspicion
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.ui.IconTab
import me.lesh.chatter.ui.IconTabs
import me.lesh.chatter.ui.theme.readableNameColor
import me.lesh.chatter.util.AvatarColors
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val BANNER_HEIGHT = 80.dp
private val AVATAR_SIZE = 64.dp
private val AVATAR_RING = 4.dp

/** How far the profile picture reaches up into the banner. */
private val AVATAR_OVERLAP = 20.dp

/**
 * The least the tabs below the header take. They grow to fit the tapped message on the message and
 * the moderate tab, never shrink while the card is open, and are the same for every tab, so
 * switching back and forth does not make the sheet jump.
 */
private val MIN_TAB_PAGE_HEIGHT = 240.dp

/** How long the card waits for the profile before opening without it. */
internal const val PROFILE_WAIT_MS = 800L

/** Younger accounts get their age marked, since spam and ban evasion mostly come from them. */
private val NEW_ACCOUNT = Duration.ofDays(7)

/**
 * Opened from a message: the author (banner, avatar, badges, account age, bio), then tabs: the
 * tapped message with what can be done with it, the author's recent messages in this channel, and
 * for a mod what can be done to the author. [onWhisper] receives the Twitch id once loaded, saving
 * a lookup. A [guest] gets no actions that write; without [onReply] and [onMention] those two are
 * left out. [note] is the user's private note on the author, empty if there is none. Tapping a
 * badge offers to hide its kind, or to show it again; [onBadgeHidden] receives the choice. A
 * message tapped in the history goes to [onOpenMessage], which opens the card on it. The tapped
 * message's text can be selected and copied in part. A mod sees why Twitch flags the author,
 * [suspicion], and sets them to monitored or restricted on the moderate tab through [onLowTrust].
 * Where the author was seen timed out or banned, [penalty], the tab offers [onLiftPenalty] instead
 * of the timeout lengths.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UserCardSheet(
    item: ChatItem,
    canModerate: Boolean,
    /** Null when neither Twitch nor a mod flagged the author since the start. */
    suspicion: Suspicion?,
    /** Null when Chatter did not see the author timed out or banned in this channel. */
    penalty: Penalty?,
    guest: Boolean,
    style: ChatStyle,
    imageLoader: ImageLoader,
    recentMessages: suspend () -> List<ChatItem>,
    profile: suspend () -> HelixUser?,
    blocked: Boolean,
    note: String,
    /** Copy first and Reply last in the row, instead of the reverse. */
    copyFirst: Boolean,
    /** Actions above the tapped message, so they stay in place however long it is. */
    buttonsFirst: Boolean,
    onBlock: (HelixUser, Boolean) -> Unit,
    onBlockLogin: (String) -> Unit,
    onNickname: () -> Unit,
    onNote: () -> Unit,
    onBadgeHidden: (Badge, Boolean) -> Unit,
    onOpenMessage: (ChatItem) -> Unit,
    onReply: (() -> Unit)?,
    onMention: (() -> Unit)?,
    onWhisper: (userId: String?) -> Unit,
    onDelete: () -> Unit,
    /** Seconds, or null until the stream ends; see [PIN_LENGTHS]. */
    onPin: (Int?) -> Unit,
    /** Whether the message is kept under Inbox → Saved, which [onSave] changes; null where it cannot be. */
    saved: Boolean?,
    onSave: (Boolean) -> Unit,
    /** Seconds, from [TIMEOUTS] or typed in [TimeoutSheet]; the reason is null when none was given. */
    onTimeout: (seconds: Int, reason: String?) -> Unit,
    onBan: (reason: String?) -> Unit,
    onLowTrust: (LowTrust) -> Unit,
    onLiftPenalty: () -> Unit,
    onDismiss: () -> Unit,
) {
    // Keyed by the author, not the message: opening another of their messages from the history
    // keeps what is loaded.
    val author = item.login ?: item.id
    var recent by remember(author) { mutableStateOf<List<ChatItem>?>(null) }
    // Retained like the message the card is about: saved, they would outlive it in a restart and open
    // a sheet over a later card.
    var user by retain(author) { mutableStateOf<HelixUser?>(null) }
    var reporting by retain(item.id) { mutableStateOf(false) }
    var avatarOpen by retain(item.id) { mutableStateOf(false) }
    var askingTimeout by retain(item.id) { mutableStateOf(false) }
    var askingBan by retain(item.id) { mutableStateOf(false) }
    var profileWaited by retain(author) { mutableStateOf(false) }
    // Height of the message tab's content in px, the largest of the messages opened on this card.
    var messageHeight by remember(author) { mutableIntStateOf(0) }
    var moderateHeight by remember(author) { mutableIntStateOf(0) }
    LaunchedEffect(author) { recent = recentMessages() }
    LaunchedEffect(author) {
        if (user != null) return@LaunchedEffect
        // Bio and partner status make the header taller; opened without them, the sheet would
        // jump once they arrive. A slow profile still comes in later.
        val loading = async { profile() }
        user = withTimeoutOrNull(PROFILE_WAIT_MS) { loading.await() }
        profileWaited = true
        if (user == null) user = loading.await()
    }

    val context = LocalContext.current
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val isUserMessage = item.login != null
    val textReplaced = style.deletedMessages.lookOf(item) == DeletedMessages.TextReplaced
    val canReply = !guest && onReply != null && style.deletedMessages.canAnswer(item)
    // Only a message Twitch confirmed and posted has the id to pin or delete it by.
    val confirmed = !item.id.startsWith("local-") && !item.deleted && item.autoMod == null
    val pinIcon = ImageVector.vectorResource(R.drawable.ic_push_pin)
    val saveIcon = ImageVector.vectorResource(if (saved == true) R.drawable.ic_bookmark else R.drawable.ic_bookmark_border)
    val copyIcon = ImageVector.vectorResource(R.drawable.ic_content_copy)

    if (isUserMessage && !profileWaited) return

    @Composable
    fun MessagePage(modifier: Modifier) {
        Column(modifier) {
            // Holding the text selects part of it to copy, where the Copy button takes all of it.
            val tapped = @Composable {
                SelectionContainer {
                    MessageRow(
                        item.copy(historical = false),
                        style.over(MaterialTheme.colorScheme.surfaceContainerLow),
                        imageLoader,
                        onGesture = null,
                        selectable = true,
                    )
                }
            }
            if (!buttonsFirst) tapped()
            val reply = ButtonAction(R.string.action_reply, Icons.AutoMirrored.Filled.Send) { onReply?.invoke(); onDismiss() }
                .takeIf { canReply }
            fun copyAndClose(text: String) {
                clipboard.setText(AnnotatedString(text))
                onDismiss()
            }
            val copyMessage = { copyAndClose(item.text.ifEmpty { item.systemText.orEmpty() }) }
            val links = remember(item) { linksToCopy(item.segments) }
            val copy = ButtonAction(
                R.string.action_copy,
                copyIcon,
                choices = copyChoices(links, copyMessage, ::copyAndClose, onShareLink = { shareLink(context, it); onDismiss() }),
                onClick = copyMessage,
            ).takeIf { !textReplaced }
            val mention = ButtonAction(R.string.action_mention, Icons.Default.Person) { onMention?.invoke(); onDismiss() }
                .takeIf { isUserMessage && !guest && onMention != null }
            // They swap places, Mention stays in the middle.
            val actions = if (copyFirst) listOfNotNull(copy, mention, reply) else listOfNotNull(reply, mention, copy)
            if (actions.isNotEmpty()) {
                ConnectedButtons(actions, tonal = true, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            }
            // A row of its own: four in one row leave too little room for the labels.
            val more = listOfNotNull(
                saved?.let { kept ->
                    ButtonAction(if (kept) R.string.action_unsave else R.string.action_save, saveIcon) { onSave(!kept); onDismiss() }
                }.takeIf { isUserMessage && item.text.isNotBlank() && (saved == true || !textReplaced) },
                ButtonAction(
                    R.string.action_pin,
                    pinIcon,
                    choices = PIN_LENGTHS.map { (label, seconds) -> ButtonChoice(label) { onPin(seconds); onDismiss() } },
                ).takeIf { canModerate && isUserMessage && confirmed },
            )
            if (more.isNotEmpty()) {
                ConnectedButtons(
                    more,
                    tonal = false,
                    compact = true,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                )
            }
            if (buttonsFirst) tapped()
        }
    }

    val canModerateAuthor = canModerate && isUserMessage && !item.isOwn

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = isUserMessage),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        // The banner reaches up to the sheet's edge; the handle is drawn on it.
        dragHandle = if (isUserMessage) null else ({ SheetHandle(MaterialTheme.colorScheme.onSurfaceVariant, Modifier.padding(vertical = 12.dp)) }),
    ) {
        if (!isUserMessage) {
            MessagePage(Modifier.fillMaxWidth().padding(bottom = 24.dp))
            return@ModalBottomSheet
        }
        Column(Modifier.fillMaxWidth()) {
            // Everything about the person that is rarely needed: one tap away in a menu,
            // with the harsh actions in a group of their own.
            val uriHandler = LocalUriHandler.current
            val openIcon = ImageVector.vectorResource(R.drawable.ic_open_in_new)
            val reportIcon = ImageVector.vectorResource(R.drawable.ic_report_flag)
            val menu = listOf(
                listOfNotNull(
                    ButtonAction(R.string.action_whisper, Icons.Default.MailOutline) {
                        onWhisper(user?.id)
                        onDismiss()
                    }.takeIf { !guest && !item.isOwn },
                    ButtonAction(R.string.nickname_title, Icons.Default.Edit, onClick = onNickname),
                    item.login?.let { login ->
                        ButtonAction(R.string.action_open_on_twitch, openIcon) { uriHandler.openUri("https://www.twitch.tv/$login") }
                    },
                ),
                if (item.isOwn) emptyList() else listOfNotNull(
                    // Blocking needs the profile's Twitch id; reporting works without it.
                    user?.let { user ->
                        ButtonAction(
                            label = if (blocked) R.string.action_unblock else R.string.action_block,
                            icon = if (blocked) Icons.Default.Check else Icons.Default.Clear,
                            danger = !blocked,
                        ) { onBlock(user, !blocked); onDismiss() }
                    },
                    ButtonAction(R.string.action_report, reportIcon, danger = true) { reporting = true },
                ),
            ).filter { it.isNotEmpty() }
            Header(
                item.login, item.displayName, item.color, item.badges, user, style, imageLoader, menu,
                onAvatar = { avatarOpen = true },
                onBadgeHidden = onBadgeHidden,
            )
            user?.description?.let { Bio(it) }
            if (canModerateAuthor && suspicion != null) SuspicionRow(suspicion)
            if (!item.isOwn) NoteRow(note, onNote)

            val tabs = if (canModerateAuthor) CardTab.entries else CardTab.entries - CardTab.Moderate
            val pager = rememberPagerState { tabs.size }
            val scope = rememberCoroutineScope()
            // A message opened from the history is shown on its own tab.
            LaunchedEffect(item.id) { if (pager.currentPage != 0) pager.animateScrollToPage(0) }
            // Per message, so one picked from the history starts at its quote, not where the last was scrolled.
            val messageScroll = rememberSaveable(item.id, saver = ScrollState.Saver) { ScrollState(0) }
            val moderateScroll = rememberSaveable(item.id, saver = ScrollState.Saver) { ScrollState(0) }
            IconTabs(
                tabs.map { IconTab(stringResource(it.label), it.icon, recent?.size?.takeIf { _ -> it == CardTab.History }) },
                pager.currentPage,
                onPick = { scope.launch { pager.animateScrollToPage(it) } },
                modifier = Modifier.padding(top = 12.dp),
            )
            val pageHeight = maxOf(MIN_TAB_PAGE_HEIGHT, with(LocalDensity.current) { maxOf(messageHeight, moderateHeight).toDp() })
            // Only the visible tab is laid out, so nothing out of sight loads images or animates. A
            // moderate tab taller than the message tab grows the tabs once, when it first shows.
            HorizontalPager(pager, Modifier.fillMaxWidth().height(pageHeight), verticalAlignment = Alignment.Top) { page ->
                when (tabs[page]) {
                    CardTab.Message -> MessagePage(
                        // Scrolls as the moderate tab does: a long message fills a low window.
                        Modifier
                            .fillMaxSize()
                            .verticalScroll(messageScroll)
                            .onSizeChanged { messageHeight = maxOf(messageHeight, it.height) }
                            .padding(top = 8.dp, bottom = 16.dp),
                    )
                    CardTab.Moderate -> ModeratePage(
                        message = { QuotedMessage(item, style, imageLoader) },
                        canDelete = confirmed,
                        onDelete = { onDelete(); onDismiss() },
                        onTimeout = { onTimeout(it, null); onDismiss() },
                        onCustomTimeout = { askingTimeout = true },
                        onBan = { onBan(null); onDismiss() },
                        onBanWithReason = { askingBan = true },
                        penalty = penalty,
                        onLiftPenalty = { onLiftPenalty(); onDismiss() },
                        lowTrust = suspicion?.status,
                        onLowTrust = onLowTrust,
                        // Scrolls where the window is too low for the whole tab, e.g. in split screen;
                        // the size is the content's, measured inside the scroll.
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(moderateScroll)
                            .onSizeChanged { moderateHeight = maxOf(moderateHeight, it.height) },
                    )
                    CardTab.History -> {
                        val messages = recent.orEmpty()
                        if (recent != null && messages.isEmpty()) {
                            Text(
                                stringResource(R.string.user_no_messages),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 16.dp),
                            )
                        } else {
                            LazyColumn(Modifier.fillMaxSize()) {
                                item { Spacer(Modifier.height(6.dp)) }
                                items(messages.asReversed(), key = { "r" + it.id }) { m ->
                                    val current = m.id == item.id
                                    val background = if (current) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow
                                    Box(
                                        Modifier
                                            .fillMaxWidth()
                                            .background(background)
                                            .clickable(enabled = !current) { onOpenMessage(m) },
                                    ) {
                                        MessageRow(m, style.over(background), imageLoader, onGesture = null)
                                    }
                                }
                                item { Spacer(Modifier.height(24.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (avatarOpen) {
        AvatarDialog(user, item.displayName ?: item.login.orEmpty(), imageLoader, onDismiss = { avatarOpen = false })
    }

    if (askingTimeout) {
        TimeoutSheet(
            item = item,
            style = style,
            imageLoader = imageLoader,
            onTimeout = { seconds, reason -> onTimeout(seconds, reason); onDismiss() },
            onDismiss = { askingTimeout = false },
        )
    }

    if (askingBan) {
        BanSheet(
            item = item,
            style = style,
            imageLoader = imageLoader,
            onBan = { reason -> onBan(reason); onDismiss() },
            onDismiss = { askingBan = false },
        )
    }

    if (reporting) {
        val login = item.login.orEmpty()
        ReportSheet(
            displayName = item.displayName ?: login,
            login = login,
            message = item.text.ifEmpty { item.systemText.orEmpty() },
            alreadyBlocked = blocked,
            onBlock = { onBlockLogin(login) },
            onDismiss = { reporting = false; onDismiss() },
        )
    }
}

/**
 * What a mod can do to the author, below the [message] it is about: the timeout lengths under a
 * heading of their own, one tap each, and a + for a length and reason of one's own; then deleting
 * the message and banning, the ban in the error colours. Ban is a split button: the large part bans
 * at once, the pen beside it asks for a reason first. The heading sits close to the lengths and
 * apart from the rest, so they read as the timeout's. While the author is timed out or banned,
 * [penalty], the heading says so and [onLiftPenalty] takes the lengths' place; a banned author has
 * no Ban button. Below them, with [onLowTrust], whether the author is monitored or restricted,
 * [lowTrust], null where that is not known.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun ModeratePage(
    message: @Composable () -> Unit,
    canDelete: Boolean,
    onDelete: () -> Unit,
    onTimeout: (Int) -> Unit,
    onCustomTimeout: () -> Unit,
    onBan: () -> Unit,
    onBanWithReason: () -> Unit,
    modifier: Modifier = Modifier,
    penalty: Penalty? = null,
    onLiftPenalty: () -> Unit = {},
    lowTrust: LowTrust? = null,
    onLowTrust: ((LowTrust) -> Unit)? = null,
) {
    val timedOutUntil = (penalty as? Penalty.TimedOut)?.until ?: 0L
    // Ticks like the input's countdown, and the lengths come back once the timeout ran out.
    val timeoutLeft by produceState(secondsUntil(timedOutUntil), timedOutUntil) {
        // Another mod can time them out while the card is open.
        value = secondsUntil(timedOutUntil)
        while (value > 0) {
            delay(250)
            value = secondsUntil(timedOutUntil)
        }
    }
    val banned = penalty == Penalty.Banned
    Column(modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 16.dp)) {
        message()
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 16.dp)) {
            Icon(
                if (banned) Icons.Default.Lock else ImageVector.vectorResource(R.drawable.ic_timer),
                contentDescription = null,
                tint = if (banned || timeoutLeft > 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(22.dp),
            )
            Spacer(Modifier.width(10.dp))
            val heading = when {
                banned -> stringResource(R.string.user_card_banned)
                timeoutLeft > 0 -> stringResource(R.string.user_card_timed_out, timeLeft(timeoutLeft))
                else -> stringResource(R.string.action_timeout)
            }
            Text(heading, style = MaterialTheme.typography.titleMedium)
        }
        val lengths = if (banned || timeoutLeft > 0) {
            val lift = ImageVector.vectorResource(R.drawable.ic_lock_open)
            listOf(ButtonAction(if (banned) R.string.user_card_unban else R.string.user_card_lift_timeout, lift, onClick = onLiftPenalty))
        } else {
            TIMEOUTS.map { (label, seconds) -> ButtonAction(label) { onTimeout(seconds) } } +
                ButtonAction(R.string.timeout_custom, Icons.Default.Add, iconOnly = true, onClick = onCustomTimeout)
        }
        ConnectedButtons(lengths, tonal = true, modifier = Modifier.padding(top = 8.dp, bottom = 20.dp))
        // Less side padding than a button's default, so lock and "Bannen" still fit beside the pen
        // on a 360 dp phone with larger text.
        val padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (canDelete) {
                // "Nachricht löschen" does not fit half the row; the message is right above, and
                // TalkBack still reads the full name.
                val deleteDescription = stringResource(R.string.user_card_delete_message)
                FilledTonalButton(
                    onClick = onDelete,
                    shapes = ButtonDefaults.shapes(),
                    contentPadding = padding,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 56.dp)
                        .semantics { contentDescription = deleteDescription },
                ) {
                    Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.user_card_delete),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }
            }
            if (banned) return@Row
            val banColors = ButtonDefaults.buttonColors(
                containerColor = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
            )
            // More of the row than Delete, which has no pen beside it.
            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween), modifier = Modifier.weight(1.25f)) {
                val leading = ButtonGroupDefaults.connectedLeadingButtonShapes()
                val trailing = ButtonGroupDefaults.connectedTrailingButtonShapes()
                Button(
                    onClick = onBan,
                    shapes = ButtonShapes(leading.shape, leading.pressedShape),
                    colors = banColors,
                    contentPadding = padding,
                    modifier = Modifier.weight(1f).heightIn(min = 56.dp),
                ) {
                    Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.action_ban), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Button(
                    onClick = onBanWithReason,
                    shapes = ButtonShapes(trailing.shape, trailing.pressedShape),
                    colors = banColors,
                    contentPadding = padding,
                    modifier = Modifier.heightIn(min = 56.dp),
                ) {
                    Icon(
                        ImageVector.vectorResource(R.drawable.ic_edit_note),
                        contentDescription = stringResource(R.string.ban_with_reason),
                        modifier = Modifier.size(22.dp),
                    )
                }
            }
        }
        if (onLowTrust != null) LowTrustChoice(lowTrust, onLowTrust)
    }
}

/** The choice between off, monitored and restricted, with a line on what the chosen one does. */
@Composable
private fun LowTrustChoice(status: LowTrust?, onPick: (LowTrust) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 4.dp, top = 24.dp)) {
        Icon(
            ImageVector.vectorResource(R.drawable.ic_visibility),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(22.dp),
        )
        Spacer(Modifier.width(10.dp))
        Text(stringResource(R.string.low_trust_title), style = MaterialTheme.typography.titleMedium)
    }
    val choices = listOf(
        LowTrust.Off to R.string.low_trust_off,
        LowTrust.Monitored to R.string.low_trust_monitor,
        LowTrust.Restricted to R.string.low_trust_restrict,
    )
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        choices.forEachIndexed { i, (choice, label) ->
            SegmentedButton(
                selected = status == choice,
                onClick = { if (status != choice) onPick(choice) },
                shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                // "Einschränken" takes a third of a 360 dp phone's row; the check mark would cut it.
                icon = {},
            ) {
                // One word each, so a label that does not fit shrinks rather than breaks.
                val size = LocalTextStyle.current.fontSize
                Text(
                    stringResource(label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    autoSize = TextAutoSize.StepBased(minFontSize = size * 0.6f, maxFontSize = size),
                )
            }
        }
    }
    val hint = when (status) {
        LowTrust.Monitored -> R.string.low_trust_monitor_hint
        LowTrust.Restricted -> R.string.low_trust_restrict_hint
        else -> null
    }
    if (hint != null) {
        Text(
            stringResource(hint),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 4.dp, top = 8.dp),
        )
    }
}

/** Why Twitch or a mod flagged the author, below the name, where a mod sees it before anything else. */
@Composable
private fun SuspicionRow(suspicion: Suspicion) {
    val reasons = suspicionReasons(suspicion).ifEmpty { return }
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 16.dp, end = 16.dp, top = 8.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Icon(ImageVector.vectorResource(R.drawable.ic_visibility), contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(reasons, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

private fun secondsUntil(epochMillis: Long): Long =
    ((epochMillis - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)

private enum class CardTab(val label: Int, val icon: Int) {
    Message(R.string.user_card_tab_message, R.drawable.ic_chat),
    History(R.string.user_card_tab_history, R.drawable.ic_history),
    Moderate(R.string.user_card_tab_moderate, R.drawable.ic_shield),
}

/** The profile's bio below the header, in two lines at most; nothing where it is blank. */
@Composable
internal fun Bio(text: String) {
    if (text.isBlank()) return
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp),
    )
}

/** The profile picture large, over everything; nothing while [user] has none. */
@Composable
internal fun AvatarDialog(user: HelixUser?, name: String, imageLoader: ImageLoader, onDismiss: () -> Unit) {
    val url = user?.profileImageUrl?.takeIf { it.isNotEmpty() } ?: return
    // Twitch avatars are 300 px; larger would only blur.
    Dialog(onDismissRequest = onDismiss) {
        AsyncImage(
            model = url,
            contentDescription = stringResource(R.string.user_avatar, name),
            imageLoader = imageLoader,
            modifier = Modifier
                .size(300.dp)
                .clip(RoundedCornerShape(24.dp))
                .clickable(onClick = onDismiss),
        )
    }
}

@Composable
private fun SheetHandle(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(width = 32.dp, height = 4.dp)
            .clip(CircleShape)
            .background(color.copy(alpha = 0.6f)),
    )
}

/**
 * The banner with the ⋮ menu on it, and the profile picture reaching into it with name, badges,
 * login, account age and partner status beside it.
 */
@Composable
internal fun Header(
    login: String?,
    displayName: String?,
    /** ARGB, or null where they never picked one. */
    color: Int?,
    badges: List<Badge>,
    user: HelixUser?,
    style: ChatStyle,
    imageLoader: ImageLoader,
    menu: List<List<ButtonAction>>,
    onAvatar: () -> Unit,
    onBadgeHidden: (Badge, Boolean) -> Unit,
) {
    val nameColor = readableNameColor(color, login, style.dark, style.nameColors)
    Box(Modifier.fillMaxWidth()) {
        Banner(user?.profileImageUrl, nameColor, imageLoader)
        SheetHandle(Color.White, Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
        if (menu.isNotEmpty()) MoreMenu(menu, Modifier.align(Alignment.TopEnd).padding(4.dp))
        // Centred against the picture, but kept below the banner, where the text is readable.
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = BANNER_HEIGHT - AVATAR_OVERLAP),
        ) {
            AsyncImage(
                model = user?.profileImageUrl,
                contentDescription = null,
                imageLoader = imageLoader,
                modifier = Modifier
                    .size(AVATAR_SIZE + AVATAR_RING * 2)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .padding(AVATAR_RING)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable(enabled = !user?.profileImageUrl.isNullOrEmpty(), onClick = onAvatar),
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(top = AVATAR_OVERLAP)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = style.nameOf(login, displayName ?: login.orEmpty()),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = nameColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    badges.forEach { badge -> BadgeIcon(badge, badge.kind in style.hiddenBadges, imageLoader, onBadgeHidden) }
                }
                LoginAndAge(login, user, style.dark)
                when (user?.broadcasterType) {
                    "partner" -> R.string.user_partner
                    "affiliate" -> R.string.user_affiliate
                    else -> null
                }?.let {
                    Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** "@login · Account since …", the age marked while the account is new. */
@Composable
private fun LoginAndAge(login: String?, user: HelixUser?, dark: Boolean) {
    val created = user?.createdAt?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it) }.getOrNull() }
    val since = created?.let { stringResource(R.string.user_account_since, formatDate(it)) }
    if (login == null && since == null) return
    val isNew = created != null && Duration.between(created, Instant.now()) < NEW_ACCOUNT
    val newColor = if (dark) Color(0xFFFFC94D) else Color(0xFF8A6100)
    val text = buildAnnotatedString {
        if (login != null) append("@$login")
        if (since != null) {
            if (login != null) append(" · ")
            if (isNew) withStyle(SpanStyle(color = newColor, fontWeight = FontWeight.SemiBold)) { append(since) } else append(since)
        }
    }
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/**
 * Behind the header: a gradient of the profile picture's two main colours. Twitch's default
 * pictures, and the time until the picture is measured, show a gradient of the name colour.
 */
@Composable
private fun Banner(avatarUrl: String?, nameColor: Color, imageLoader: ImageLoader) {
    val hasOwnPicture = !avatarUrl.isNullOrEmpty() && "user-default-pictures" !in avatarUrl
    val colors = if (hasOwnPicture) avatarColors(avatarUrl, imageLoader) else null
    Box(
        Modifier
            .fillMaxWidth()
            .height(BANNER_HEIGHT)
            .background(Brush.linearGradient(colors?.toList() ?: listOf(lerp(nameColor, Color.Black, 0.45f), nameColor))),
    )
}

/** Null until the picture is loaded and measured. */
@Composable
private fun avatarColors(url: String?, imageLoader: ImageLoader): Pair<Color, Color>? {
    val context = LocalContext.current
    val colors by produceState<Pair<Color, Color>?>(null, url) {
        // A small copy is enough to tell the colours apart, and quick to read.
        val request = ImageRequest.Builder(context).data(url).size(48).allowHardware(false).build()
        val bitmap = (imageLoader.execute(request) as? SuccessResult)?.image?.toBitmap() ?: return@produceState
        value = withContext(Dispatchers.Default) {
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            AvatarColors.of(pixels)?.let { (a, b) -> Color(a) to Color(b) }
        }
    }
    return colors
}

/** One badge beside the name, as its picture only. Tapping names it and offers to hide its kind. */
@Composable
private fun BadgeIcon(badge: Badge, hidden: Boolean, imageLoader: ImageLoader, onHidden: (Badge, Boolean) -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    Box {
        AsyncImage(
            model = badgePicture(badge.url, badge.urlOnLight),
            contentDescription = badge.title,
            imageLoader = imageLoader,
            modifier = Modifier
                .padding(start = 6.dp)
                .size(20.dp)
                .alpha(if (hidden) 0.4f else 1f)
                .clip(RoundedCornerShape(4.dp))
                .badgeBackground(badge.background)
                .clickable { menuOpen = true },
        )
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            Text(
                badge.title,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (hidden) R.string.badge_show else R.string.badge_hide)) },
                onClick = { menuOpen = false; onHidden(badge, !hidden) },
            )
        }
    }
}

/** The private note below the name, or a quiet way to add one. Tapping either opens the editor. */
@Composable
internal fun NoteRow(note: String, onClick: () -> Unit) {
    val icon = ImageVector.vectorResource(R.drawable.ic_edit_note)
    if (note.isEmpty()) {
        TextButton(onClick = onClick, modifier = Modifier.padding(horizontal = 8.dp)) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.note_add))
        }
        return
    }
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().heightIn(min = 40.dp).padding(start = 16.dp, end = 16.dp, top = 8.dp),
    ) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Icon(icon, contentDescription = stringResource(R.string.note_title), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(note, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** The ⋮ button on the banner and its menu, in groups. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MoreMenu(groups: List<List<ButtonAction>>, modifier: Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        IconButton(
            onClick = { open = true },
            colors = IconButtonDefaults.iconButtonColors(containerColor = Color.Black.copy(alpha = 0.3f), contentColor = Color.White),
        ) {
            Icon(Icons.Default.MoreVert, contentDescription = stringResource(R.string.more_options))
        }
        DropdownMenuPopup(expanded = open, onDismissRequest = { open = false }) {
            groups.forEachIndexed { g, group ->
                if (g > 0) Spacer(Modifier.height(MenuDefaults.GroupSpacing))
                DropdownMenuGroup(shapes = MenuDefaults.groupShape(g, groups.size)) {
                    group.forEachIndexed { i, action ->
                        val color = if (action.danger) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                        DropdownMenuItem(
                            text = { Text(stringResource(action.label)) },
                            leadingIcon = action.icon?.let { { Icon(it, contentDescription = null) } },
                            shape = MenuDefaults.itemShape(i, group.size).shape,
                            colors = MenuDefaults.itemColors(textColor = color, leadingIconColor = color),
                            onClick = { open = false; action.onClick() },
                        )
                    }
                }
            }
        }
    }
}

/** The lengths Timeout offers, in seconds, with labels short enough for four in a row. */
private val TIMEOUTS = listOf(
    R.string.timeout_short_1m to 60,
    R.string.timeout_short_10m to 600,
    R.string.timeout_short_1h to 3_600,
    R.string.timeout_short_1d to 86_400,
)

/** The lengths Pin offers, in seconds; Twitch takes 30 to 1800, or none for the whole stream. */
private val PIN_LENGTHS = listOf(
    R.string.timeout_1m to 60,
    R.string.pin_5m to 300,
    R.string.pin_30m to 1_800,
    R.string.pin_until_stream_ends to null,
)

private fun formatDate(instant: Instant): String =
    instant.atZone(ZoneId.systemDefault()).toLocalDate().format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
