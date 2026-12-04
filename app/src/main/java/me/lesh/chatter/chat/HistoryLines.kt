package me.lesh.chatter.chat

import me.lesh.chatter.irc.IrcMessage

/**
 * An answer of the recent-messages service, read: the messages in it, and what moderators deleted
 * by then, also of messages the chat already had. Old timeouts and bans do nothing beyond that:
 * the user's own may be over, and the chat says nothing about them.
 */
class HistoryLines(lines: List<String>) {
    /** When a user was timed out or banned: on Twitch's clock, and on the service's. */
    private class Cleared(val sentAt: Long, val receivedAt: Long)

    private val messages = ArrayList<IrcMessage>(lines.size)
    private val deletedIds = HashSet<String>()
    private val clearedLogins = HashMap<String, Cleared>()

    init {
        // The service also marks everything before a /clear. Those stay readable here, as they do
        // when it happens live, unless another line deletes them.
        val marked = HashSet<String>()
        for (line in lines) {
            val msg = IrcMessage.parse(line) ?: continue
            when (msg.command) {
                "PRIVMSG", "USERNOTICE" -> {
                    messages += msg
                    if (msg.tagIs("rm-deleted", "1")) msg.tag("id")?.let(marked::add)
                }
                "CLEARMSG" -> msg.tag("target-msg-id")?.let(deletedIds::add)
                "CLEARCHAT" -> {
                    val login = msg.trailing
                    if (login == null) marked.clear() else clear(login, msg)
                }
            }
        }
        deletedIds += marked
    }

    /** The lines are oldest first, so the last one for a login covers the earlier ones. */
    private fun clear(login: String, msg: IrcMessage) {
        val sentAt = msg.tagLong("tmi-sent-ts") ?: msg.tagLong("rm-received-ts") ?: return
        clearedLogins[login] = Cleared(sentAt, msg.tagLong("rm-received-ts") ?: sentAt)
    }

    /** The messages as [build] makes them, without those it leaves out. */
    fun items(build: (IrcMessage) -> ChatItem?): List<ChatItem> =
        messages.mapNotNull { msg -> build(msg)?.let { if (deletes(it)) it.copy(deleted = true) else it } }

    /** Whether a moderator deleted [item]. What its author wrote after a timeout stays. */
    fun deletes(item: ChatItem): Boolean {
        if (item.id in deletedIds) return true
        val cleared = clearedLogins[item.login ?: return false] ?: return false
        // The two clocks are up to half a second apart, and a message from the history has the
        // service's time; see MessageBuilder.
        return item.timestamp <= if (item.historical) cleared.receivedAt else cleared.sentAt
    }
}
