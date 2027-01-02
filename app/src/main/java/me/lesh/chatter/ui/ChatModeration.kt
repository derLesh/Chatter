package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.chat.ChatCommand
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.CommandOutcome
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.ModerationUndo
import me.lesh.chatter.chat.PinnedMessage
import me.lesh.chatter.chat.replacedText

/**
 * What a moderator does to a message or its author, from the user card and the pin over the chat.
 * It belongs to the chat window rather than to the card: a ban goes on after the card closed, and
 * its undo shows over the chat. The chat itself says why Twitch refused something.
 */
internal class ChatModeration(
    private val scope: CoroutineScope,
    private val run: (channel: String, command: ChatCommand, account: Account?) -> Deferred<CommandOutcome>,
    private val setStatus: (channel: String, login: String, status: LowTrust, account: Account?) -> Unit,
    private val offerUndo: suspend (ModerationUndo) -> Unit,
    private val tell: suspend (UiMessage) -> Unit,
) {
    /**
     * The account the open card was opened as, which changes only together with closing it; see
     * [ChatSheetState.useAccount]. Once another account is active, Chatter refuses what is still
     * tapped as this one.
     */
    var account: Account? = null

    fun delete(item: ChatItem) {
        run(item.channel, ChatCommand.Delete(item.id), account)
    }

    /** [seconds] null pins until the stream ends. */
    fun pin(item: ChatItem, seconds: Int?) {
        run(item.channel, ChatCommand.Pin(item.id, seconds), account)
    }

    fun unpin(pin: PinnedMessage) {
        run(pin.item.channel, ChatCommand.Unpin(pin.item.id), account)
    }

    /** Sets the author of [item] to monitored or restricted, or back. */
    fun setLowTrust(item: ChatItem, status: LowTrust) {
        val login = item.login ?: return
        setStatus(item.channel, login, status, account)
    }

    /** [reason] is shown to the chatter; null gives none. */
    fun timeOut(item: ChatItem, seconds: Int, reason: String?) {
        val login = item.login ?: return
        runWithUndo(item, ChatCommand.Timeout(login, seconds, reason, item.userId))
    }

    /** [reason] is shown to the chatter; null gives none. */
    fun ban(item: ChatItem, reason: String?) {
        val login = item.login ?: return
        runWithUndo(item, ChatCommand.Ban(login, reason, item.userId))
    }

    /** Ends the timeout or ban of [item]'s author; [timeoutOnly] where the card showed a timeout. */
    fun liftPenalty(item: ChatItem, timeoutOnly: Boolean) {
        val login = item.login ?: return
        run(item.channel, ChatCommand.Unban(login, item.userId, timeoutOnly), account)
    }

    /** Runs [command] on the author of [item] and, once Twitch took it, offers to take it back. */
    private fun runWithUndo(item: ChatItem, command: ChatCommand) {
        val account = account
        val name = item.displayName ?: item.login ?: return
        scope.launch {
            val outcome = run(item.channel, command, account).await()
            ModerationUndo.after(item.channel, command, outcome, name, account)?.let { offerUndo(it) }
        }
    }

    /** Lifts the ban or timeout as the account that gave it. If that fails, a pill says so and the chat says why. */
    fun undo(undo: ModerationUndo) {
        scope.launch {
            val outcome = run(undo.channel, undo.command, undo.account).await()
            if (!outcome.worked) {
                val text = undo.given?.replacedBy?.value?.let(::replacedText)
                    ?: if (undo.timeout) R.string.undo_timeout_failed else R.string.undo_ban_failed
                tell(UiMessage(text, fill = undo.name))
            }
        }
    }
}
