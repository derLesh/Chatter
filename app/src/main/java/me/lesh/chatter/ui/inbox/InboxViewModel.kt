package me.lesh.chatter.ui.inbox

import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import me.lesh.chatter.auth.Account
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.InboxMention
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.chat.MentionInboxRepository
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SavedMessages
import me.lesh.chatter.chat.UserPictures
import me.lesh.chatter.chat.WhisperInboxRepository
import me.lesh.chatter.emotes.HiddenEmotes
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.PersonActions
import me.lesh.chatter.ui.UiMessage

/** The inbox's three tabs, and what their conversations share: how whispers look and whom they are with. */
internal class InboxViewModel(
    private val account: () -> Account?,
    private val mentionInbox: MentionInboxRepository,
    private val whisperInbox: WhisperInboxRepository,
    private val saved: SavedMessages,
    private val userPictures: UserPictures,
    val settings: StateFlow<Settings>,
    val powerSaveMode: StateFlow<Boolean>,
    val saveData: StateFlow<Boolean>,
    val hiddenEmotes: StateFlow<HiddenEmotes>,
    /** Changes when the emotes of any channel do. */
    val emoteVersion: StateFlow<Int>,
    /** By lower-case login. */
    val nicknames: StateFlow<Map<String, String>>,
    /** By lower-case login. */
    val notes: StateFlow<Map<String, String>>,
    val blockedLogins: StateFlow<Set<String>>,
    val channels: StateFlow<List<String>>,
    val channelInfo: StateFlow<Map<String, ChannelInfo>>,
    private val images: () -> ImageLoader,
    private val stillImages: () -> ImageLoader,
    private val draw: suspend (List<SavedMessage>) -> List<ChatItem>,
    /** Everyone seen in the open channels, to start a whisper with. */
    val knownChatters: suspend () -> List<KnownChatter>,
    personActions: (tell: suspend (UiMessage) -> Unit) -> PersonActions,
    /** Outlives the inbox: opening a mention marks it read and leaves the inbox at once. */
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    private val _messages = Channel<UiMessage>(Channel.BUFFERED)

    /** What did not work, for the inbox's pill. */
    val messages = _messages.receiveAsFlow()

    val person = personActions(_messages::send)

    val imageLoader: ImageLoader get() = images()
    val staticImageLoader: ImageLoader get() = stillImages()

    /** Empty for a guest. */
    val ownLogin: String get() = account()?.login.orEmpty()
    val ownDisplayName: String get() = account()?.let { it.displayName.ifEmpty { it.login } }.orEmpty()

    val mentions = mentionInbox.mentions
    val mentionUnread = mentionInbox.unreadCount
    val conversations = whisperInbox.conversations
    val whisperUnread = whisperInbox.unreadCount
    val savedMessages = saved.messages
    val snippets = saved.snippets

    /** Profile picture URLs by lower-case login; see [requestPictures]. */
    val pictures = userPictures.urls

    /** Looks up the pictures of [logins], unless the data saver keeps images off. */
    fun requestPictures(logins: Collection<String>) {
        if (!saveData.value) userPictures.request(logins)
    }

    fun markRead(mention: InboxMention) {
        if (mention.read) return
        lastingScope.launch { mentionInbox.markRead(mention.id) }
    }

    fun markMentionsRead() {
        lastingScope.launch { mentionInbox.markAllRead() }
    }

    fun clearMentions() {
        lastingScope.launch { mentionInbox.clear() }
    }

    fun markWhispersRead() {
        lastingScope.launch { whisperInbox.markAllRead() }
    }

    fun clearWhispers() {
        lastingScope.launch { whisperInbox.clear() }
    }

    fun unsaveMessage(id: String) {
        lastingScope.launch { saved.remove(id) }
    }

    /** Adds [text] as a snippet, or edits the one with [id]; false when there is no room left. */
    suspend fun putSnippet(text: String, id: String?): Boolean = saved.putSnippet(text, id)

    fun removeSnippet(id: String) {
        lastingScope.launch { saved.removeSnippet(id) }
    }

    suspend fun drawSaved(messages: List<SavedMessage>): List<ChatItem> = draw(messages)
}
