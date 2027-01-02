package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import kotlinx.serialization.Serializable
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.Penalty
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.ui.channels.AddChannelSheet
import me.lesh.chatter.ui.channels.CombineChannelsSheet
import me.lesh.chatter.ui.channels.RenameChannelSheet
import me.lesh.chatter.ui.chat.CatchUpSheet
import me.lesh.chatter.ui.chat.ChannelMark
import me.lesh.chatter.ui.chat.ChatStyle
import me.lesh.chatter.ui.chat.EmoteCardSheet
import me.lesh.chatter.ui.chat.EmotePicker
import me.lesh.chatter.ui.chat.EmoteTap
import me.lesh.chatter.ui.chat.HideBadgeSheet
import me.lesh.chatter.ui.chat.NicknameSheet
import me.lesh.chatter.ui.chat.NoteSheet
import me.lesh.chatter.ui.chat.ThreadSheet
import me.lesh.chatter.ui.chat.UserCardSheet
import me.lesh.chatter.ui.chat.rememberAnswerGestureLabels
import me.lesh.chatter.ui.chat.withoutAttachments

/**
 * What the chat screen has open over itself. The chat and its title bar set it; [ChatSheets] draws
 * it.
 */
@Stable
class ChatSheetState {
    /** The message whose user card is open. */
    var actionItem by mutableStateOf<ChatItem?>(null)
    var emoteCard by mutableStateOf<EmoteTap?>(null)
    var showAdd by mutableStateOf(false)
    var renameTarget by mutableStateOf<String?>(null)

    /** Null while the sheet is closed; the key of the combined chat being edited, or "" for a new one. */
    var combineTarget by mutableStateOf<String?>(null)

    /** The channel a new combined chat was started from, pre-ticked in the sheet. */
    var combineWith by mutableStateOf<String?>(null)
    var nicknameTarget by mutableStateOf<NicknameTarget?>(null)

    /** The login whose note is being written. */
    var noteTarget by mutableStateOf<String?>(null)

    /** A badge held in the chat, whose kind the user may hide. */
    var badgeToHide by mutableStateOf<Badge?>(null)

    /** The message whose conversation is open. */
    var threadOf by mutableStateOf<ChatItem?>(null)

    /** The account the cards were opened as. */
    private var account: String? = null

    /**
     * Closes the cards once another account takes over: they moderate, block and change 7TV emotes,
     * and the user meant to do that as the one before.
     */
    fun useAccount(userId: String?) {
        if (userId == account) return
        account = userId
        actionItem = null
        emoteCard = null
    }

    /**
     * Closes the sheets about a message of the chat, as another chat is to be seen. The forms for a
     * person or a channel stay: they fit any chat, and what was typed into one would be lost.
     */
    fun closeMessageSheets() {
        actionItem = null
        emoteCard = null
        badgeToHide = null
        threadOf = null
    }

    /** Opens the sheet for a new combined chat, with [channel] ticked if there is one. */
    fun startCombined(channel: String?) {
        combineWith = channel
        combineTarget = ""
    }

    /** The open forms. The other sheets hold a whole message or badge, too much for saved state. */
    fun saveForms(): String =
        AppJson.encodeToString(OpenForms(showAdd, renameTarget, combineTarget, combineWith, nicknameTarget, noteTarget))

    fun restoreForms(saved: String) {
        val forms = AppJson.decodeFromString<OpenForms>(saved)
        showAdd = forms.add
        renameTarget = forms.rename
        combineTarget = forms.combine
        combineWith = forms.combineWith
        nicknameTarget = forms.nickname
        noteTarget = forms.note
    }

    @Serializable
    private data class OpenForms(
        val add: Boolean = false,
        val rename: String? = null,
        val combine: String? = null,
        val combineWith: String? = null,
        val nickname: NicknameTarget? = null,
        val note: String? = null,
    )
}

/** Who is being given a nickname; [twitchName] is what they are called without one. */
@Serializable
data class NicknameTarget(val login: String, val twitchName: String)

/**
 * Every sheet stays open when the phone turns or the theme changes. After Android ended the process
 * only the forms come back, see [ChatSheetState.saveForms].
 */
@Composable
internal fun rememberChatSheetState(): ChatSheetState {
    val sheets = retain { ChatSheetState() }
    return rememberSaveable(saver = Saver(save = { it.saveForms() }, restore = { sheets.apply { restoreForms(it) } })) { sheets }
}

/**
 * The sheets the chat screen has open, as [sheets] says, and the catch-up summary. [threadInput] is
 * the input inside the conversation sheet.
 */
@Composable
fun ChatSheets(
    vm: MainViewModel,
    sheets: ChatSheetState,
    style: ChatStyle,
    loader: ImageLoader,
    guest: Boolean,
    partnerMarks: Map<String, ChannelMark>,
    threadInput: @Composable () -> Unit,
) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val modChannels by vm.modChannels.collectAsStateWithLifecycle()
    val suspiciousChatters by vm.suspiciousChatters.collectAsStateWithLifecycle()
    val penalizedChatters by vm.penalizedChatters.collectAsStateWithLifecycle()
    val blockedLogins by vm.blockedLogins.collectAsStateWithLifecycle()
    val nicknames by vm.nicknames.collectAsStateWithLifecycle()
    val notes by vm.notes.collectAsStateWithLifecycle()
    val savedMessages by vm.savedMessages.collectAsStateWithLifecycle()

    val cardOpen = sheets.actionItem != null
    DisposableEffect(cardOpen) {
        vm.setChatCovered(ChatCover.UserCard, cardOpen)
        // Not uncovered here: turning the phone disposes this too, and the card is still open after
        // it. A card that went with the chat is reported closed once the chat is back.
        onDispose { }
    }
    sheets.actionItem?.let { item ->
        val penalty = item.login?.let { penalizedChatters[item.channel]?.get(it.lowercase()) }
        UserCardSheet(
            // As the account active now: the message may be from before a switch.
            item = item.copy(isOwn = item.login != null && item.login.equals(vm.ownLogin, ignoreCase = true)),
            canModerate = item.channel in modChannels,
            // What Twitch said since the message, e.g. a mod restricted them meanwhile.
            suspicion = item.login?.let { suspiciousChatters[item.channel]?.get(it.lowercase()) } ?: item.suspicion,
            penalty = penalty,
            guest = guest,
            style = if (settings.userCardAttachments) style else style.withoutAttachments(),
            imageLoader = loader,
            recentMessages = { vm.recentMessagesOf(item) },
            profile = { item.login?.let { vm.person.profileOf(it) } },
            blocked = item.login?.lowercase() in blockedLogins,
            note = item.login?.let { notes[it.lowercase()] }.orEmpty(),
            copyFirst = settings.copyFirst,
            buttonsFirst = settings.userCardButtonsFirst,
            onBlock = vm.person::setBlocked,
            onBlockLogin = { vm.person.blockByLogin(it, reporting = true) },
            onNickname = { sheets.nicknameTarget = item.login?.let { NicknameTarget(it, item.displayName ?: it) } },
            onNote = { sheets.noteTarget = item.login },
            onBadgeHidden = { badge, hidden -> if (hidden) vm.hideBadge(badge) else vm.showBadge(badge.kind) },
            onOpenMessage = { sheets.actionItem = it },
            // Both write into the input, which is gone while the user only reads.
            onReply = if (settings.readOnly) null else ({ vm.startReply(item) }),
            onMention = if (settings.readOnly) null else ({ vm.mention(item) }),
            onWhisper = { userId -> item.login?.let { vm.inbox.openWhisper(it, userId, item.displayName) } },
            onDelete = { vm.moderation.delete(item) },
            onPin = { vm.moderation.pin(item, it) },
            // A guest has no inbox to find it in.
            saved = if (guest) null else remember(savedMessages, item.id) { savedMessages.any { it.id == item.id } },
            onSave = { keep -> if (keep) vm.saveMessage(item) else vm.unsaveMessage(item.id) },
            onTimeout = { seconds, reason -> vm.moderation.timeOut(item, seconds, reason) },
            onBan = { reason -> vm.moderation.ban(item, reason) },
            onLowTrust = { vm.moderation.setLowTrust(item, it) },
            onLiftPenalty = { vm.moderation.liftPenalty(item, timeoutOnly = penalty is Penalty.TimedOut) },
            onDismiss = { sheets.actionItem = null },
        )
    }
    vm.catchUp?.let { CatchUpSheet(it, onDismiss = vm::closeCatchUp) }
    // The sheet may have gone without being closed, as when another screen covered the chat.
    LaunchedEffect(Unit) { if (sheets.threadOf == null) vm.leaveConversation() }
    sheets.threadOf?.let { opened ->
        val answerLabels = rememberAnswerGestureLabels(canAnswer = !guest && !settings.readOnly, swiping = style.swipeToReply)
        // After an answer is sent, the next one goes to the last answered message, in the same
        // conversation.
        var target by remember(opened) { mutableStateOf(opened) }
        LaunchedEffect(target, vm.replyTo) { if (vm.replyTo == null) vm.startReply(target) }
        val threadId = opened.reply?.threadId ?: opened.id
        val followed by vm.followedThreads.collectAsStateWithLifecycle()
        ThreadSheet(
            threadId = threadId,
            following = if (guest) null else remember(followed, threadId) { vm.isFollowingThread(threadId) },
            onFollow = { vm.followThread(threadId, it) },
            messages = remember(opened.channel) { vm.chat(opened.channel) },
            style = remember(style, answerLabels) { style.copy(gestureLabels = answerLabels) },
            imageLoader = loader,
            partners = partnerMarks,
            onAnswer = { if (vm.startReply(it)) target = it },
            onDismiss = {
                sheets.threadOf = null
                vm.closeConversation()
            },
            input = threadInput,
        )
    }
    sheets.nicknameTarget?.let { target ->
        NicknameSheet(
            login = target.login,
            currentNickname = nicknames[target.login.lowercase()].orEmpty(),
            twitchName = target.twitchName,
            onSave = { vm.person.setNickname(target.login, it) },
            onDismiss = { sheets.nicknameTarget = null },
        )
    }
    sheets.noteTarget?.let { login ->
        NoteSheet(
            login = login,
            currentNote = notes[login.lowercase()].orEmpty(),
            onSave = { vm.person.setNote(login, it) },
            onDismiss = { sheets.noteTarget = null },
        )
    }
    sheets.badgeToHide?.let { badge ->
        HideBadgeSheet(
            badge = badge,
            imageLoader = loader,
            onHide = { vm.hideBadge(badge) },
            onDismiss = { sheets.badgeToHide = null },
        )
    }
    sheets.emoteCard?.let { tap ->
        EmoteCardSheet(
            emotes = tap.seg.all,
            channel = tap.channel,
            imageLoader = loader,
            onInsert = if (guest || settings.readOnly) null else vm.autocomplete::insertEmote,
            onHide = vm::hideEmote,
            onDismiss = { sheets.emoteCard = null },
            editing = vm.sevenTv,
        )
    }
    if (sheets.showAdd) {
        AddChannelSheet(
            search = vm.channelActions::search,
            loadModerated = vm.channelActions::moderatedToAdd,
            imageLoader = vm.imageLoader,
            onAdd = vm.channelActions::add,
            onDismiss = { sheets.showAdd = false },
        )
    }
    sheets.combineTarget?.let { key ->
        val channels by vm.channels.collectAsStateWithLifecycle()
        val groups by vm.groups.collectAsStateWithLifecycle()
        val info by vm.channelInfo.collectAsStateWithLifecycle()
        val group = groups[key]
        CombineChannelsSheet(
            channels = channels,
            info = info,
            group = group,
            imageLoader = vm.imageLoader,
            onSave = { name, members -> vm.channelActions.saveGroup(group?.key, name, members) },
            onDismiss = { sheets.combineTarget = null },
            preselected = sheets.combineWith,
        )
    }
    sheets.renameTarget?.let { login ->
        val customNames by vm.customNames.collectAsStateWithLifecycle()
        RenameChannelSheet(
            login = login,
            currentName = customNames[login].orEmpty(),
            twitchName = vm.channelActions.twitchName(login),
            onRename = { vm.channelActions.rename(login, it) },
            onDismiss = { sheets.renameTarget = null },
        )
    }
}

/** The emote picker with [channel]'s emotes, or with a null channel those a whisper can show. */
@Composable
internal fun ChannelEmotePicker(
    source: PickerEmotes,
    channel: String?,
    /** The input's own, so the picker's emotes keep still where the chat's do. */
    imageLoader: ImageLoader,
    modifier: Modifier,
    settled: () -> Boolean,
    typed: () -> TextFieldValue,
    onPick: (Emote) -> Unit,
    onPickEmoji: (Emoji) -> Unit,
    onDeleteBackward: () -> Unit,
) {
    val version by source.version.collectAsStateWithLifecycle()
    val emotes = remember(channel, version) { source.listed.forChannel(channel) }
    // Otherwise the picker would build its tabs twice: without emoji in the first frame, then with.
    val emoji by produceState(source.emojiReady().orEmpty()) { value = source.emoji() }
    val owners = remember(version) { source.owners() }
    EmotePicker(
        emotes = emotes,
        owners = owners,
        emoji = emoji,
        recent = source.recent.collectAsStateWithLifecycle().value,
        imageLoader = imageLoader,
        typed = typed,
        onPick = onPick,
        onPickEmoji = onPickEmoji,
        onDeleteBackward = onDeleteBackward,
        onReload = { source.reload(channel) },
        modifier = modifier,
        settled = settled,
    )
}
