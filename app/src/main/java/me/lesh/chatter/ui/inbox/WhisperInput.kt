package me.lesh.chatter.ui.inbox

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import coil3.ImageLoader
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.ChannelEmotePicker
import me.lesh.chatter.ui.chat.InputBar
import me.lesh.chatter.ui.chat.SavedTexts
import me.lesh.chatter.ui.drawnTypedEmotes
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.showPill

/**
 * The chat's input, made for whispering [name]. A whisper belongs to no channel, so the emote
 * picker and the suggestions offer what the other person can see too: Twitch emotes the user has
 * and global 7TV, BTTV and FFZ ones. Names come from every open chat, and there are no commands,
 * pictures, chat modes or sending later. The counter runs to the limit Twitch cuts this person's
 * whispers at; see [SendLimits.whisperMaxLength].
 */
@Composable
internal fun WhisperInput(
    vm: WhisperViewModel,
    settings: Settings,
    saved: SavedTexts,
    name: String,
    /** The conversation so far, newest first. */
    whispers: List<InboxWhisper>,
    imageLoader: ImageLoader,
    background: Color,
    snackbar: SnackbarHostState,
) {
    val currentWhispers by rememberUpdatedState(whispers)
    val scope = rememberCoroutineScope()
    val notConnected = stringResource(R.string.error_not_connected)
    val draft = vm.draft
    InputBar(
        value = draft.text,
        onValueChange = draft::onTextChange,
        enabled = true,
        replyTo = null,
        suggestions = draft.suggestions,
        imageLoader = imageLoader,
        onSuggestion = draft::applySuggestion,
        onCancelReply = null,
        emotePicker = { modifier, settled ->
            ChannelEmotePicker(
                vm.emotes,
                channel = null,
                imageLoader,
                modifier,
                settled,
                typed = { draft.text },
                onPick = { draft.insert(it.name) },
                onPickEmoji = { draft.insert(it.value) },
                onDeleteBackward = draft::deleteBackward,
            )
        },
        onSend = {
            if (!vm.send()) scope.launch { snackbar.showPill(notConnected, PillTone.Error) }
        },
        drawnEmotes = drawnTypedEmotes(settings, vm.emotes.version, channel = null) { _, typed -> draft.emoteNamed(typed) },
        // Lazily: the newest few are found long before the end of a conversation.
        recentlySent = { currentWhispers.asSequence().filter { it.outgoing }.map { it.text }.distinct().take(RECENTLY_SENT).toList() },
        onReuseSent = draft::reuse,
        modifier = Modifier
            .fillMaxWidth()
            .background(background)
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
        alwaysCountCharacters = settings.alwaysCountCharacters,
        buildStripe = settings.buildStripe,
        suggestionsOverChat = true,
        saved = saved,
        maxLength = remember(whispers) { SendLimits.whisperMaxLength(whispers) },
        hint = stringResource(R.string.whisper_reply_title, name),
    )
}

/** As many as the chat's input offers. */
private const val RECENTLY_SENT = 3
