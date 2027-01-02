package me.lesh.chatter.chat

import me.lesh.chatter.auth.Account

/**
 * A ban or timeout of [login] in [channel] that can still be taken back, shown as [name]. It keeps
 * the [account] that gave it, so taking it back after a switch fails rather than running as the next
 * account.
 */
class ModerationUndo(
    val channel: String,
    val login: String,
    val name: String,
    val timeout: Boolean,
    val account: Account,
    /** Who was banned or timed out, if the command knew; [login] may be someone else's by now. */
    val userId: String? = null,
    /** Tells whether the person was banned or timed out again since; then there is nothing left to take back. */
    val given: GivenPenalty? = null,
) {
    /** Twitch lifts a timeout with the same call as a ban. */
    val command: ChatCommand get() = ChatCommand.Unban(login, userId, timeoutOnly = timeout, given)

    companion object {
        /** What takes back [command], run in [channel] as [account]; null if there is nothing to take back. */
        fun after(channel: String, command: ChatCommand, outcome: CommandOutcome, name: String, account: Account?): ModerationUndo? {
            if (!outcome.worked || account == null || outcome.given?.replacedBy?.value != null) return null
            return when (command) {
                is ChatCommand.Ban -> ModerationUndo(channel, command.user, name, timeout = false, account, command.userId, outcome.given)
                is ChatCommand.Timeout -> ModerationUndo(channel, command.user, name, timeout = true, account, command.userId, outcome.given)
                else -> null
            }
        }
    }
}
