package me.lesh.chatter.ui.inbox

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.input.ImeAction
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import me.lesh.chatter.chat.excerptAround
import me.lesh.chatter.chat.searchWhispers
import me.lesh.chatter.chat.WhisperSearchResult
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.filled.Email
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.Dp
import coil3.compose.AsyncImage
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.chat.conversationWith
import me.lesh.chatter.chat.isDefaultPicture
import me.lesh.chatter.ui.FormSheet
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.outlined.Delete
import java.util.Date
import java.time.format.DateTimeFormatter
import java.time.ZoneId
import java.time.LocalDate
import java.time.Instant
import android.text.format.DateFormat
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.lerp
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.contentColorFor
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.chatterName
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.channels.ChannelAvatar
import me.lesh.chatter.ui.rememberPredictiveTransition
import me.lesh.chatter.ui.slideBetweenScreens
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.theme.isPureBlack
import me.lesh.chatter.ui.theme.readableNameColor
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.DrawnWhisper
import me.lesh.chatter.ui.chat.NicknameSheet
import me.lesh.chatter.ui.chat.NoteSheet
import me.lesh.chatter.ui.chat.PersonCardSheet
import me.lesh.chatter.ui.chat.rememberChatStyle
import android.content.ClipData
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.toClipEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.ui.blockByLogin
import me.lesh.chatter.ui.drawSaved
import me.lesh.chatter.ui.putSnippet
import me.lesh.chatter.ui.removeSnippet
import me.lesh.chatter.ui.setBlocked
import me.lesh.chatter.ui.setNickname
import me.lesh.chatter.ui.setNote
import me.lesh.chatter.ui.unsaveMessage

/**
 * Mentions, whispers and what the user saved, in three tabs. Unlike the chat buffers this keeps
 * them across restarts.
 */
@Composable
fun InboxScreen(
    vm: MainViewModel,
    onOpenMention: (InboxMention) -> Unit,
    /** Gets the channel and id of a saved message, to open its chat there. */
    onOpenSaved: (channel: String, id: String) -> Unit,
    /** Gets the login of someone whispered with, to open their chat. */
    onOpenChannel: (login: String) -> Unit,
    onBack: () -> Unit,
) {
    val mentions by vm.inboxMentions.collectAsStateWithLifecycle()
    val conversations by vm.whisperConversations.collectAsStateWithLifecycle()
    val mentionUnread by vm.mentionUnread.collectAsStateWithLifecycle()
    val whisperUnread by vm.whisperUnread.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val nicknames by vm.nicknames.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val target by vm.whisperTarget.collectAsStateWithLifecycle()
    val outbox by vm.outgoingWhispers.collectAsStateWithLifecycle()
    val pictures by vm.userPictures.collectAsStateWithLifecycle()
    val snippets by vm.snippets.collectAsStateWithLifecycle()
    val savedMessages by vm.savedMessages.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val hiddenEmotes by vm.hiddenEmotes.collectAsStateWithLifecycle()
    val emoteVersion by vm.emoteVersion.collectAsStateWithLifecycle()
    val globalEmoteVersion by vm.globalEmoteVersion.collectAsStateWithLifecycle()
    val blockedLogins by vm.blockedLogins.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val powerSave by vm.powerSaveMode.collectAsStateWithLifecycle()
    val saveData by vm.saveData.collectAsStateWithLifecycle()
    // As in the chat: the setting, battery saver and data saving all still the emotes.
    val savedLoader = if (settings.animatedEmotes && !powerSave && !saveData) vm.imageLoader else vm.staticImageLoader
    val style = rememberChatStyle(settings, nicknames, powerSave = powerSave, saveData = saveData, hiddenEmotes = hiddenEmotes)
    LaunchedEffect(mentions, conversations) {
        vm.requestPictures(mentions.map { it.login } + conversations.map { it.login })
    }
    val nameOf = { login: String, displayName: String -> chatterName(displayName, login, settings.nameStyle, nicknames[login.lowercase()]) }

    val pager = rememberPagerState { 3 }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var clearing by rememberSaveable { mutableStateOf<Int?>(null) }
    // The id of the snippet being changed, or NEW_SNIPPET; saveable, so a turn of the phone keeps
    // the sheet and its draft.
    var snippetSheet by rememberSaveable { mutableStateOf<String?>(null) }
    // Here rather than on the tab, so the search is still there on return from a conversation it opened.
    var whisperQuery by rememberSaveable { mutableStateOf<String?>(null) }
    var startingWhisper by rememberSaveable { mutableStateOf(false) }
    // Drawn only while the tab shows, and again once emotes arrive: a channel's lists may still
    // be loading when the inbox opens.
    val onSaved = pager.currentPage == INBOX_TAB_SAVED
    var drawnSaved by remember { mutableStateOf(emptyMap<String, ChatItem>()) }
    LaunchedEffect(savedMessages, onSaved, emoteVersion) {
        if (onSaved) drawnSaved = vm.drawSaved(savedMessages).associateBy { it.id }
    }
    val clipboard = LocalClipboard.current
    val fullText = pluralStringResource(R.plurals.snippets_full, SavedMessages.MAX_SNIPPETS, SavedMessages.MAX_SNIPPETS)
    val keptText = stringResource(R.string.snippet_kept)
    // Only a message turned into a snippet says so: one written in the sheet shows up right there.
    val putSnippet = { text: String, id: String?, fromMessage: Boolean ->
        scope.launch {
            if (!vm.putSnippet(text, id)) snackbar.showSnackbar(fullText)
            else if (fromMessage) snackbar.showSnackbar(keptText)
        }
        Unit
    }

    // Requested by a whisper notification, the shortcut or a user card.
    val requestedTab by vm.requestedInbox.collectAsStateWithLifecycle()
    LaunchedEffect(requestedTab) {
        val tab = requestedTab ?: return@LaunchedEffect
        pager.scrollToPage(tab)
        vm.requestedInbox.value = null
    }


    val page = target?.let { InboxPage.Chat(it) } ?: InboxPage.Lists
    rememberPredictiveTransition(
        current = page,
        backTo = InboxPage.Lists.takeIf { page is InboxPage.Chat },
        onBack = vm::closeWhisper,
        label = "inbox",
    ).AnimatedContent(transitionSpec = { slideBetweenScreens(forward = targetState is InboxPage.Chat) }) { shown ->
        when (shown) {
            InboxPage.Lists -> InboxContent(
                pager = pager,
                mentions = mentions,
                conversations = conversations,
                mentionUnread = mentionUnread,
                whisperUnread = whisperUnread,
                info = info,
                pictures = pictures,
                nameOf = nameOf,
                nicknames = nicknames,
                ownLogin = vm.ownLogin,
                imageLoader = vm.imageLoader,
                snackbar = snackbar,
                whisperQuery = whisperQuery,
                onWhisperQuery = { whisperQuery = it },
                onBack = onBack,
                onOpenMention = { mention ->
                    vm.markInboxRead(mention)
                    onOpenMention(mention)
                },
                onOpenConversation = { vm.openWhisper(it.login, it.userId, it.displayName) },
                onOpenWhisper = { conversation, whisper -> vm.openWhisper(conversation.login, conversation.userId, conversation.displayName, at = whisper.id) },
                // Guests cannot whisper, so they get no button to start one.
                onNewWhisper = { startingWhisper = true }.takeIf { vm.ownLogin.isNotEmpty() },
                onMarkAllRead = { tab -> if (tab == INBOX_TAB_MENTIONS) vm.markInboxRead() else vm.markWhispersRead() },
                onClear = { tab -> clearing = tab },
                savedTab = {
                    SavedList(
                        snippets = snippets,
                        messages = savedMessages,
                        drawn = drawnSaved,
                        style = style,
                        info = info,
                        imageLoader = savedLoader,
                        // When full, says so before anything is typed, not after.
                        onNewSnippet = {
                            if (snippets.size >= SavedMessages.MAX_SNIPPETS) scope.launch { snackbar.showSnackbar(fullText) }
                            else snippetSheet = NEW_SNIPPET
                        },
                        onEditSnippet = { snippetSheet = it.id },
                        actions = SavedMessageActions(
                            onCopy = { message ->
                                scope.launch { clipboard.setClipEntry(ClipData.newPlainText(null, message.text).toClipEntry()) }
                            },
                            onOpen = { message -> onOpenSaved(message.channel, message.id) },
                            onKeepAsSnippet = { message -> putSnippet(message.typed, null, true) },
                            onRemove = { message -> vm.unsaveMessage(message.id) },
                            canOpen = { message -> message.channel in channels },
                        ),
                    )
                },
            )
            is InboxPage.Chat -> {
                val with = shown.target
                val conversation = remember(conversations, with) { conversations.conversationWith(with.login, with.userId) }
                val login = conversation?.login ?: with.login
                val partner = WhisperPartner(login, conversation?.userId ?: with.userId)
                // The conversation leaving after another one opened must not clear that one.
                DisposableEffect(partner) {
                    vm.showingWhisperConversation(partner)
                    onDispose { vm.leftWhisperConversation(partner) }
                }
                // A conversation started by name has no row that asked for the picture yet.
                LaunchedEffect(login) { vm.requestPictures(listOf(login)) }
                val jump by vm.requestedWhisper.collectAsStateWithLifecycle()
                // Read as they arrive while the conversation is open.
                LaunchedEffect(conversation?.latest?.id) { conversation?.takeIf { it.unread > 0 }?.let(vm::markConversationRead) }
                val whispers = conversation?.whispers.orEmpty()
                // One Twitch accepted is the inbox's from then on, under the same id.
                val unsent = remember(outbox, whispers, partner) {
                    if (outbox.isEmpty()) emptyList()
                    else {
                        val kept = whispers.mapTo(HashSet()) { it.id }
                        outbox.filter { it.owner == vm.ownUserId && it.isTo(partner) && it.id !in kept }
                    }
                }
                val shown = remember(unsent, whispers) {
                    if (unsent.isEmpty()) whispers
                    else (unsent.map { it.asInboxWhisper() } + whispers).sortedByDescending { it.timestamp }
                }
                // What is new or changed is drawn, and all again once the emotes a whisper can show
                // change. A channel's emotes are not among them.
                var drawn by remember { mutableStateOf(emptyMap<String, DrawnWhisper>()) }
                var drawnWith by remember { mutableIntStateOf(-1) }
                LaunchedEffect(shown, globalEmoteVersion) {
                    drawn = vm.drawWhispers(shown, drawnBefore = if (drawnWith == globalEmoteVersion) drawn else emptyMap())
                    drawnWith = globalEmoteVersion
                }
                val displayName = conversation?.displayName ?: with.displayName
                val name = nameOf(login, displayName)
                var cardOpen by rememberSaveable(login) { mutableStateOf(false) }
                var nicknaming by rememberSaveable(login) { mutableStateOf(false) }
                var noting by rememberSaveable(login) { mutableStateOf(false) }
                WhisperChat(
                    name = name,
                    ownName = vm.ownDisplayName,
                    nameColor = readableNameColor(conversation?.color, login, isAppInDarkTheme()),
                    pictureUrl = pictures[login],
                    imageLoader = savedLoader,
                    messages = shown,
                    unsent = unsent,
                    drawn = drawn,
                    style = style,
                    snackbar = snackbar,
                    jumpTo = jump,
                    onJumped = { vm.requestedWhisper.value = null },
                    onBack = vm::closeWhisper,
                    onOpenUser = { cardOpen = true },
                    onDelete = {
                        conversation?.let(vm::clearConversation)
                        vm.closeWhisper()
                    },
                    onRetry = vm::retryWhisper,
                    onDeleteUnsent = vm::deleteUnsentWhisper,
                ) { background ->
                    WhisperInput(
                        vm, login, conversation?.userId ?: with.userId, name, whispers, savedLoader, background, snackbar,
                    )
                }
                if (cardOpen) {
                    PersonCardSheet(
                        login = login,
                        displayName = displayName,
                        color = conversation?.color,
                        style = style,
                        imageLoader = savedLoader,
                        profile = { vm.profileOf(login) },
                        blocked = login in blockedLogins,
                        note = notes[login].orEmpty(),
                        lastWhisper = whispers.firstOrNull { !it.outgoing }?.text.orEmpty(),
                        onBlock = vm::setBlocked,
                        onBlockLogin = vm::blockByLogin,
                        onNickname = { nicknaming = true },
                        onNote = { noting = true },
                        onOpenChannel = { onOpenChannel(login) },
                        onDismiss = { cardOpen = false },
                    )
                }
                if (nicknaming) {
                    NicknameSheet(
                        login = login,
                        currentNickname = nicknames[login].orEmpty(),
                        twitchName = displayName,
                        onSave = { vm.setNickname(login, it) },
                        onDismiss = { nicknaming = false },
                    )
                }
                if (noting) {
                    NoteSheet(
                        login = login,
                        currentNote = notes[login].orEmpty(),
                        onSave = { vm.setNote(login, it) },
                        onDismiss = { noting = false },
                    )
                }
            }
        }
    }

    snippetSheet?.let { editing ->
        val existing = snippets.firstOrNull { it.id == editing }
        SnippetSheet(
            snippet = existing,
            onSave = { text -> putSnippet(text, existing?.id, false) },
            onDelete = { existing?.let { vm.removeSnippet(it.id) } },
            onDismiss = { snippetSheet = null },
        )
    }
    if (startingWhisper) {
        NewWhisperSheet(
            conversations = conversations,
            knownChatters = vm::knownChatters,
            findUser = vm::findUser,
            pictures = pictures,
            requestPictures = vm::requestPictures,
            nameOf = nameOf,
            nicknames = nicknames,
            imageLoader = vm.imageLoader,
            onStart = { vm.openWhisper(it.login, it.userId, it.displayName) },
            onDismiss = { startingWhisper = false },
        )
    }
    clearing?.let { tab ->
        ClearInboxSheet(
            tab = tab,
            onConfirm = { if (tab == INBOX_TAB_MENTIONS) vm.clearInbox() else vm.clearWhispers() },
            onDismiss = { clearing = null },
        )
    }
}

/** [SnippetSheet]'s target while it writes a new snippet; no stored snippet has a blank id. */
private const val NEW_SNIPPET = ""

/** The tabs, or one whisper conversation over them. */
private sealed interface InboxPage {
    data object Lists : InboxPage
    data class Chat(val target: WhisperTarget) : InboxPage
}

/** The inbox as it looks, without the view model, so it can be shown with sample data. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun InboxContent(
    pager: PagerState,
    mentions: List<InboxMention>,
    conversations: List<WhisperConversation>,
    mentionUnread: Int,
    whisperUnread: Int,
    info: Map<String, ChannelInfo>,
    /** Profile picture URLs by lower-case login. */
    pictures: Map<String, String?>,
    nameOf: (login: String, displayName: String) -> String,
    /** By lower-case login, for the whisper search. */
    nicknames: Map<String, String>,
    /** Highlighted in the mentions. */
    ownLogin: String,
    imageLoader: ImageLoader,
    snackbar: SnackbarHostState,
    /** What the whispers tab is searched for; null while the search is closed, blank shows every conversation. */
    whisperQuery: String?,
    /** Gets null to close the search. */
    onWhisperQuery: (String?) -> Unit,
    onBack: () -> Unit,
    onOpenMention: (InboxMention) -> Unit,
    onOpenConversation: (WhisperConversation) -> Unit,
    /** Opens a conversation at a whisper the search found. */
    onOpenWhisper: (WhisperConversation, InboxWhisper) -> Unit,
    /** Null where no whisper can be sent, as for a guest. */
    onNewWhisper: (() -> Unit)?,
    /** Gets the tab in front, [INBOX_TAB_MENTIONS] or [INBOX_TAB_WHISPERS]; never [INBOX_TAB_SAVED]. */
    onMarkAllRead: (tab: Int) -> Unit,
    /** Asks to clear the tab in front; nothing is gone until [ClearInboxSheet] is confirmed. */
    onClear: (tab: Int) -> Unit,
    savedTab: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    // The bar's actions belong to the tab in front. Saved things are only removed one by one, since
    // each was kept on purpose.
    val tab = pager.currentPage
    val hasItems = when (tab) {
        INBOX_TAB_MENTIONS -> mentions.isNotEmpty()
        INBOX_TAB_WHISPERS -> conversations.isNotEmpty()
        else -> false
    }
    val hasUnread = when (tab) {
        INBOX_TAB_MENTIONS -> mentionUnread > 0
        INBOX_TAB_WHISPERS -> whisperUnread > 0
        else -> false
    }

    // The search covers the tabs, so it only ever belongs to the whispers.
    val searching = whisperQuery != null && tab == INBOX_TAB_WHISPERS
    // Back first closes the search, as in a messaging app, before it leaves the inbox.
    if (searching) {
        NavigationBackHandler(
            state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
            onBackCompleted = { onWhisperQuery(null) },
        )
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        snackbarHost = { MessagePillHost(snackbar) },
        floatingActionButton = {
            AnimatedVisibility(tab == INBOX_TAB_WHISPERS && !searching && onNewWhisper != null, enter = scaleIn() + fadeIn(), exit = scaleOut() + fadeOut()) {
                FloatingActionButton(onClick = { onNewWhisper?.invoke() }) {
                    Icon(Icons.Outlined.Edit, stringResource(R.string.new_whisper))
                }
            }
        },
        topBar = {
            if (searching) {
                WhisperSearchBar(whisperQuery.orEmpty(), onQuery = onWhisperQuery, onClose = { onWhisperQuery(null) })
            } else TopAppBar(
                title = { Text(stringResource(R.string.inbox_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (tab == INBOX_TAB_WHISPERS && conversations.isNotEmpty()) {
                        IconButton(onClick = { onWhisperQuery("") }) {
                            Icon(Icons.Default.Search, stringResource(R.string.inbox_whispers_search))
                        }
                    }
                    if (hasUnread) {
                        IconButton(onClick = { onMarkAllRead(pager.currentPage) }) {
                            Icon(painterResource(R.drawable.ic_done_all), stringResource(R.string.inbox_mark_all_read))
                        }
                    }
                    if (hasItems) {
                        IconButton(onClick = { onClear(pager.currentPage) }) {
                            Icon(Icons.Outlined.Delete, stringResource(R.string.inbox_clear))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            // No line under the tabs, like the channel tabs.
            if (!searching) InboxTabs(tab, mentionUnread, whisperUnread, onSelect = { scope.launch { pager.animateScrollToPage(it) } })
            HorizontalPager(pager, Modifier.weight(1f), userScrollEnabled = !searching) { page ->
                when (page) {
                    INBOX_TAB_MENTIONS -> MentionList(mentions, info, pictures, nameOf, ownLogin, imageLoader, onOpenMention)
                    INBOX_TAB_WHISPERS -> ConversationList(
                        conversations = conversations,
                        pictures = pictures,
                        nameOf = nameOf,
                        nicknames = nicknames,
                        imageLoader = imageLoader,
                        query = whisperQuery.orEmpty(),
                        // Room under the last row, so the button never covers it.
                        bottomPadding = if (onNewWhisper != null) FAB_CLEARANCE else 24.dp,
                        onOpen = onOpenConversation,
                        onOpenWhisper = onOpenWhisper,
                    )
                    else -> savedTab()
                }
            }
        }
    }
}

/** Clearing a tab cannot be undone, so it asks first. */
@Composable
internal fun ClearInboxSheet(tab: Int, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    FormSheet(
        title = stringResource(if (tab == INBOX_TAB_MENTIONS) R.string.inbox_clear_mentions_title else R.string.inbox_clear_whispers_title),
        text = stringResource(R.string.inbox_clear_text),
        confirmLabel = stringResource(R.string.inbox_clear_confirm),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
        destructive = true,
    )
}

@Composable
internal fun InboxTab(label: Int, unread: Int, selected: Boolean, onClick: () -> Unit) {
    Tab(
        selected = selected,
        onClick = onClick,
        unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        text = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(label), style = MaterialTheme.typography.titleSmall)
                if (unread > 0) UnreadCount(unread, selected)
            }
        },
    )
}

/** Beside the tab name, not over it like a badge, which covered the name's last letters. */
@Composable
private fun UnreadCount(count: Int, selected: Boolean) {
    val container = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer
    val description = pluralStringResource(R.plurals.inbox_unread, count, count)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .heightIn(min = 20.dp)
            .widthIn(min = 20.dp)
            .clip(CircleShape)
            .background(container)
            .padding(horizontal = 6.dp)
            .clearAndSetSemantics { contentDescription = description },
    ) {
        Text(
            if (count > 99) "99+" else count.toString(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = contentColorFor(container),
        )
    }
}

@Composable
private fun MentionList(
    mentions: List<InboxMention>,
    info: Map<String, ChannelInfo>,
    pictures: Map<String, String?>,
    nameOf: (login: String, displayName: String) -> String,
    ownLogin: String,
    imageLoader: ImageLoader,
    onOpen: (InboxMention) -> Unit,
) {
    if (mentions.isEmpty()) {
        EmptyTab(
            icon = painterResource(R.drawable.ic_alternate_email),
            title = stringResource(R.string.inbox_empty),
            hint = if (ownLogin.isEmpty()) stringResource(R.string.inbox_empty_hint)
            else stringResource(R.string.inbox_empty_hint_named, ownLogin),
        )
        return
    }
    val ownChannel = stringResource(R.string.inbox_own_channel)
    // The accent marks what is new: in a read mention the name is only bold.
    val newHighlight = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    val readHighlight = SpanStyle(fontWeight = FontWeight.SemiBold)
    val dark = isAppInDarkTheme()
    DayList(mentions, InboxMention::timestamp, InboxMention::id) { mention ->
        val name = nameOf(mention.login, mention.displayName)
        val inOwnChannel = mention.login.equals(mention.channel, ignoreCase = true)
        InboxRow(
            name = name,
            place = if (inOwnChannel) ownChannel
            else stringResource(R.string.inbox_in_channel, info[mention.channel]?.displayName ?: mention.channel),
            text = remember(mention.text, ownLogin, mention.read, newHighlight) {
                highlightName(mention.text, ownLogin, if (mention.read) readHighlight else newHighlight)
            },
            timestamp = mention.timestamp,
            read = mention.read,
            avatar = { tile ->
                PersonAvatar(name, readableNameColor(null, mention.login, dark), pictures[mention.login.lowercase()], imageLoader) {
                    // Who wrote it first, then where; their own channel would show the same picture twice.
                    if (!inOwnChannel) CornerBadge(tile) { ChannelBadge(info[mention.channel], mention.channel, imageLoader) }
                }
            },
            onClick = { onOpen(mention) },
        )
    }
}

/**
 * One row per person, like a messaging app's list of chats. While [query] is not blank, the people
 * and whispers it found take the list's place.
 */
@Composable
private fun ConversationList(
    conversations: List<WhisperConversation>,
    pictures: Map<String, String?>,
    nameOf: (login: String, displayName: String) -> String,
    nicknames: Map<String, String>,
    imageLoader: ImageLoader,
    query: String,
    bottomPadding: Dp,
    onOpen: (WhisperConversation) -> Unit,
    onOpenWhisper: (WhisperConversation, InboxWhisper) -> Unit,
) {
    if (conversations.isEmpty()) {
        Box(Modifier.fillMaxSize()) {
            EmptyTab(
                icon = rememberVectorPainter(Icons.Filled.Email),
                title = stringResource(R.string.inbox_whispers_empty),
                hint = stringResource(R.string.inbox_whispers_empty_hint),
            )
            WhisperHistoryNote(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(bottom = 24.dp))
        }
        return
    }
    val row: @Composable (WhisperConversation) -> Unit = { conversation ->
        ConversationRow(conversation, pictures, nameOf, imageLoader) { onOpen(conversation) }
    }
    if (query.isBlank()) {
        // Each person once, so day headings would only cut the list into ones and twos.
        DayList(
            conversations,
            { it.latest.timestamp },
            WhisperConversation::key,
            byDay = false,
            bottomPadding = bottomPadding,
            footer = { WhisperHistoryNote(Modifier.fillMaxWidth().padding(top = 16.dp)) },
            row = row,
        )
    } else {
        WhisperSearchResults(conversations, query, nicknames, pictures, nameOf, imageLoader, bottomPadding, row, onOpenWhisper)
    }
}

@Composable
private fun ConversationRow(
    conversation: WhisperConversation,
    pictures: Map<String, String?>,
    nameOf: (login: String, displayName: String) -> String,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    val name = nameOf(conversation.login, conversation.displayName)
    val latest = conversation.latest
    val you = stringResource(R.string.inbox_you)
    InboxRow(
        name = name,
        place = null,
        text = remember(latest.id, you) { withSender(latest, you, AnnotatedString(latest.text)) },
        timestamp = latest.timestamp,
        time = shortWhen(latest.timestamp),
        read = conversation.unread == 0,
        unreadCount = conversation.unread,
        avatar = { PersonAvatar(name, readableNameColor(conversation.color, conversation.login, isAppInDarkTheme()), pictures[conversation.login], imageLoader) },
        onClick = onClick,
    )
}

/** [text] after "You: " where the user sent [whisper], as a messaging app's list marks its own. */
private fun withSender(whisper: InboxWhisper, you: String, text: AnnotatedString): AnnotatedString =
    if (!whisper.outgoing) text else buildAnnotatedString {
        withStyle(SpanStyle(fontWeight = FontWeight.Medium)) { append(you) }
        append(": ")
        append(text)
    }

/**
 * The top bar while the whispers are searched: back closes the search, the field takes the focus
 * when it opens empty.
 */
@Composable
private fun WhisperSearchBar(query: String, onQuery: (String) -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    // Not on the way back from a conversation the search opened; the keyboard would cover the results.
    LaunchedEffect(Unit) { if (query.isEmpty()) focus.requestFocus() }
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
            TextField(
                value = query,
                onValueChange = onQuery,
                placeholder = { Text(stringResource(R.string.inbox_whispers_search)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
                modifier = Modifier.weight(1f).focusRequester(focus),
            )
            if (query.isNotEmpty()) {
                IconButton(onClick = { onQuery("") }) { Icon(Icons.Default.Close, stringResource(R.string.settings_search_clear)) }
            }
        }
    }
}

/**
 * The people whose name matches [query], then the whispers that contain it, newest first, the
 * match marked. A whisper opens its conversation scrolled to it.
 */
@Composable
private fun WhisperSearchResults(
    conversations: List<WhisperConversation>,
    query: String,
    nicknames: Map<String, String>,
    pictures: Map<String, String?>,
    nameOf: (login: String, displayName: String) -> String,
    imageLoader: ImageLoader,
    bottomPadding: Dp,
    conversationRow: @Composable (WhisperConversation) -> Unit,
    onOpenWhisper: (WhisperConversation, InboxWhisper) -> Unit,
) {
    // Off the main thread, after a pause in typing: one letter is found in thousands of whispers.
    // The query comes along, so the rows mark what was searched for while the next search waits.
    val search by produceState<Pair<String, WhisperSearchResult>?>(null, conversations, query, nicknames) {
        if (value != null) delay(SEARCH_DELAY_MS)
        value = query to withContext(Dispatchers.Default) { searchWhispers(conversations, query, nicknames) }
    }
    val (searched, result) = search ?: return
    if (result.isEmpty) {
        Text(
            stringResource(R.string.inbox_search_none),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 32.dp),
        )
        return
    }
    val you = stringResource(R.string.inbox_you)
    val match = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
    val dark = isAppInDarkTheme()
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding),
        modifier = Modifier.fillMaxSize(),
    ) {
        if (result.people.isNotEmpty()) {
            item(key = "people", contentType = "heading") { SectionHeading(stringResource(R.string.inbox_search_conversations)) }
            tiles(result.people, { "person-" + it.key }, conversationRow)
        }
        if (result.whispers.isNotEmpty()) {
            item(key = "whispers", contentType = "heading") { SectionHeading(stringResource(R.string.inbox_search_whispers)) }
            tiles(result.whispers, { "whisper-" + it.whisper.id }) { (conversation, whisper) ->
                val name = nameOf(conversation.login, conversation.displayName)
                InboxRow(
                    name = name,
                    place = null,
                    text = remember(whisper.id, searched, you, match) {
                        val excerpt = excerptAround(whisper.text, searched)
                        withSender(whisper, you, highlightAll(excerpt, searched.trim(), match))
                    },
                    timestamp = whisper.timestamp,
                    time = shortWhen(whisper.timestamp),
                    // Found, not new: whether it was read shows in the conversation's own row.
                    read = true,
                    avatar = { PersonAvatar(name, readableNameColor(conversation.color, conversation.login, dark), pictures[conversation.login], imageLoader) },
                    onClick = { onOpenWhisper(conversation, whisper) },
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 16.dp, top = 20.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/** Long enough for a pause in typing; a search of thousands of whispers takes a few milliseconds. */
private const val SEARCH_DELAY_MS = 150L

/** [text] with every place it contains [query] in [style], case ignored. */
internal fun highlightAll(text: String, query: String, style: SpanStyle): AnnotatedString {
    if (query.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        var at = text.indexOf(query, ignoreCase = true)
        while (at >= 0) {
            addStyle(style, at, at + query.length)
            at = text.indexOf(query, at + query.length, ignoreCase = true)
        }
    }
}

/**
 * [entries], newest first, as tiles under a heading for each day: strong outer corners and slight
 * ones between, like the settings, so a day reads as one block. Without [byDay], one block.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun <T> DayList(
    entries: List<T>,
    timestamp: (T) -> Long,
    key: (T) -> String,
    byDay: Boolean = true,
    bottomPadding: Dp = 24.dp,
    footer: (@Composable () -> Unit)? = null,
    row: @Composable (T) -> Unit,
) {
    val zone = remember { ZoneId.systemDefault() }
    val days = remember(entries, byDay) {
        if (byDay) entries.groupBy { Instant.ofEpochMilli(timestamp(it)).atZone(zone).toLocalDate() }
        else mapOf(null to entries)
    }
    val today = LocalDate.now(zone)
    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = if (byDay) 0.dp else 16.dp, bottom = bottomPadding),
        modifier = Modifier.fillMaxSize(),
    ) {
        days.forEach { (day, onDay) ->
            if (day != null) stickyHeader(key = "day-$day", contentType = "day") { DayHeading(day, today) }
            tiles(onDay, key, row)
        }
        if (footer != null) item(key = "footer", contentType = "footer") { footer() }
    }
}

/** [entries] as one block of tiles: strong outer corners, slight ones between. */
private fun <T> LazyListScope.tiles(entries: List<T>, key: (T) -> String, row: @Composable (T) -> Unit) {
    itemsIndexed(entries, key = { _, entry -> key(entry) }, contentType = { _, _ -> "row" }) { i, entry ->
        val top = if (i == 0) OUTER_CORNER else INNER_CORNER
        val bottom = if (i == entries.lastIndex) OUTER_CORNER else INNER_CORNER
        Box(
            Modifier
                .animateItem()
                .padding(bottom = if (i == entries.lastIndex) 0.dp else 2.dp)
                .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)),
        ) { row(entry) }
    }
}

/**
 * When something came, as short as a list row allows: the time today, then "Gestern", the weekday
 * within a week, and the date after that.
 */
@Composable
internal fun shortWhen(timestamp: Long): String {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    val yesterday = stringResource(R.string.inbox_yesterday)
    return remember(timestamp, today, locale, yesterday) {
        val day = Instant.ofEpochMilli(timestamp).atZone(zone).toLocalDate()
        val skeleton = when {
            day == today -> return@remember DateFormat.getTimeFormat(context).format(Date(timestamp))
            day == today.minusDays(1) -> return@remember yesterday
            day.isAfter(today.minusDays(7)) -> "EEE"
            day.year == today.year -> "dM"
            else -> "dMyy"
        }
        day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale))
    }
}

/** "Heute", "Gestern" or the weekday and date. */
@Composable
internal fun dayLabel(day: LocalDate, today: LocalDate): String = when (day) {
    today -> stringResource(R.string.inbox_today)
    today.minusDays(1) -> stringResource(R.string.inbox_yesterday)
    else -> {
        val locale = LocalConfiguration.current.locales[0]
        val skeleton = if (day.year == today.year) "EEEEdMMMM" else "EEEEdMMMMyyyy"
        remember(day, locale) {
            day.format(DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale))
        }
    }
}

@Composable
private fun DayHeading(day: LocalDate, today: LocalDate) {
    Text(
        dayLabel(day, today),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(start = 16.dp, top = 20.dp, bottom = 8.dp)
            .semantics { heading() },
    )
}

/**
 * A chatter's profile picture over their initial, which shows until it loads and stays where there
 * is none. [corner] sits at the bottom right, overlapping the edge.
 */
@Composable
internal fun PersonAvatar(
    name: String,
    color: Color,
    pictureUrl: String?,
    imageLoader: ImageLoader,
    size: Dp = AVATAR_SIZE,
    corner: @Composable BoxScope.() -> Unit = {},
) {
    Box(Modifier.size(size)) {
        InitialAvatar(name, color, size)
        if (pictureUrl != null) {
            AsyncImage(
                model = pictureUrl,
                contentDescription = null,
                imageLoader = imageLoader,
                modifier = Modifier.size(size).clip(CircleShape),
            )
        }
        corner()
    }
}

/**
 * The channel's picture at badge size. Twitch's default picture would be the loudest thing in the
 * row and look like an account icon, so such a channel gets its initial, quietly.
 */
@Composable
private fun ChannelBadge(info: ChannelInfo?, login: String, imageLoader: ImageLoader) {
    val url = info?.avatarUrl
    if (url != null && !isDefaultPicture(url)) {
        ChannelAvatar(info, imageLoader, CORNER_BADGE_SIZE, showLive = false)
        return
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(CORNER_BADGE_SIZE)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Text(
            (info?.displayName ?: login).take(1).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** A small round picture at the corner of an avatar, ringed in [ring] so it stands off the one below. */
@Composable
private fun BoxScope.CornerBadge(ring: Color, picture: @Composable () -> Unit) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .offset(x = 4.dp, y = 4.dp)
            .size(CORNER_BADGE_SIZE + 4.dp)
            .clip(CircleShape)
            .background(ring),
    ) { picture() }
}

/**
 * Whispers have no picture; the sender's initial in their color stands in. The letter leans towards
 * the text color, since a name color is tuned for the screen background, not for its own tint.
 */
@Composable
internal fun InitialAvatar(name: String, color: Color, size: Dp = AVATAR_SIZE) {
    val onSurface = MaterialTheme.colorScheme.onSurface
    val base = if (color == Color.Unspecified) onSurface else color
    // Dark name colors sit closer to their own dark tint, so they need more of the text color.
    val towardsText = if (isAppInDarkTheme()) 0.45f else 0.35f
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(base.copy(alpha = 0.18f))
            // The name follows right beside it; the letter would only repeat its first sound.
            .clearAndSetSemantics {},
    ) {
        Text(
            name.take(1).uppercase(),
            style = if (size >= 64.dp) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = lerp(base, onSurface, towardsText),
        )
    }
}

/**
 * One mention or whisper. Unread rows are tinted and bold, with a dot beside the text; read ones step
 * back to grey text, so the new ones stand out without a band or a line between rows. The channel
 * gets a line of its own, so a long name can never push it out.
 */
@Composable
private fun InboxRow(
    name: String,
    /** Where it was said, under the name; null for whispers. */
    place: String?,
    text: AnnotatedString,
    timestamp: Long,
    read: Boolean,
    /** Gets the tile's color, for a ring that cuts a corner badge free. */
    avatar: @Composable (tile: Color) -> Unit,
    onClick: () -> Unit,
    /** Instead of the clock time, where rows span more than a day. */
    time: String? = null,
    /** Shown instead of the dot where it says more, as for a conversation. */
    unreadCount: Int = 0,
) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val clock = time ?: remember(timestamp) { DateFormat.getTimeFormat(context).format(Date(timestamp)) }
    val unreadTint = when {
        colors.isPureBlack -> UNREAD_TINT_BLACK
        isAppInDarkTheme() -> UNREAD_TINT_DARK
        else -> UNREAD_TINT_LIGHT
    }
    val unreadState = stringResource(R.string.inbox_unread_state)
    val tile = if (read) colors.surfaceContainer else lerp(colors.surfaceContainer, colors.primaryContainer, unreadTint)
    Row(
        Modifier
            .fillMaxWidth()
            .background(tile)
            .clickable(onClick = onClick)
            .semantics { if (!read) stateDescription = unreadState }
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        avatar(tile)
        Column(Modifier.weight(1f).padding(start = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (read) FontWeight.Medium else FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    clock,
                    style = MaterialTheme.typography.labelMedium,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.padding(start = 12.dp),
                )
            }
            if (place != null) {
                Text(
                    place,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Row(Modifier.padding(top = 4.dp)) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (read) colors.onSurfaceVariant else colors.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                when {
                    unreadCount > 0 -> Box(Modifier.padding(start = 12.dp, top = 1.dp)) { UnreadCount(unreadCount, selected = true) }
                    !read -> Box(
                        Modifier
                            .padding(start = 12.dp, top = 6.dp)
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(colors.primary),
                    )
                }
            }
        }
    }
}

/** [text] with every mention of [login], with or without the @, in [style]. */
internal fun highlightName(text: String, login: String, style: SpanStyle): AnnotatedString {
    if (login.isEmpty()) return AnnotatedString(text)
    val name = Regex("(?<![\\w@])@?${Regex.escape(login)}(?!\\w)", RegexOption.IGNORE_CASE)
    return buildAnnotatedString {
        append(text)
        name.findAll(text).forEach { addStyle(style, it.range.first, it.range.last + 1) }
    }
}

private val AVATAR_SIZE = 44.dp

/** A floating button's height and margin, and a little air above it. */
private val FAB_CLEARANCE = 88.dp
private val CORNER_BADGE_SIZE = 20.dp
internal val EMPTY_PICTURE_SIZE = 88.dp
internal val OUTER_CORNER = 24.dp
internal val INNER_CORNER = 4.dp

/**
 * How far an unread tile leans towards the accent: enough to find it, not a coloured band. Dark
 * themes need less, since their accent container is far more saturated than the tiles around it.
 */
private const val UNREAD_TINT_LIGHT = 0.28f
private const val UNREAD_TINT_DARK = 0.13f

/** Pure black tiles are a step darker, so the same tint would hardly show on them. */
private const val UNREAD_TINT_BLACK = 0.24f

/** A picture of what would be here, and one line on how it gets here. */
@Composable
internal fun EmptyTab(icon: Painter, title: String, hint: String) {
    EmptyTab(title, hint) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(EMPTY_PICTURE_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(40.dp))
        }
    }
}

/** Like the other, with [picture] in place of an icon, such as the person a chat is with. */
@Composable
internal fun EmptyTab(title: String, hint: String, picture: @Composable () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        // A little above the middle, where the eye lands first.
        modifier = Modifier.fillMaxSize().padding(start = 32.dp, end = 32.dp, bottom = 64.dp),
    ) {
        picture()
        Text(
            title,
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 24.dp).semantics { heading() },
        )
        Text(
            hint,
            // Balanced lines, rather than a full first line and a stub.
            style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Paragraph),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 300.dp).padding(top = 8.dp),
        )
    }
}
