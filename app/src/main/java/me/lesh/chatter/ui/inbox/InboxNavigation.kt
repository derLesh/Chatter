package me.lesh.chatter.ui.inbox

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.util.INBOX_TAB_SAVED
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

/** Who a whisper conversation is with; enough to open one before anything was exchanged. */
@Serializable
data class WhisperTarget(val login: String, val userId: String?, val displayName: String)

/**
 * Where in the inbox the user is. The window keeps it: a notification or a user card asks for a
 * place before the inbox is open, and a conversation is still there when a screen over it closes.
 */
internal class InboxNavigation {
    /** The tab the shortcut or a notification asked for. Cleared by the inbox after switching. */
    val requestedTab = MutableStateFlow<Int?>(null)

    /** The whisper conversation that is open, or null for the tabs. */
    val whisperTarget = MutableStateFlow<WhisperTarget?>(null)

    /**
     * The whisper the open conversation should scroll to and flash, found by the search. Cleared by
     * the conversation once it scrolled there.
     */
    val requestedWhisper = MutableStateFlow<String?>(null)

    /**
     * Opens the conversation with [login], from a user card, a notification, its row or a new
     * whisper; [at] is the id of a whisper to scroll to.
     */
    fun openWhisper(login: String, userId: String?, displayName: String?, at: String? = null) {
        toReopen = null
        val open = whisperTarget.value
        // A notification knows less about the person than their row; the open conversation would
        // slide in over itself and then count as closed.
        val alreadyOpen = open?.login == login.lowercase() && (userId == null || open.userId == null || userId == open.userId)
        if (!alreadyOpen) whisperTarget.value = WhisperTarget(login.lowercase(), userId, displayName ?: login)
        requestedWhisper.value = at
        requestedTab.value = INBOX_TAB_WHISPERS
    }

    fun closeWhisper() {
        toReopen = null
        whisperTarget.value = null
        requestedWhisper.value = null
    }

    private var account: String? = null
    private var accountKnown = false

    /** The conversation Android saved, until [useAccount] says whether its account is still active. */
    private var toReopen: SavedConversation? = null

    /** The open conversation, for when Android ends the process in the background. */
    fun save(): String? {
        val open = whisperTarget.value?.let { target -> account?.let { SavedConversation(it, target) } }
        return (open ?: toReopen)?.let { AppJson.encodeToString(it) }
    }

    /** Only before the first [useAccount]. */
    fun restore(saved: String) {
        toReopen = runCatching { AppJson.decodeFromString<SavedConversation>(saved) }.getOrNull()
    }

    /**
     * Closes the open conversation once another account, or none, takes over: it was with the one
     * before. Not on the first account known, which a notification may have opened it for.
     */
    fun useAccount(userId: String?) {
        if (accountKnown && userId != account) closeWhisper()
        toReopen?.takeIf { it.account == userId }?.let { whisperTarget.value = it.target }
        toReopen = null
        account = userId
        accountKnown = true
    }

    /** Opens [tab] itself, also when a conversation covers the tabs. */
    fun openTab(tab: Int) {
        closeWhisper()
        requestedTab.value = tab
    }

    fun openSaved() = openTab(INBOX_TAB_SAVED)
}

@Serializable
private class SavedConversation(val account: String, val target: WhisperTarget)
