package me.lesh.chatter.ui.inbox

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.chat.DrawnWhisper
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.util.runCatchingCancellable

// What the inbox does: reading and clearing mentions, and writing whispers.

/** Everyone seen in the open channels, to start a whisper with. */
suspend fun MainViewModel.knownChatters(): List<KnownChatter> = c.chat.knownChatters()

/** [login]'s Twitch account; null if there is none, a failure if Twitch did not answer. */
suspend fun MainViewModel.findUser(login: String): Result<HelixUser?> =
    runCatchingCancellable { c.helix.users(listOf(login)).firstOrNull() }

fun MainViewModel.markInboxRead(mention: InboxMention) {
    if (mention.read) return
    viewModelScope.launch { c.inbox.markRead(mention.id) }
}

fun MainViewModel.markInboxRead() {
    viewModelScope.launch { c.inbox.markAllRead() }
}

fun MainViewModel.clearInbox() {
    viewModelScope.launch { c.inbox.clear() }
}

/** Shows the draft for the conversation with [login]. */
fun MainViewModel.showWhisperDraft(login: String) = whisperDraft.show(c.auth.account?.userId, login)

/** See [me.lesh.chatter.ui.WhisperDraft.leave]. */
fun MainViewModel.leaveWhisperDraft(login: String) = whisperDraft.leave(c.auth.account?.userId, login)

/**
 * Sends the whisper written to [login] and empties the input; it shows in the conversation
 * while it is sent. False without an account to send it as.
 */
fun MainViewModel.sendWhisper(login: String, userId: String?): Boolean {
    val account = c.auth.account?.userId ?: return false
    val typed = whisperDraft.text
    val text = typed.text.trim()
    if (text.isEmpty()) return true
    c.whisperOutbox.send(account, login, userId, text)
    whisperDraft.sent(account, login, typed)
    return true
}

fun MainViewModel.retryWhisper(id: String) = c.whisperOutbox.retry(id)

fun MainViewModel.deleteUnsentWhisper(id: String) = c.whisperOutbox.delete(id)

/** The active account's user id, to tell its whispers being sent from another account's. */
val MainViewModel.ownUserId: String? get() = c.auth.account?.userId

/** Puts [text] into the whisper to send it again, with the cursor at its end. */
fun MainViewModel.reuseInWhisper(text: String) {
    autocomplete.onWhisperTextChange(TextFieldValue(text, TextRange(text.length)))
}

/** See [me.lesh.chatter.chat.ChatRepository.drawWhispers]. */
suspend fun MainViewModel.drawWhispers(whispers: List<InboxWhisper>, drawnBefore: Map<String, DrawnWhisper>): Map<String, DrawnWhisper> =
    c.chat.drawWhispers(whispers, drawnBefore)

fun MainViewModel.markConversationRead(conversation: WhisperConversation) {
    viewModelScope.launch { c.whisperInbox.markConversationRead(conversation) }
}

fun MainViewModel.clearConversation(conversation: WhisperConversation) {
    viewModelScope.launch { c.whisperInbox.clearConversation(conversation) }
}

fun MainViewModel.markWhispersRead() {
    viewModelScope.launch { c.whisperInbox.markAllRead() }
}

fun MainViewModel.clearWhispers() {
    viewModelScope.launch { c.whisperInbox.clear() }
}
