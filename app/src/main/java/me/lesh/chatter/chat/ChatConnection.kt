package me.lesh.chatter.chat

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote

/**
 * The chat connection as the chat uses it: incoming messages, sending and state. Opening and
 * closing it is up to the app. An interface so the chat can be tested without a Twitch socket.
 */
interface ChatConnection {
    val messages: Flow<IrcMessage>
    val state: StateFlow<ConnectionState>

    /** The channels Twitch confirmed the JOIN of on the current connection; from then on nothing is missed. */
    val confirmedJoins: StateFlow<Set<String>>

    fun join(channel: String)
    fun part(channel: String)

    /**
     * Sends as [login]. False if the message could not be handed to the connection, also because
     * that is logged in as someone else by now.
     */
    fun sendMessage(login: String, channel: String, text: String, replyParentId: String? = null): Boolean

    /**
     * Makes sure the connection still answers, for when Twitch has not confirmed a sent message: a
     * connection that died unnoticed would otherwise only be found by the silence watchdog.
     */
    fun checkAlive() {}
}

/** Lines the chat writes itself, in the user's language. */
interface ChatNotices {
    fun chatCleared(): String
    fun timeout(name: String, seconds: Int): String
    fun ban(name: String): String

    /** Twitch never answered a message the user sent. */
    fun notConfirmed(): String

    /** More was written while the connection was down than could be loaded. */
    fun messagesMissing(): String

    /** Nobody knows whether anything was written while the connection was down. */
    fun messagesMaybeMissing(): String

    /** Twitch never answered the JOIN of [channel], as with a mistyped name or a suspended channel. */
    fun chatNotOpened(channel: String): String

    /** A command was not run, as [nickname] is what the user calls [logins] and no username. */
    fun nicknameInCommand(nickname: String, logins: List<String>): String
}

/** Counting while messages arrive; implemented by [me.lesh.chatter.stats.StatsRepository]. */
interface ChatStats {
    fun countReceived(channel: String)
    /** [by] is the chatter who wrote the mention, null when unknown. */
    fun countMention(by: TalkedTo?)
    /**
     * [emotes] are the ones in the message and [people] the chatters it speaks to, each once. [at] is
     * when it went out, epoch millis on the phone's clock: it is counted later, maybe after midnight.
     */
    fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long)
}
