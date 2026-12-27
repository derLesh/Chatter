package me.lesh.chatter.ui.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import me.lesh.chatter.chat.DrawnWhisper
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.OutgoingWhisper
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.chat.WhisperOutbox
import me.lesh.chatter.chat.WhisperPartner
import me.lesh.chatter.chat.conversationWith
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.PickerEmotes
import me.lesh.chatter.ui.WordSuggestions
import me.lesh.chatter.ui.launchOnMain

/** A conversation as its page shows it. */
internal data class ShownConversation(
    val partner: WhisperPartner,
    /** What the inbox keeps of it; null while nothing was exchanged. */
    val kept: WhisperConversation?,
    /** Those Twitch has not accepted yet, or refused. */
    val unsent: List<OutgoingWhisper>,
    /** [kept] and [unsent] together, newest first. */
    val whispers: List<InboxWhisper>,
)

/** The conversation with [target]: what was exchanged, and the whisper being written. */
internal class WhisperViewModel(
    private val target: WhisperTarget,
    drafts: WhisperDrafts,
    settings: StateFlow<Settings>,
    val emotes: PickerEmotes,
    /** Changes when an emote a whisper can show does; see [me.lesh.chatter.emotes.EmoteRepository.globalVersion]. */
    val emoteVersion: StateFlow<Int>,
    private val ownUserId: () -> String?,
    conversations: StateFlow<List<WhisperConversation>>,
    private val outbox: WhisperOutbox,
    /** Whose whispers arrive read and without a notification, as their conversation is on screen. */
    private val onScreen: MutableStateFlow<WhisperPartner?>,
    private val markRead: suspend (WhisperConversation) -> Unit,
    private val clear: suspend (WhisperConversation) -> Unit,
    /** See [me.lesh.chatter.chat.ChatRepository.drawWhispers]. */
    val draw: suspend (whispers: List<InboxWhisper>, drawnBefore: Map<String, DrawnWhisper>) -> Map<String, DrawnWhisper>,
    /** Everyone seen in the open channels: a whisper belongs to none, so it completes all of them. */
    private val names: suspend () -> List<String>,
    rememberEmote: suspend (String) -> Unit,
    /** Outlives the conversation, which deleting it closes at once. */
    private val lastingScope: CoroutineScope,
    worker: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    val conversation: StateFlow<ShownConversation> = combine(conversations, outbox.whispers, ::shown)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), shown(conversations.value, outbox.whispers.value))

    private fun shown(conversations: List<WhisperConversation>, outgoing: List<OutgoingWhisper>): ShownConversation {
        val kept = conversations.conversationWith(target.login, target.userId)
        val partner = WhisperPartner(kept?.login ?: target.login, kept?.userId ?: target.userId)
        val whispers = kept?.whispers.orEmpty()
        if (outgoing.isEmpty()) return ShownConversation(partner, kept, emptyList(), whispers)
        // One Twitch accepted is the inbox's from then on, under the same id.
        val accepted = whispers.mapTo(HashSet()) { it.id }
        val unsent = outgoing.filter { it.owner == ownUserId() && it.isTo(partner) && it.id !in accepted }
        return ShownConversation(
            partner,
            kept,
            unsent,
            whispers = if (unsent.isEmpty()) whispers else (unsent.map { it.asInboxWhisper() } + whispers).sortedByDescending { it.timestamp },
        )
    }

    @Volatile
    private var gatheredNames: Pair<Long, List<String>>? = null

    /**
     * [names], gathered again only after a few seconds: they are every open channel's chatters,
     * thousands with a few busy ones, and gathering them holds up the chat.
     */
    private suspend fun recentNames(): List<String> {
        val gathered = gatheredNames
        if (gathered != null && System.nanoTime() - gathered.first < NAMES_FRESH_NS) return gathered.second
        return names().also { gatheredNames = System.nanoTime() to it }
    }

    val draft: WhisperDraft = run {
        val account = ownUserId()
        val login = conversation.value.partner.login
        WhisperDraft(
            start = drafts[account, login],
            scope = viewModelScope,
            words = WordSuggestions(
                settings = settings,
                emotesFor = emotes.listed::forChannel,
                namesIn = { recentNames() },
                emoji = emotes.emoji,
                rememberEmote = { name -> lastingScope.launchOnMain { rememberEmote(name) } },
            ),
            worker = worker,
            keep = { drafts[account, login] = it },
        )
    }

    fun showing(partner: WhisperPartner) {
        onScreen.value = partner
    }

    /** [partner]'s conversation is gone from the screen; one opened in its place stays. */
    fun left(partner: WhisperPartner) {
        onScreen.compareAndSet(partner, null)
    }

    /**
     * Sends the draft and empties the input; it shows in the conversation while it is sent. False
     * without an account to send it as.
     */
    fun send(): Boolean {
        val account = ownUserId() ?: return false
        draft.finish()
        val text = draft.text.text.trim()
        if (text.isEmpty()) return true
        val partner = conversation.value.partner
        outbox.send(account, partner.login, partner.userId, text)
        draft.clear()
        return true
    }

    fun retry(id: String) = outbox.retry(id)

    fun deleteUnsent(id: String) = outbox.delete(id)

    fun markRead() {
        val unread = conversation.value.kept?.takeIf { it.unread > 0 } ?: return
        lastingScope.launchOnMain { markRead(unread) }
    }

    fun delete() {
        conversation.value.unsent.forEach { deleteUnsent(it.id) }
        val kept = conversation.value.kept ?: return
        lastingScope.launchOnMain { clear(kept) }
    }
}

private const val NAMES_FRESH_NS = 10_000_000_000L
