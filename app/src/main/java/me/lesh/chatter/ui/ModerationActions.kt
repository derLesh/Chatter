package me.lesh.chatter.ui

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatCommand
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.ModerationUndo
import me.lesh.chatter.chat.PinnedMessage
import me.lesh.chatter.chat.UnbanRequest
import me.lesh.chatter.eventsub.EventSubPlan

// What a moderator does from the chat and the moderation pages.

/** Whether the login lets Chatter list who is in a chat; older logins do not. */
val MainViewModel.listsChatters: Boolean get() = c.chat.listsChatters

/** Whether the login lets Chatter read and answer unban requests; older logins do not. */
val MainViewModel.answersUnbanRequests: Boolean get() = c.chat.unbanRequests.allowed

/** Whether the login lets Twitch tell Chatter what mods do; older logins do not. */
val MainViewModel.readsModeration: Boolean get() = EventSubPlan.readsModeration(c.auth.account?.scopes)

/** Lets the message AutoMod holds in [item] into the chat, or denies it. */
fun MainViewModel.resolveHeld(item: ChatItem, allow: Boolean) {
    c.chat.resolveHeld(item, allow)
}

/** Sets the author of [item] to monitored or restricted, or back; the chat says whether it worked. */
fun MainViewModel.setLowTrust(item: ChatItem, status: LowTrust) {
    val login = item.login ?: return
    c.chat.setLowTrust(item.channel, login, status)
}

/** Who is in [channel]'s chat right now; null when Twitch did not say. */
suspend fun MainViewModel.chattersIn(channel: String): ChatterList? = c.chat.chattersIn(channel)

/** Asks Twitch again for [channel]'s open unban requests; [onFailed] if that did not work. */
fun MainViewModel.reloadUnbanRequests(channel: String, onFailed: () -> Unit) {
    viewModelScope.launch { if (!c.chat.unbanRequests.load(channel)) onFailed() }
}

/** Unbans the chatter of [request] or turns them down, with [answer] for them; [onFailed] if Twitch refused. */
fun MainViewModel.answerUnbanRequest(channel: String, request: UnbanRequest, approve: Boolean, answer: String?, onFailed: () -> Unit) {
    viewModelScope.launch { if (!c.chat.unbanRequests.resolve(channel, request, approve, answer)) onFailed() }
}

/** Ends the timeout or ban of [item]'s author; if Twitch refuses, the chat says why. */
fun MainViewModel.liftPenalty(item: ChatItem) {
    val login = item.login ?: return
    c.chat.runCommand(item.channel, ChatCommand.Unban(login))
}

fun MainViewModel.deleteMessage(item: ChatItem) {
    c.chat.runCommand(item.channel, ChatCommand.Delete(item.id))
}

/** [seconds] null pins until the stream ends. */
fun MainViewModel.pinMessage(item: ChatItem, seconds: Int?) {
    c.chat.runCommand(item.channel, ChatCommand.Pin(item.id, seconds))
}

fun MainViewModel.unpinMessage(pin: PinnedMessage) {
    c.chat.runCommand(pin.item.channel, ChatCommand.Unpin(pin.item.id))
}

/** Keeps the pin of [channel] current while the caller runs it, e.g. while it is on screen. */
suspend fun MainViewModel.followPin(channel: String) = c.chat.pins.follow(channel)

/** [reason] is shown to the chatter; null gives none. */
fun MainViewModel.timeoutUser(item: ChatItem, seconds: Int = 600, reason: String? = null) {
    val login = item.login ?: return
    moderateWithUndo(item, ChatCommand.Timeout(login, seconds, reason))
}

/** [reason] is shown to the chatter; null gives none. */
fun MainViewModel.banUser(item: ChatItem, reason: String? = null) {
    val login = item.login ?: return
    moderateWithUndo(item, ChatCommand.Ban(login, reason))
}

/** Runs [command] on the author of [item] and, once Twitch took it, offers to take it back. */
private fun MainViewModel.moderateWithUndo(item: ChatItem, command: ChatCommand) {
    val account = c.auth.account
    val name = item.displayName ?: item.login ?: return
    viewModelScope.launch {
        val outcome = c.chat.runCommand(item.channel, command, account).await()
        ModerationUndo.after(item.channel, command, outcome, name, account)?.let { offerUndo(ModerationOffer(it)) }
    }
}

/** Lifts the ban or timeout as the account that gave it. If that fails, a pill says so and the chat says why. */
internal fun MainViewModel.undoModeration(undo: ModerationUndo) {
    viewModelScope.launch {
        val outcome = c.chat.runCommand(undo.channel, undo.command, undo.account).await()
        if (!outcome.worked) {
            tell(UiMessage(if (undo.timeout) R.string.undo_timeout_failed else R.string.undo_ban_failed, fill = undo.name))
        }
    }
}
