package me.lesh.chatter.ui.inbox

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import me.lesh.chatter.chat.DrawnWhisper
import me.lesh.chatter.ui.chat.ChatStyle
import me.lesh.chatter.ui.chat.NicknameSheet
import me.lesh.chatter.ui.chat.NoteSheet
import me.lesh.chatter.ui.chat.PersonCardSheet
import me.lesh.chatter.ui.chat.SavedTexts
import me.lesh.chatter.ui.pickerEmotes
import me.lesh.chatter.ui.screenViewModel
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.theme.readableNameColor

/** The conversation with [target] over the inbox's tabs, with the card of the person it is with. */
@Composable
internal fun WhisperScreen(
    target: WhisperTarget,
    drafts: WhisperDrafts,
    inbox: InboxViewModel,
    navigation: InboxNavigation,
    style: ChatStyle,
    imageLoader: ImageLoader,
    nameOf: (login: String, displayName: String) -> String,
    snackbar: SnackbarHostState,
    /** Gets their login, to open their chat. */
    onOpenChannel: (login: String) -> Unit,
) {
    val vm = screenViewModel { c ->
        WhisperViewModel(
            target = target,
            drafts = drafts,
            settings = c.settings.settings,
            emotes = c.pickerEmotes(),
            emoteVersion = c.emotes.globalVersion,
            ownUserId = { c.auth.account?.userId },
            conversations = c.whisperInbox.conversations,
            outbox = c.whisperOutbox,
            onScreen = c.chat.windows.whisperConversation,
            markRead = c.whisperInbox::markConversationRead,
            clear = c.whisperInbox::clearConversation,
            draw = c.chat::drawWhispers,
            names = c.chat::chattersEverywhere,
            rememberEmote = c.settings::addRecentEmote,
            lastingScope = c.scope,
        )
    }
    val conversation by vm.conversation.collectAsStateWithLifecycle()
    val settings by inbox.settings.collectAsStateWithLifecycle()
    val pictures by inbox.pictures.collectAsStateWithLifecycle()
    val nicknames by inbox.nicknames.collectAsStateWithLifecycle()
    val notes by inbox.notes.collectAsStateWithLifecycle()
    val blockedLogins by inbox.blockedLogins.collectAsStateWithLifecycle()
    val snippets by inbox.snippets.collectAsStateWithLifecycle()
    val savedMessages by inbox.savedMessages.collectAsStateWithLifecycle()
    val jump by navigation.requestedWhisper.collectAsStateWithLifecycle()
    val emoteVersion by vm.emoteVersion.collectAsStateWithLifecycle()

    val partner = conversation.partner
    val login = partner.login
    val kept = conversation.kept
    val whispers = conversation.whispers
    // The conversation leaving after another one opened must not clear that one.
    DisposableEffect(partner) {
        vm.showing(partner)
        onDispose { vm.left(partner) }
    }
    // A conversation started by name has no row that asked for the picture yet.
    LaunchedEffect(login) { inbox.requestPictures(listOf(login)) }
    // Read as they arrive while the conversation is open.
    LaunchedEffect(kept?.latest?.id) { vm.markRead() }
    // What is new or changed is drawn, and all again once the emotes a whisper can show change. A
    // channel's emotes are not among them.
    var drawn by remember { mutableStateOf(emptyMap<String, DrawnWhisper>()) }
    var drawnWith by remember { mutableIntStateOf(-1) }
    LaunchedEffect(whispers, emoteVersion) {
        drawn = vm.draw(whispers, if (drawnWith == emoteVersion) drawn else emptyMap())
        drawnWith = emoteVersion
    }
    val displayName = kept?.displayName ?: target.displayName
    val name = nameOf(login, displayName)
    var cardOpen by rememberSaveable(login) { mutableStateOf(false) }
    var nicknaming by rememberSaveable(login) { mutableStateOf(false) }
    var noting by rememberSaveable(login) { mutableStateOf(false) }
    WhisperChat(
        name = name,
        ownName = inbox.ownDisplayName,
        nameColor = readableNameColor(kept?.color, login, isAppInDarkTheme()),
        pictureUrl = pictures[login],
        imageLoader = imageLoader,
        messages = whispers,
        unsent = conversation.unsent,
        drawn = drawn,
        style = style,
        snackbar = snackbar,
        jumpTo = jump,
        onJumped = { navigation.requestedWhisper.value = null },
        onBack = navigation::closeWhisper,
        onOpenUser = { cardOpen = true },
        onDelete = {
            vm.delete()
            navigation.closeWhisper()
        },
        onRetry = vm::retry,
        onDeleteUnsent = vm::deleteUnsent,
    ) { background ->
        WhisperInput(
            vm = vm,
            settings = settings,
            // Editing them is on the Saved tab, behind the conversation.
            saved = remember(snippets, savedMessages) {
                SavedTexts(snippets, savedMessages, onEdit = {
                    navigation.closeWhisper()
                    navigation.openSaved()
                })
            },
            name = name,
            whispers = kept?.whispers.orEmpty(),
            imageLoader = imageLoader,
            background = background,
            snackbar = snackbar,
        )
    }
    if (cardOpen) {
        PersonCardSheet(
            login = login,
            displayName = displayName,
            color = kept?.color,
            style = style,
            imageLoader = imageLoader,
            profile = { inbox.person.profileOf(login) },
            blocked = login in blockedLogins,
            note = notes[login].orEmpty(),
            lastWhisper = kept?.whispers.orEmpty().firstOrNull { !it.outgoing }?.text.orEmpty(),
            onBlock = inbox.person::setBlocked,
            onBlockLogin = inbox.person::blockByLogin,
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
            onSave = { inbox.person.setNickname(login, it) },
            onDismiss = { nicknaming = false },
        )
    }
    if (noting) {
        NoteSheet(
            login = login,
            currentNote = notes[login].orEmpty(),
            onSave = { inbox.person.setNote(login, it) },
            onDismiss = { noting = false },
        )
    }
}
