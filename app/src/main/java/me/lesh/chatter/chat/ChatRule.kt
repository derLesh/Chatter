package me.lesh.chatter.chat

import kotlinx.serialization.Serializable

/** What a rule looks at: the text, the author's name, either of them, or the author's [AuthorRole]. */
enum class RuleTarget { Message, Author, Any, Role }

/**
 * Who someone is in a chat, by the Twitch badges they wear. Unlike [ChatRole], one author can have
 * several: a VIP is often a subscriber too.
 */
enum class AuthorRole(vararg badgeSets: String) {
    Broadcaster("broadcaster"),
    Moderator("moderator", "lead_moderator"),
    Vip("vip"),

    /** A founder wears that badge instead of the subscriber one. */
    Subscriber("subscriber", "founder"),
    Founder("founder"),
    Staff("staff"),
    ;

    /** Twitch's set ids, as in the `badges` tag. */
    val badgeSets: List<String> = badgeSets.toList()

    // Made once, as every message is checked against them.
    private val asFirst = this.badgeSets.map { "$it/" }
    private val asLater = this.badgeSets.map { ",$it/" }

    /** Whether [badgesTag], like "moderator/1,subscriber/12", has one of the badges. */
    fun isIn(badgesTag: String): Boolean =
        asFirst.any { badgesTag.startsWith(it) } || asLater.any { it in badgesTag }
}

/** What a rule does with a matching message. */
enum class RuleAction {
    /** Highlight only. */
    Highlight,

    /** Highlight and treat as a mention: notification, inbox, unread count. */
    Notify,

    /** Drop the message before it reaches the chat. */
    Hide,

    /** Keep a mention highlighted and in the inbox, without a notification. */
    Silence,

    /**
     * Not a mention, whatever made it one: the user's name in a link, a [Notify] rule, a reply in a
     * followed thread. No notification, inbox entry or mention highlight.
     */
    Unmention,
}

/** What a [RuleAction.Silence] or [RuleAction.Unmention] rule took from a message. */
enum class Silenced {
    Notification,
    Mention,
}

/**
 * A user rule: "when a message looks like this, do that", e.g. a regex for a bot or a color for one
 * streamer's name.
 */
@Serializable
data class ChatRule(
    val id: String,
    /** Plain words (matched whole, like a mention) or a regular expression; see [regex]. */
    val pattern: String,
    val enabled: Boolean = true,
    val regex: Boolean = false,
    val target: RuleTarget = RuleTarget.Message,
    val action: RuleAction = RuleAction.Highlight,
    /** ARGB highlight color, or null for the mention color from the settings. */
    val color: Int? = null,
    /** Channel login the rule is limited to, or null for all channels. */
    val channel: String? = null,
    /** What [RuleTarget.Role] looks for, in place of a [pattern]. */
    val role: AuthorRole? = null,
) {
    /** Whether it says what to look for; without that it matches nothing. */
    val isComplete: Boolean get() = if (target == RuleTarget.Role) role != null else pattern.isNotBlank()

    companion object {
        /** The login in a typed or stored [ChatRule.channel]: people write it as #channel too. */
        fun channelLogin(typed: String?): String? =
            typed?.trim()?.removePrefix("#")?.removePrefix("@")?.lowercase()?.ifBlank { null }
    }
}
