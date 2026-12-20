package me.lesh.chatter.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.util.runCatchingCancellable

// The lists the user keeps: blocked chatters, hidden emotes and badges, nicknames, notes, saved
// messages and snippets.

/**
 * Blocks or unblocks on Twitch. Needs the Twitch id from the user card's profile, so it is
 * offered once that loaded.
 */
fun MainViewModel.setBlocked(user: HelixUser, blocked: Boolean) {
    viewModelScope.launch {
        val target = HelixBlockedUser(user.id, user.login, user.displayName)
        if (!c.blocked.setBlocked(target, blocked)) tell(UiMessage(R.string.error_block_failed))
    }
}

fun MainViewModel.unblock(user: HelixBlockedUser) {
    viewModelScope.launch {
        if (!c.blocked.setBlocked(user, blocked = false)) tell(UiMessage(R.string.error_block_failed))
    }
}

/** Blocks someone by typed name; Twitch only takes ids, so the login is looked up first. */
fun MainViewModel.blockByLogin(login: String) {
    viewModelScope.launch {
        val clean = login.trim().removePrefix("@").lowercase()
        val user = runCatchingCancellable { c.helix.users(listOf(clean)).firstOrNull() }.getOrNull()
        if (user == null) {
            tell(UiMessage(R.string.error_user_unknown))
            return@launch
        }
        val target = HelixBlockedUser(user.id, user.login, user.displayName)
        if (!c.blocked.setBlocked(target, blocked = true)) tell(UiMessage(R.string.error_block_failed))
    }
}

/** Shows [emote] as its name from now on: in [channel] only, or everywhere for null. */
fun MainViewModel.hideEmote(emote: Emote, channel: String?) {
    viewModelScope.launch { tellIfFull(c.hiddenEmotes.hide(emote, channel)) }
}

fun MainViewModel.showEmote(hidden: HiddenEmote) {
    viewModelScope.launch { c.hiddenEmotes.show(hidden) }
}

/** Leaves every badge of [badge]'s kind out, in every channel. */
fun MainViewModel.hideBadge(badge: Badge) {
    viewModelScope.launch { tellIfFull(c.hiddenBadges.hide(badge)) }
}

/** Shows the kind of badge [kind] names again; see [Badge.kind]. */
fun MainViewModel.showBadge(kind: String) {
    viewModelScope.launch { c.hiddenBadges.show(kind) }
}

/** One badge of every kind loaded so far; see [me.lesh.chatter.badges.BadgeRepository.knownKinds]. */
fun MainViewModel.knownBadgeKinds(): List<Badge> = c.badges.knownKinds()

/** Sets a nickname for a chatter in every channel. Blank clears it. */
fun MainViewModel.setNickname(login: String, nickname: String) {
    viewModelScope.launch { tellIfFull(c.nicknames.set(login, nickname)) }
}

/** Keeps a private note on a chatter for every channel. Blank removes it. */
fun MainViewModel.setNote(login: String, note: String) {
    viewModelScope.launch { tellIfFull(c.notes.set(login, note)) }
}

/** Keeps [item] under Inbox → Saved and says so in the chat. */
fun MainViewModel.saveMessage(item: ChatItem) {
    viewModelScope.launch {
        tell(
            if (c.saved.save(SavedMessage.of(item))) UiMessage(R.string.saved_message_done, tone = PillTone.Success)
            else UiMessage(R.string.saved_messages_full),
        )
    }
}

fun MainViewModel.unsaveMessage(id: String) {
    viewModelScope.launch { c.saved.remove(id) }
}

/** Adds [text] as a snippet, or edits the one with [id]; false when there is no room left. */
suspend fun MainViewModel.putSnippet(text: String, id: String? = null): Boolean = c.saved.putSnippet(text, id)

fun MainViewModel.removeSnippet(id: String) {
    viewModelScope.launch { c.saved.removeSnippet(id) }
}

suspend fun MainViewModel.drawSaved(saved: List<SavedMessage>): List<ChatItem> = c.chat.drawSaved(saved)
