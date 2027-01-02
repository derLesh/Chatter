package me.lesh.chatter.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.ImageLoader
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.R
import me.lesh.chatter.ai.ModelState
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRestriction
import me.lesh.chatter.chat.Penalty
import me.lesh.chatter.chat.Raid
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.service.ChatService
import me.lesh.chatter.settings.ChannelOrder
import me.lesh.chatter.settings.TapAction
import me.lesh.chatter.ui.channels.ChannelPages
import me.lesh.chatter.ui.channels.ChannelTabBar
import me.lesh.chatter.ui.channels.ChannelTopBar
import me.lesh.chatter.ui.channels.NoChannels
import me.lesh.chatter.ui.channels.readingEntries
import me.lesh.chatter.ui.chat.ChannelMark
import me.lesh.chatter.ui.chat.ChatActivity
import me.lesh.chatter.ui.chat.ChatList
import me.lesh.chatter.ui.chat.DimUntilTouched
import me.lesh.chatter.ui.chat.GuestBar
import me.lesh.chatter.ui.chat.InputBar
import me.lesh.chatter.ui.chat.KeptPicturesHint
import me.lesh.chatter.ui.chat.LocalImageViewer
import me.lesh.chatter.ui.chat.LocalLinkTabShowing
import me.lesh.chatter.ui.chat.MessageGesture
import me.lesh.chatter.ui.chat.PinnedBar
import me.lesh.chatter.ui.chat.SavedTexts
import me.lesh.chatter.ui.chat.SendLater
import me.lesh.chatter.ui.chat.noteTouches
import me.lesh.chatter.ui.chat.rememberChatGestureLabels
import me.lesh.chatter.ui.chat.rememberChatStyle
import me.lesh.chatter.ui.chat.rememberEmoteFrameRate
import me.lesh.chatter.ui.chat.screenOnWhileChatMoves
import me.lesh.chatter.ui.chat.showingDeletedIn
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.RaidOffer
import me.lesh.chatter.ui.pill.RaidPill
import me.lesh.chatter.ui.pill.showPill
import me.lesh.chatter.ui.search.SearchHint
import me.lesh.chatter.ui.update.PlayUpdateHint
import java.io.File
import java.io.IOException
import kotlin.math.abs

@Composable
fun MainScreen(vm: MainViewModel, onInbox: () -> Unit, onSettings: () -> Unit, onOpenChannel: (String) -> Unit) {
    val channels by vm.channels.collectAsStateWithLifecycle()
    val sortedPages by vm.sortedPages.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val unread by vm.unreadMentions.collectAsStateWithLifecycle()
    val withNews by vm.channelsWithNews.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    // Guests have no input, no service and no notifications to allow.
    val auth by vm.authState.collectAsStateWithLifecycle()
    val guest = auth is AuthState.Guest
    val active by vm.activePage.collectAsStateWithLifecycle()
    val activeGroup = active?.let { groups[it] }
    // The channel the title bar's chat modes and role describe; a combined chat has several.
    val activeChannel = active?.takeIf { activeGroup == null }
    val hiddenUnread by vm.hiddenUnread.collectAsStateWithLifecycle()
    val roomStates by vm.roomStates.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    val subscribed by vm.subscribedChannels.collectAsStateWithLifecycle()
    val penalties by vm.penalties.collectAsStateWithLifecycle()
    val nicknames by vm.nicknames.collectAsStateWithLifecycle()
    val blockedLogins by vm.blockedLogins.collectAsStateWithLifecycle()
    val hiddenEmotes by vm.hiddenEmotes.collectAsStateWithLifecycle()
    val hiddenBadges by vm.hiddenBadgeKinds.collectAsStateWithLifecycle()
    val rewardNames by vm.rewardNames.collectAsStateWithLifecycle()
    val inboxUnread by vm.inboxUnread.collectAsStateWithLifecycle()
    val update by vm.availableUpdate.collectAsStateWithLifecycle()
    val playUpdate by vm.playUpdate.collectAsStateWithLifecycle()
    val recap by vm.featuredRecap.collectAsStateWithLifecycle()
    val sharedChats by vm.sharedChats.collectAsStateWithLifecycle()
    val chatPartners by vm.chatPartners.collectAsStateWithLifecycle()
    val pins by vm.pins.collectAsStateWithLifecycle()
    // Registered here rather than in each input: after Android ends the app while the camera or
    // the picker is open, the result comes back to whatever registered it, and the conversation
    // sheet's input is not brought back.
    val pick = pickPicture(vm)
    val take = takePhoto(vm)
    // Kept, so the inputs can skip the recompositions every new message brings.
    val pictures = remember(pick, take) { PictureSources(pick, take) }
    val jump by vm.requestedMessage.collectAsStateWithLifecycle()
    val search by vm.chatSearch.session.collectAsStateWithLifecycle()
    val modChannels by vm.modChannels.collectAsStateWithLifecycle()
    val partnerMarks = remember(chatPartners) {
        chatPartners.mapValues { (_, p) -> ChannelMark(p.avatarUrl, p.displayName) }
    }
    // The nameable Shared Chat partners of the channel on screen; null if it shares with nobody.
    val sharedWith = activeChannel?.let { sharedChats[it] }?.map { id ->
        chatPartners[id]?.displayName ?: info.values.firstOrNull { it.id == id }?.displayName
    }?.filterNotNull()

    // What may keep the user from writing where the next message goes, shown in the input.
    val restriction = vm.sendChannel?.let { ch -> SendLimits.restriction(roomStates[ch], roles[ch], ch in subscribed) }
    val penalty = vm.sendChannel?.let { penalties[it] }

    val context = LocalContext.current
    // Not context.resources: only this follows configuration changes, so a snackbar after a
    // language switch uses the new language.
    val resources = LocalResources.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    OfferUndo(vm, snackbar)
    // One page per channel, or many with the channels repeating so swiping wraps around. Only the
    // settings can change that, and opening them removes this screen from composition, so the pager
    // is always created with the current mode.
    val anchor = remember { PageAnchor(sortedPages, ChannelPages(sortedPages.size, settings.carouselChannels)) }
    // Opening the settings recreates the pager, so it starts at the channel the user was on.
    val pagerState = rememberPagerState(initialPage = anchor.pages.pageOf(anchor.keys.indexOf(active).coerceAtLeast(0))) { anchor.pages.count }
    // The pager's pages: channels and combined chats. A new order waits for the end of a swipe, which
    // would otherwise go on to another channel than the one coming into view.
    val waits = sortedPages != anchor.keys && sortedPages.size == anchor.keys.size &&
        pagerState.isScrollInProgress && sortedPages.toSet() == anchor.keys.toSet()
    val pageKeys = if (waits) anchor.keys else sortedPages
    var movedTo: Int? = null
    if (anchor.keys != pageKeys || anchor.pages.carousel != settings.carouselChannels) {
        // Not read-observed: the page is only needed here, and reading it would recompose the
        // whole screen on every swipe.
        val page = Snapshot.withoutReadObservation { pagerState.currentPage }
        val previous = anchor.pages
        anchor.pages = previous.follow(anchor.keys, pageKeys, page, settings.carouselChannels)
        movedTo = anchor.pages.pageAfter(previous, anchor.keys, pageKeys, page).takeIf { it != page }
        anchor.keys = pageKeys
    }
    val pages = anchor.pages
    // The pager finds a moved channel by its key only when it is laid out. The effects below run
    // earlier and would open, and mark as read, whatever channel took the old page.
    DisposableEffect(pageKeys, pages) {
        movedTo?.let(pagerState::requestScrollToPage)
        onDispose { }
    }

    val sheets = rememberChatSheetState()
    val imageViewer = LocalImageViewer.current
    // Called before the page changes, as the conversation shares the input of the page it was opened on.
    val uncoverChat = {
        if (sheets.threadOf != null) vm.leaveConversation()
        sheets.closeMessageSheets()
        vm.closeCatchUp()
        imageViewer?.close()
    }
    val account = (auth as? AuthState.LoggedIn)?.account
    LaunchedEffect(account) {
        sheets.useAccount(account?.userId)
        vm.moderation.account = account
    }

    val modelState by vm.onDeviceModel.collectAsStateWithLifecycle()
    val canCatchUp = settings.catchUpSummary && modelState == ModelState.Ready

    // Animated emotes are the most expensive part of the screen; battery saver and data saving
    // still them like the setting does, and also stop linked images (see rememberChatStyle).
    val powerSave by vm.powerSaveMode.collectAsStateWithLifecycle()
    val glidePaused by vm.glideWatch.paused.collectAsStateWithLifecycle()
    val saveData by vm.saveData.collectAsStateWithLifecycle()
    val loader = if (settings.animatedEmotes && !powerSave && !saveData) vm.imageLoader else vm.staticImageLoader
    // An idle chat next to a stream keeps animating, at a lower frame rate.
    val activity = remember { ChatActivity() }
    val emoteFrameRate = rememberEmoteFrameRate(activity, settings.slowIdleEmotes)
    val swipeReplies = settings.swipeReplies && !guest
    val messageTap = settings.tapOnMessage(guest)
    val style = rememberChatStyle(
        settings, nicknames, rewardNames, powerSave, saveData, emoteFrameRate, hiddenEmotes, hiddenBadges,
        rememberChatGestureLabels(settings, guest),
        blockedLogins,
        swipeReplies,
    )
    val chatStyle = style.showingDeletedIn(modChannels, settings)

    // Only while the chat is on screen, and unless asked otherwise only while it moves: someone
    // asleep next to an ended stream should not have the display on until the battery is empty.
    val view = LocalView.current
    val shownChat = remember(active) { active?.let(vm::chat) }
    LaunchedEffect(lifecycleOwner, settings.keepScreenOn, settings.keepScreenOnWhenQuiet, shownChat) {
        when {
            !settings.keepScreenOn || shownChat == null -> view.keepScreenOn = false
            settings.keepScreenOnWhenQuiet -> view.keepScreenOn = true
            // Watching the chat while stopped would keep its messages built in the background.
            else -> lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                screenOnWhileChatMoves(shownChat, activity.touches).collect { view.keepScreenOn = it }
            }
        }
    }
    DisposableEffect(view) {
        onDispose { view.keepScreenOn = false }
    }

    // Keeps the chat service and connection running while there are channels. Profiling builds run
    // it for a guest too; see ChatService.
    LifecycleStartEffect(channels.isNotEmpty(), guest) {
        if (channels.isNotEmpty() && (!guest || BuildConfig.PROFILING)) ChatService.start(context)
        onStopOrDispose { }
    }

    // Only for the channel on screen, and only while the app is in front: Twitch announces no pin,
    // so this asks every minute.
    val pinChannel = activeChannel?.takeIf { it in modChannels }
    LaunchedEffect(lifecycleOwner, pinChannel) {
        val channel = pinChannel ?: return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { vm.followPin(channel) }
    }

    // Each time the chat comes on screen; the repository limits it to once a day.
    LifecycleStartEffect(Unit) {
        vm.checkForUpdate()
        onStopOrDispose { }
    }

    val haptics = LocalHapticFeedback.current
    val focusManager = LocalFocusManager.current
    val leaving = LocalScreenLeaving.current
    val arriving = LocalScreenArriving.current
    LaunchedEffect(resources, settings.haptics, leaving) {
        if (leaving) return@LaunchedEffect
        vm.messages.collect { message ->
            if (settings.haptics && message.tone.isProblem) haptics.performHapticFeedback(HapticFeedbackType.Reject)
            snackbar.showPill(pillOf(message, resources))
        }
    }

    // Only mentions that arrive on screen; others vibrate through their notification. One a rule
    // silenced has no notification, so it does not vibrate here either.
    LaunchedEffect(lifecycleOwner, settings.haptics) {
        if (!settings.haptics) return@LaunchedEffect
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            vm.mentions.filter { it.seen && it.item.silenced == null }.collect {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
            }
        }
    }

    // Restores the channel the user was reading. The pager cannot: after process death the channel
    // list is empty at first and its remembered page gets clamped to the first channel.
    var restored by remember { mutableStateOf(false) }
    LaunchedEffect(pageKeys) {
        if (restored || pageKeys.isEmpty()) return@LaunchedEffect
        val index = pageKeys.indexOf(active ?: vm.lastChannel.value).coerceAtLeast(0)
        // From the origin, not from where the pager clamped itself: a carousel starts in the middle
        // to wrap both ways.
        val page = pages.pageOf(index)
        if (page != pagerState.currentPage) pagerState.scrollToPage(page)
        restored = true
    }

    // A bubble shows its own channel in the title bar while open; when the chat screen is back, the
    // page on screen is the channel again.
    LifecycleStartEffect(pageKeys, restored, pages) {
        if (restored) {
            vm.selectChannel(pages.channelAt(pagerState.currentPage)?.let(pageKeys::getOrNull))
            // Coming back to the chat reads it like opening it; selectChannel stops early for the
            // same page.
            vm.readShownChannels()
        }
        onStopOrDispose { }
    }

    // The page on screen sets the active channel, once it is the expected page. Combined chats are
    // keys too, since the one on screen may have new channels.
    LaunchedEffect(pagerState, pageKeys, groups, restored, pages) {
        if (!restored) return@LaunchedEffect
        snapshotFlow { pages.channelAt(pagerState.currentPage) }
            .collect { index ->
                val page = index?.let(pageKeys::getOrNull)
                // Also when the page left by itself, like a removed channel.
                if (page != vm.shownPage) uncoverChat()
                vm.selectChannel(page)
            }
    }
    // Scrolls to a page requested by a notification, or just added or combined.
    LaunchedEffect(pageKeys, pages) {
        vm.requestedChannel.filterNotNull().collect { ch ->
            val index = pageKeys.indexOf(ch)
            if (index >= 0) {
                uncoverChat()
                // For a form Android brought back after the notification was tapped.
                vm.formDrafts.makeWay()
                pagerState.scrollToPage(pages.pageOf(index, pagerState.currentPage))
                vm.requestedChannel.value = null
            }
        }
    }

    Scaffold(
        modifier = Modifier.noteTouches(activity),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            val onSelect = { ch: String ->
                scope.launch {
                    pagerState.scrollToPage(pages.pageOf(pageKeys.indexOf(ch).coerceAtLeast(0), pagerState.currentPage))
                }
                Unit
            }
            // Moving changes the user's own order, which another one would not show.
            val onMove = vm.channelActions::move.takeIf { settings.channelOrder == ChannelOrder.Own }
            // The page on screen shows its own.
            val unsent = vm.draftPages + pageKeys.filter { it != active && vm.picture.keptFor(groups[it]?.channels ?: listOf(it), account?.userId) != null }
            val roomState = activeChannel?.let { roomStates[it] }
            val role = activeChannel?.let { roles[it] }
            // The tabs show the role as the color of the tab's underline, the menu bar as its badge.
            val roleBadge = activeChannel?.let { ch -> role?.let { vm.roleBadge(ch, it) } }
            val reading = { page: String ->
                if (!settings.readOnly) emptyList() else readingEntries(
                    moderates = page in modChannels,
                    listsChatters = vm.listsChatters,
                    onSearch = { vm.chatSearch.open(page) },
                    onModActivity = { vm.openModActivity.value = page },
                    onChatters = { vm.openChatters.value = page },
                )
            }
            if (settings.channelTabs) ChannelTabBar(
                pages = pageKeys,
                groups = groups,
                active = active,
                info = info,
                unread = unread,
                withNews = withNews,
                roomState = roomState,
                role = role,
                sharedWith = sharedWith,
                connection = connection,
                showUnread = settings.unreadInTitleBar,
                hiddenUnread = hiddenUnread,
                imageLoader = vm.imageLoader,
                onSelect = onSelect,
                onAdd = { sheets.showAdd = true },
                onCombine = sheets::startCombined,
                onEditGroup = { sheets.combineTarget = it },
                onRemove = vm.channelActions::remove,
                onRename = { sheets.renameTarget = it },
                onMove = onMove,
                onMenuOpen = vm.channelPages::prepare,
                onOpenChannel = onOpenChannel,
                reading = reading,
                onInbox = onInbox.takeUnless { guest },
                inboxUnread = inboxUnread,
                onSettings = onSettings,
                settingsBadge = update != null || playUpdate != null,
                celebrate = recap?.let { !it.opened && !it.hidden } == true,
                drafts = unsent,
            ) else ChannelTopBar(
                pages = pageKeys,
                groups = groups,
                active = active,
                info = info,
                unread = unread,
                withNews = withNews,
                unreadMessages = vm.unreadMessages,
                roomState = roomState,
                roleBadge = roleBadge,
                sharedWith = sharedWith,
                connection = connection,
                showUnread = settings.unreadInTitleBar,
                hiddenUnread = hiddenUnread,
                imageLoader = vm.imageLoader,
                onSelect = onSelect,
                onAdd = { sheets.showAdd = true },
                onCombine = { sheets.startCombined(null) },
                onEditGroup = { sheets.combineTarget = it },
                onRemove = vm.channelActions::remove,
                onRename = { sheets.renameTarget = it },
                onMove = onMove,
                onMenuOpen = vm.channelPages::prepare,
                onOpenChannel = onOpenChannel,
                reading = reading,
                onInbox = onInbox.takeUnless { guest },
                inboxUnread = inboxUnread,
                onSettings = onSettings,
                settingsBadge = update != null || playUpdate != null,
                celebrate = recap?.let { !it.opened && !it.hidden } == true,
                drafts = unsent,
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                .background(MaterialTheme.colorScheme.background),
        ) {
            // The input floats over the chat; a guest's prompt has no field and keeps its strip,
            // and without channels it would cover the button to add one.
            val linkTabShowing = LocalLinkTabShowing.current
            val floatingInput = !guest && !settings.readOnly && pageKeys.isNotEmpty() && !linkTabShowing
            var floatingInputHeight by remember { mutableIntStateOf(0) }
            // With the reply card, which floats over the chat and would hide what sits above the input.
            var floatingOverlayHeight by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current
            Box(Modifier.weight(1f)) {
                // First, so it is measured before the chat that makes room for it; drawn on top.
                if (floatingInput) ChatInput(
                    vm, guest, connection, restriction, penalty, loader, activity, sheets, pictures, inThread = false,
                    sendChannels = activeGroup?.channels.orEmpty(), channelInfo = info,
                    modifier = Modifier.zIndex(1f).align(Alignment.BottomCenter).onSizeChanged { floatingOverlayHeight = it.height },
                    onCoveredHeight = { floatingInputHeight = it },
                )
                if (pageKeys.isEmpty()) {
                    NoChannels(
                        vm.followedChannelOffers,
                        vm.channelActions,
                        vm.imageLoader,
                        onAdd = { sheets.showAdd = true },
                        modifier = Modifier.fillMaxSize(),
                    )
                    // Undoing the removal of the last channel lands here.
                    MessagePillHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp))
                } else {
                    HorizontalPager(
                        state = pagerState,
                        // Keying on the channel keeps its state when channels are reordered. A wrapping
                        // pager shows a channel on many pages, which need the page index too.
                        key = { page ->
                            val shown = pages.channelAt(page)?.let(pageKeys::getOrNull).orEmpty()
                            if (pages.wrapping) "$page $shown" else shown
                        },
                        modifier = Modifier.fillMaxSize(),
                        // Off everywhere, also beside a message that cannot be answered: the same
                        // swipe must not answer on one row and switch the channel on the next.
                        userScrollEnabled = !swipeReplies,
                    ) { page ->
                        val channel = pages.channelAt(page)?.let(pageKeys::getOrNull) ?: return@HorizontalPager
                        val inSight = channel == active && !vm.chatCovered
                        // The channel of each message is only shown where channels mix.
                        val members = groups[channel]?.channels
                        val marks = remember(members, info) {
                            members?.associateWith { ChannelMark(info[it]?.avatarUrl, info[it]?.displayName ?: it) }
                        }
                        var floatingTopHeight by remember { mutableIntStateOf(0) }
                        // The pin floats over the chat, which keeps its full height behind it.
                        Box(Modifier.fillMaxSize()) {
                            // First, like the input, so that a chat left at its oldest message opens there again.
                            Column(Modifier.zIndex(1f).fillMaxWidth().align(Alignment.TopCenter).onSizeChanged { floatingTopHeight = it.height }) {
                                PinnedBar(
                                    pin = pins[channel]?.takeIf { it.item.id !in vm.hiddenPins },
                                    style = chatStyle,
                                    imageLoader = loader,
                                    onHide = vm::hidePin,
                                    onUnpin = vm.moderation::unpin,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                SearchHint(
                                    words = search?.takeIf { !it.shown }?.query?.trim(),
                                    onReturn = vm.chatSearch::returnTo,
                                    onEnd = vm.chatSearch::end,
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                )
                                val kept = vm.picture.keptFor(members ?: listOf(channel), account?.userId)
                                KeptPicturesHint(
                                    pictures = kept?.pictures?.size ?: 0,
                                    onGoOn = { kept?.let(vm::goOnWithPictures) },
                                    onDiscard = { kept?.let(vm.picture::letGo) },
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                )
                                PlayUpdateHint(
                                    // The others are about what the user is in the middle of; this one can wait.
                                    shown = playUpdate?.hiddenInChat == false && kept == null && search == null,
                                    onHide = vm::hidePlayUpdateInChat,
                                    modifier = Modifier.align(Alignment.CenterHorizontally),
                                )
                            }
                            ChatList(
                                messages = remember(channel) { vm.chat(channel) },
                                channels = marks,
                                partners = partnerMarks,
                                readMark = vm.readMark(channel),
                                onSeen = if (inSight) { mark -> vm.onSeen(channel, mark) } else null,
                                lineFoundFor = vm.lineFoundFor(channel),
                                onLineFound = { vm.onLineFound(channel, it) },
                                place = vm.readingPlaces.of(channel),
                                onLeave = { vm.readingPlaces.keep(channel, it) },
                                sentHere = vm.sentHere[channel]?.takeIf { channel == active },
                                onSentShown = { vm.sentHere.remove(channel) },
                                onMentionsSeen = if (inSight) vm::onMentionsSeen else null,
                                missedMentions = vm.missedMentions.collectAsStateWithLifecycle().value.takeIf { settings.missedMentionsButton }.orEmpty(),
                                onCatchUp = if (canCatchUp && channel == active) { missed -> vm.summarize(channel, missed) } else null,
                                status = vm.chatStatuses.shownFor(channel),
                                emptyReason = vm.emptyChatReasons.shownFor(channel),
                                unreachable = vm.unreachable.collectAsStateWithLifecycle().value,
                                // Only the page in front: a wrapping pager may show the channel twice.
                                jumpTo = jump?.takeIf { it.channel == channel && channel == active }?.id,
                                onJumped = { found ->
                                    vm.requestedMessage.value = null
                                    if (!found) scope.launch { snackbar.showPill(resources.getString(R.string.jump_message_gone), PillTone.Info) }
                                },
                                style = chatStyle,
                                imageLoader = loader,
                                onGesture = { item, gesture ->
                                    // Holding always opens the user card, whatever taps are set to.
                                    val action = when (gesture) {
                                        MessageGesture.Tap -> messageTap
                                        MessageGesture.NameTap -> settings.nameTap
                                        MessageGesture.Hold -> TapAction.UserCard
                                        MessageGesture.Allow, MessageGesture.Deny -> {
                                            vm.resolveHeld(item, allow = gesture == MessageGesture.Allow)
                                            return@ChatList
                                        }
                                        MessageGesture.Swipe -> {
                                            vm.startReply(item)
                                            return@ChatList
                                        }
                                        // A tap on the reply line.
                                        MessageGesture.Thread -> {
                                            // Otherwise the input keeps focus under the sheet and gets the
                                            // keyboard back when it closes.
                                            focusManager.clearFocus()
                                            sheets.threadOf = item
                                            vm.openConversation(item)
                                            return@ChatList
                                        }
                                    }
                                    // A whisper has no user card or reply of its own: it opens its
                                    // conversation, where it can be answered. Its names are part of
                                    // the line, so a tap on one counts as a tap on the line.
                                    val whisper = item.whisper
                                    if (whisper != null) {
                                        if (gesture != MessageGesture.Hold && messageTap == TapAction.Nothing) return@ChatList
                                        val (login, name) = if (whisper.outgoing) whisper.toLogin to whisper.toDisplayName else item.login.orEmpty() to item.displayName
                                        vm.inbox.openWhisper(login, whisper.partnerUserId, name)
                                        return@ChatList
                                    }
                                    // Messages that cannot be answered or mentioned (a notice, an
                                    // unconfirmed message, any while the user only reads) open the card.
                                    when (action) {
                                        TapAction.Reply -> if (!vm.startReply(item)) sheets.actionItem = item
                                        TapAction.Mention -> if (!vm.mention(item)) sheets.actionItem = item
                                        TapAction.UserCard -> sheets.actionItem = item
                                        TapAction.Nothing -> Unit
                                    }
                                },
                                modifier = Modifier.fillMaxSize(),
                                // Battery saver stills it like the emotes: in a busy chat some row is always moving.
                                smoothScrolling = settings.smoothScrolling && !powerSave && !glidePaused,
                                glideWatch = vm.glideWatch,
                                onEmoteClick = { sheets.emoteCard = it },
                                onBadgeHold = { sheets.badgeToHide = it },
                                holdAnywhere = true,
                                bottomInset = { if (floatingInput) with(density) { floatingInputHeight.toDp() } else 0.dp },
                                overlayInset = { if (floatingInput) with(density) { floatingOverlayHeight.toDp() } else 0.dp },
                                topInset = { with(density) { floatingTopHeight.toDp() } },
                                // Not the one after the next, which the pager builds ahead with time to spare, nor one a
                                // tap on its tab brings up without sliding.
                                slidingIn = { arriving() || abs(page - pagerState.currentPage) == 1 },
                                // The page, not the channel: a wrapping pager may show the channel twice.
                                snackbar = snackbar.takeIf { page == pagerState.currentPage },
                                ownPill = { RaidOfferPill(vm, channel, channels, info) },
                            )
                        }
                    }
                }
            }
            // Without channels there is nowhere to write; a guest can still log in.
            if (!floatingInput && !linkTabShowing && (guest || pageKeys.isNotEmpty())) ChatInput(
                vm, guest, connection, restriction, penalty, loader, activity, sheets, pictures, inThread = false,
                sendChannels = activeGroup?.channels.orEmpty(), channelInfo = info,
            )
        }
    }

    if (settings.keepScreenOn && settings.dimUntilTouched && shownChat != null) {
        DimUntilTouched(activity.touches, writing = { vm.input.text.isNotEmpty() })
    }

    ChatSheets(vm, sheets, chatStyle, loader, guest, partnerMarks) {
        ChatInput(vm, guest, connection, restriction, penalty, loader, activity, sheets, pictures, inThread = true)
    }
}

/** Offers to go along with a raid from [channel]; [channels] are the ones in the list. */
@Composable
private fun RaidOfferPill(vm: MainViewModel, channel: String, channels: List<String>, info: Map<String, ChannelInfo>) {
    val lifecycleOwner = LocalLifecycleOwner.current
    // Empty while the app is away, or a raid long over would flash up on coming back.
    val raid by produceState<Raid?>(null, channel, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                vm.raidOfferedIn(channel).collect { value = it }
            } finally {
                value = null
            }
        }
    }
    RaidPill(
        offer = raid?.let {
            RaidOffer(
                from = info[channel]?.displayName ?: channel,
                target = info[it.target]?.displayName ?: it.targetName,
                targetInList = it.target in channels,
            )
        },
        onGoAlong = { raid?.let(vm::goAlong) },
        onClose = { raid?.let(vm::closeRaidOffer) },
    )
}

/**
 * The channel list the pages were last laid out for. Not state: it changes only together with the
 * list, which recomposes anyway.
 */
private class PageAnchor(var keys: List<String>, var pages: ChannelPages)

/**
 * The input, the login prompt for a guest, or nothing if the user only reads. [inThread]: the one
 * in the conversation sheet, which always shows the answered message; the chat's own hides it
 * meanwhile, so two inputs do not fight over the keyboard. [sendChannels] are a combined chat's
 * channels to pick from.
 */
@Composable
private fun ChatInput(
    vm: MainViewModel,
    guest: Boolean,
    connection: ConnectionState,
    restriction: ChatRestriction?,
    penalty: Penalty?,
    loader: ImageLoader,
    activity: ChatActivity,
    sheets: ChatSheetState,
    pictures: PictureSources,
    inThread: Boolean,
    modifier: Modifier = Modifier,
    sendChannels: List<String> = emptyList(),
    channelInfo: Map<String, ChannelInfo> = emptyMap(),
    onCoveredHeight: ((Int) -> Unit)? = null,
) {
    val settings = vm.settings.collectAsStateWithLifecycle().value
    // Also the conversation's, whose sheet a link can open from.
    if (settings.readOnly || LocalLinkTabShowing.current) return
    if (guest) {
        GuestBar(onLogIn = vm::leaveGuest, modifier = modifier.fillMaxWidth())
        return
    }
    val roomStates by vm.roomStates.collectAsStateWithLifecycle()
    val modChannels by vm.modChannels.collectAsStateWithLifecycle()
    val unbanRequests by vm.unbanRequests.collectAsStateWithLifecycle()
    val snippets by vm.snippets.collectAsStateWithLifecycle()
    val savedMessages by vm.savedMessages.collectAsStateWithLifecycle()
    val chatModes = vm.sendChannel
        ?.takeIf { it in modChannels }
        ?.let { roomStates[it] ?: RoomState() }
    val lostChannel = vm.lostChannel.takeIf { sendChannels.isNotEmpty() }
    InputBar(
        value = vm.input,
        onValueChange = { activity.note(); vm.autocomplete.onInputChange(it) },
        enabled = vm.sendChannel != null || lostChannel != null,
        connected = connection == ConnectionState.Connected,
        sending = vm.sendingShown,
        replyTo = vm.replyTo.takeIf { inThread || sheets.threadOf == null },
        suggestions = vm.autocomplete.suggestions,
        argumentHint = vm.autocomplete.argumentHint,
        tuckedHint = vm.tuckedHint,
        onTuckedHint = vm::tuckHint,
        draftShown = vm.draftShown,
        imageLoader = loader,
        onSuggestion = vm.autocomplete::applySuggestion,
        // In the conversation the reply is the point; it closes with the sheet.
        onCancelReply = if (inThread) null else vm::cancelReply,
        emotePicker = { modifier, settled ->
            ChannelEmotePicker(
                vm.pickerEmotes,
                vm.sendChannel,
                loader,
                modifier,
                settled,
                typed = { vm.input },
                onPick = vm.autocomplete::insertEmote,
                onPickEmoji = vm.autocomplete::insertEmoji,
                onDeleteBackward = vm.autocomplete::deleteBackward,
            )
        },
        onSend = vm::send,
        fieldKeyboard = vm.fieldKeyboard,
        drawnEmotes = drawnTypedEmotes(settings, vm.pickerEmotes.version, vm.sendChannel, vm.autocomplete::emoteNamed),
        recentlySent = vm::recentlySent,
        onReuseSent = vm::reuseSent,
        replyStarts = vm.replyStarts,
        slowWait = vm.sendWait,
        restriction = restriction,
        penalty = penalty,
        modifier = modifier.fillMaxWidth(),
        sendChannels = sendChannels,
        sendChannel = vm.sendChannel,
        lostChannel = lostChannel,
        channelInfo = channelInfo,
        onSendChannel = vm::selectSendChannel,
        chatModes = chatModes,
        onChatModes = vm::changeChatModes,
        onChatModesShown = vm::loadNonModDelay,
        onModActivity = vm.sendChannel?.takeIf { it in modChannels }?.let { channel -> { vm.openModActivity.value = channel } },
        onChatters = vm.sendChannel?.takeIf { it in modChannels && vm.listsChatters }?.let { channel -> { vm.openChatters.value = channel } },
        onUnbanRequests = vm.sendChannel?.takeIf { it in modChannels && vm.answersUnbanRequests }
            ?.let { channel -> { vm.openUnbanRequests.value = channel } },
        unbanRequests = vm.sendChannel?.let { unbanRequests[it]?.size } ?: 0,
        // The chat on screen, which for a combined chat is more than the channel the input sends to.
        onSearch = { vm.activePage.value?.let(vm.chatSearch::open); Unit }.takeIf { !inThread },
        buildStripe = settings.buildStripe,
        alwaysCountCharacters = settings.alwaysCountCharacters,
        sendLater = sendLater(vm),
        replyPictureUrl = replyPictureUrl(vm, vm.replyTo),
        onCoveredHeight = onCoveredHeight,
        replyOverChat = !settings.chatAboveReply,
        suggestionsOverChat = true,
        // A short conversation's sheet is lower than the menu and would cut off its top.
        menuOverChat = !inThread,
        onPickPicture = pictures.pick,
        onTakePhoto = pictures.takePhoto,
        saved = remember(snippets, savedMessages) { SavedTexts(snippets, savedMessages, onEdit = vm.inbox::openSaved) },
    )
}

/** Where the input gets a picture to send from; [takePhoto] is null on a phone with no camera. */
private class PictureSources(val pick: () -> Unit, val takePhoto: (() -> Unit)?)

/**
 * Opens Android's photo picker, which needs no storage permission; the pictures picked open the
 * send screen, or join the ones open there. Past the room left in the message they are left out
 * with a word why: the picker's own limit cannot change once it is registered.
 */
@Composable
internal fun pickPicture(vm: MainViewModel): () -> Unit {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(PictureSender.MAX_PICTURES)) {
        vm.pictureInput.openPicked(it)
    }
    return { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
}

/**
 * Hands a file to the phone's camera app, whose photo opens the send screen; null on a phone with
 * no camera. Chatter declares the camera permission for the token login's QR scan, and Android
 * then refuses the camera app to an app that has not been given it, so it is asked for first.
 */
@Composable
internal fun takePhoto(vm: MainViewModel): (() -> Unit)? {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Saved, as Android may end Chatter while the camera app is open.
    var pendingPhoto by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { taken ->
        pendingPhoto?.let { vm.pictureInput.openPhoto(File(it), taken) }
        pendingPhoto = null
    }
    fun startCamera() {
        val photo = try {
            vm.pictureInput.photoTarget()
        } catch (_: IOException) {
            // The phone's storage is full, for one.
            vm.pictureInput.cameraUnavailable(noRoom = true)
            return
        }
        try {
            camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.files", photo))
            pendingPhoto = photo.path
        } catch (_: ActivityNotFoundException) {
            vm.pictureInput.openPhoto(photo, taken = false)
            vm.pictureInput.cameraUnavailable()
        } catch (_: SecurityException) {
            // The camera was taken away between the check and the start, e.g. in Android's settings.
            vm.pictureInput.openPhoto(photo, taken = false)
            vm.pictureInput.cameraUnavailable(blocked = true)
        }
    }
    // Android refuses without a dialog once the user has refused twice; then only the app's
    // settings are left. Told apart from a dismissed dialog as in NotificationIntroScreen.
    var askedAt by remember { mutableLongStateOf(0L) }
    var reasonBefore by remember { mutableStateOf(false) }
    val askForCamera = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val reasonAfter = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
        val noDialog = !reasonBefore && !reasonAfter && SystemClock.elapsedRealtime() - askedAt < SILENT_REFUSAL_MS
        when {
            granted -> startCamera()
            noDialog -> vm.pictureInput.cameraUnavailable(blocked = true)
        }
    }
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    if (!hasCamera) return null
    return {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            startCamera()
        } else {
            reasonBefore = activity?.shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) == true
            askedAt = SystemClock.elapsedRealtime()
            askForCamera.launch(Manifest.permission.CAMERA)
        }
    }
}

/** The profile picture of the person [replyTo] is from, asked for once a reply starts. */
@Composable
internal fun replyPictureUrl(vm: MainViewModel, replyTo: ChatItem?): String? {
    val login = replyTo?.login?.lowercase() ?: return null
    val pictures by vm.userPictures.collectAsStateWithLifecycle()
    LaunchedEffect(login) { vm.requestPictures(listOf(login)) }
    return pictures[login]
}

/** Planning messages for later, with the ones waiting where the input sends to and those left behind by removed channels. */
@Composable
internal fun sendLater(vm: MainViewModel): SendLater {
    val scheduled by vm.scheduled.collectAsStateWithLifecycle()
    val leftBehind by vm.scheduledLeftBehind.collectAsStateWithLifecycle()
    return SendLater(
        page = vm.shownPage,
        waiting = scheduled.filter { it.channel == vm.sendChannel },
        // Without a channel to write in there is no input to take one back into.
        leftBehind = if (vm.sendChannel == null) emptyList() else leftBehind,
        plannedTime = vm.plannedTime,
        onPlanTime = vm::planInput,
        onSendPlanned = vm::sendPlanned,
        onTakeBack = vm::takeBackScheduled,
        onDrop = vm::dropScheduled,
    )
}
