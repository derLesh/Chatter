package me.lesh.chatter.ui.bubble

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.ui.ChannelEmotePicker
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.channels.ChannelAvatar
import me.lesh.chatter.ui.chat.ChannelMark
import me.lesh.chatter.ui.chat.ChatList
import me.lesh.chatter.ui.chat.EmoteCardSheet
import me.lesh.chatter.ui.chat.EmoteTap
import me.lesh.chatter.ui.chat.InputBar
import me.lesh.chatter.ui.chat.LocalLinkTabShowing
import me.lesh.chatter.ui.chat.MessageGesture
import me.lesh.chatter.ui.chat.answers
import me.lesh.chatter.ui.chat.rememberAnswerGestureLabels
import me.lesh.chatter.ui.chat.rememberChatStyle
import me.lesh.chatter.ui.chat.showingDeletedIn
import me.lesh.chatter.ui.drawnTypedEmotes
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.showPill
import me.lesh.chatter.ui.pillOf
import me.lesh.chatter.ui.replyPictureUrl
import me.lesh.chatter.ui.sendLater

/**
 * A single channel's chat sized for a bubble: a one-line header, the message list and the same
 * input as the main window.
 */
@Composable
fun BubbleScreen(vm: MainViewModel, channel: String?) {
    val auth by vm.authState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val nicknames by vm.nicknames.collectAsStateWithLifecycle()
    val blockedLogins by vm.blockedLogins.collectAsStateWithLifecycle()
    val hiddenEmotes by vm.hiddenEmotes.collectAsStateWithLifecycle()
    val hiddenBadges by vm.hiddenBadgeKinds.collectAsStateWithLifecycle()
    val rewardNames by vm.rewardNames.collectAsStateWithLifecycle()
    val connection by vm.connection.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val chatPartners by vm.chatPartners.collectAsStateWithLifecycle()
    val roomStates by vm.roomStates.collectAsStateWithLifecycle()
    val roles by vm.roles.collectAsStateWithLifecycle()
    val subscribed by vm.subscribedChannels.collectAsStateWithLifecycle()
    val penalties by vm.penalties.collectAsStateWithLifecycle()
    val modChannels by vm.modChannels.collectAsStateWithLifecycle()
    val partnerMarks = remember(chatPartners) {
        chatPartners.mapValues { (_, p) -> ChannelMark(p.avatarUrl, p.displayName) }
    }

    // Same as the chat screen: either saver stills emotes and stops linked images.
    val powerSave by vm.powerSaveMode.collectAsStateWithLifecycle()
    val glidePaused by vm.glideWatch.paused.collectAsStateWithLifecycle()
    val saveData by vm.saveData.collectAsStateWithLifecycle()
    val style = rememberChatStyle(
        settings,
        nicknames,
        rewardNames,
        powerSave,
        saveData,
        hiddenEmotes = hiddenEmotes,
        hiddenBadges = hiddenBadges,
        gestureLabels = rememberAnswerGestureLabels(canAnswer = !settings.readOnly, swiping = settings.swipeReplies),
        blocked = blockedLogins,
        swipeToReply = settings.swipeReplies,
    )
    val loader = if (settings.animatedEmotes && !powerSave && !saveData) vm.imageLoader else vm.staticImageLoader
    var emoteCard by remember { mutableStateOf<EmoteTap?>(null) }
    val jump by vm.requestedMessage.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(resources, settings.haptics) {
        vm.messages.collect { message ->
            if (settings.haptics && message.tone.isProblem) haptics.performHapticFeedback(HapticFeedbackType.Reject)
            snackbar.showPill(pillOf(message, resources))
        }
    }

    // A Surface, not just a background color: it sets the content color, otherwise text stays black
    // and disappears in a dark theme.
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(
            Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
        ) {
            if (channel == null || auth !is AuthState.LoggedIn) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.bubble_unavailable),
                        textAlign = TextAlign.Center,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp),
                    )
                }
                return@Column
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                ChannelAvatar(info[channel], loader, 28.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    info[channel]?.displayName ?: channel,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider()

            // The input floats over the chat, like in the app.
            val floatingInput = !settings.readOnly && !LocalLinkTabShowing.current
            var floatingInputHeight by remember { mutableIntStateOf(0) }
            val density = LocalDensity.current
            val input = @Composable { modifier: Modifier ->
                InputBar(
                    value = vm.input,
                    onValueChange = vm.autocomplete::onInputChange,
                    fieldKeyboard = vm.fieldKeyboard,
                    enabled = true,
                    connected = connection == ConnectionState.Connected,
                    sending = vm.sendingShown,
                    replyTo = vm.replyTo,
                    suggestions = vm.autocomplete.suggestions,
                    argumentHint = vm.autocomplete.argumentHint,
                    tuckedHint = vm.tuckedHint,
                    onTuckedHint = vm::tuckHint,
                    draftShown = vm.draftShown,
                    imageLoader = loader,
                    onSuggestion = vm.autocomplete::applySuggestion,
                    onCancelReply = vm::cancelReply,
                    emotePicker = { modifier, settled ->
                        ChannelEmotePicker(
                            vm.pickerEmotes,
                            channel,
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
                    drawnEmotes = drawnTypedEmotes(settings, vm.pickerEmotes.version, vm.sendChannel, vm.autocomplete::emoteNamed),
                    recentlySent = vm::recentlySent,
                    onReuseSent = vm::reuseSent,
                    replyStarts = vm.replyStarts,
                    slowWait = vm.sendWait,
                    restriction = vm.sendChannel?.let { ch -> SendLimits.restriction(roomStates[ch], roles[ch], ch in subscribed) },
                    penalty = vm.sendChannel?.let { penalties[it] },
                    modifier = modifier.fillMaxWidth(),
                    chatModes = vm.sendChannel
                        ?.takeIf { it in modChannels }
                        ?.let { roomStates[it] ?: RoomState() },
                    onChatModes = vm::changeChatModes,
                    onChatModesShown = vm::loadNonModDelay,
                    buildStripe = settings.buildStripe,
                    alwaysCountCharacters = settings.alwaysCountCharacters,
                    sendLater = sendLater(vm),
                    replyPictureUrl = replyPictureUrl(vm, vm.replyTo),
                    suggestionsOverChat = true,
                )
            }
            Box(Modifier.weight(1f)) {
                // First, so it is measured before the chat that makes room for it; drawn on top.
                if (floatingInput) input(
                    Modifier
                        .zIndex(1f)
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { floatingInputHeight = it.height },
                )
                ChatList(
                    messages = remember(channel) { vm.chat(channel) },
                    style = style.showingDeletedIn(modChannels, settings),
                    imageLoader = loader,
                    // No user card: a bubble is too small for the sheet, and answering is what one
                    // does there.
                    onGesture = { item, gesture ->
                        when (gesture) {
                            MessageGesture.Allow, MessageGesture.Deny ->
                                vm.resolveHeld(item, allow = gesture == MessageGesture.Allow)
                            else -> if (gesture.answers(swiping = settings.swipeReplies)) vm.startReply(item)
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                    smoothScrolling = settings.smoothScrolling && !powerSave && !glidePaused,
                    glideWatch = vm.glideWatch,
                    onEmoteClick = { emoteCard = it },
                    partners = partnerMarks,
                    place = vm.readingPlaces.of(channel),
                    onLeave = { vm.readingPlaces.keep(channel, it) },
                    sentHere = vm.sentHere[channel],
                    onSentShown = { vm.sentHere.remove(channel) },
                    onMentionsSeen = if (vm.chatCovered) null else vm::onMentionsSeen,
                    missedMentions = vm.missedMentions.collectAsStateWithLifecycle().value.takeIf { settings.missedMentionsButton }.orEmpty(),
                    status = vm.chatStatuses.shownFor(channel),
                    emptyReason = vm.emptyChatReasons.shownFor(channel),
                    unreachable = vm.unreachable.collectAsStateWithLifecycle().value,
                    jumpTo = jump?.takeIf { it.channel == channel }?.id,
                    onJumped = { found ->
                        vm.requestedMessage.value = null
                        if (!found) scope.launch { snackbar.showPill(resources.getString(R.string.jump_message_gone), PillTone.Info) }
                    },
                    bottomInset = { if (floatingInput) with(density) { floatingInputHeight.toDp() } else 0.dp },
                    snackbar = snackbar,
                )
            }
        }
    }

    emoteCard?.let { tap ->
        EmoteCardSheet(
            emotes = tap.seg.all,
            channel = tap.channel,
            imageLoader = loader,
            onInsert = if (settings.readOnly) null else vm.autocomplete::insertEmote,
            onHide = vm::hideEmote,
            onDismiss = { emoteCard = null },
        )
    }
}
