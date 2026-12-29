package me.lesh.chatter.eventsub

import me.lesh.chatter.auth.TwitchScopes

/**
 * Which subscriptions an account needs, from what it may see: its whispers, and what IRC does not
 * carry. A guest opens no socket at all.
 */
object EventSubPlan {
    /**
     * [moderated] are the ids of the joined channels where [userId] is mod or broadcaster, most
     * important first; [visited] those of the joined channels the user had on screen lately, newest
     * first; [raidsFrom] is the one whose raids matter. Null [scopes] are an account stored before
     * scopes were kept; Twitch decides.
     */
    fun subscriptions(
        userId: String,
        scopes: Set<String>?,
        moderated: List<String>,
        visited: List<String> = emptyList(),
        raidsFrom: String? = null,
    ): List<EventSubSubscription> {
        fun allows(scope: String) = TwitchScopes.allows(scopes, scope)
        val autoMod = allows(AUTOMOD_SCOPE)
        val modLog = readsModeration(scopes)
        val suspicious = allows(SUSPICIOUS_SCOPE)
        val unbanRequests = allows(UNBAN_REQUESTS_SCOPE)
        return buildList {
            // These two first, so the limit per socket never leaves them out.
            if (allows(WHISPERS_SCOPE) || allows(WHISPERS_MANAGE_SCOPE)) {
                add(EventSubSubscription(WHISPER_TYPE, "1", mapOf("user_id" to userId)))
            }
            if (raidsFrom != null) add(EventSubSubscription(RAID_TYPE, "1", mapOf("from_broadcaster_user_id" to raidsFrom)))
            for (channelId in moderated) {
                val asMod = mapOf("broadcaster_user_id" to channelId, "moderator_user_id" to userId)
                if (autoMod) {
                    add(EventSubSubscription("automod.message.hold", "2", asMod))
                    add(EventSubSubscription("automod.message.update", "2", asMod))
                }
                if (modLog) add(EventSubSubscription("channel.moderate", "2", asMod))
                if (suspicious) {
                    add(EventSubSubscription("channel.suspicious_user.message", "1", asMod))
                    add(EventSubSubscription("channel.suspicious_user.update", "1", asMod))
                }
                if (unbanRequests) {
                    add(EventSubSubscription("channel.unban_request.create", "1", asMod))
                    add(EventSubSubscription("channel.unban_request.resolve", "1", asMod))
                }
            }
            // AutoMod never holds a mod's message. Only channels the user looked at: they are the
            // ones written in, and every new session subscribes again.
            if (allows(CHAT_SCOPE)) {
                val moderatedSet = moderated.toHashSet()
                for (channelId in visited.asSequence().filter { it !in moderatedSet }.take(MAX_VISITED)) {
                    val asUser = mapOf("broadcaster_user_id" to channelId, "user_id" to userId)
                    add(EventSubSubscription("channel.chat.user_message_hold", "1", asUser))
                    add(EventSubSubscription("channel.chat.user_message_update", "1", asUser))
                }
            }
            // What the raid leaves of the budget.
            for (channelId in visited.take(if (raidsFrom == null) MAX_WITHOUT_SCOPE else MAX_WITHOUT_SCOPE - 1)) {
                add(EventSubSubscription("channel.update", "2", mapOf("broadcaster_user_id" to channelId)))
            }
        }
    }

    /** Whispers the user receives; IRC carries them too, see [me.lesh.chatter.chat.WhisperCopies]. */
    const val WHISPER_TYPE = "user.whisper.message"

    const val RAID_TYPE = "channel.raid"

    const val AUTOMOD_SCOPE = "moderator:manage:automod"

    /** Covers reading them too. */
    const val UNBAN_REQUESTS_SCOPE = "moderator:manage:unban_requests"

    /** Twitch refuses the manage scope here, though it covers reading elsewhere. */
    private const val SUSPICIOUS_SCOPE = "moderator:read:suspicious_users"
    private const val CHAT_SCOPE = "user:read:chat"
    private const val WHISPERS_SCOPE = "user:read:whispers"
    /** Twitch takes it for receiving too. */
    private const val WHISPERS_MANAGE_SCOPE = "user:manage:whispers"

    /** How many of the channels looked at hear of the user's held messages. */
    const val MAX_VISITED = 20

    /**
     * How many subscriptions may need no scope: raids and title changes. Twitch allows an account ten
     * over all its phones; this leaves room for another one.
     */
    const val MAX_WITHOUT_SCOPE = 5

    /** Whether a token with [scopes] may subscribe to `channel.moderate`, which names the mod behind each action. */
    fun readsModeration(scopes: Set<String>?): Boolean = MOD_LOG_SCOPES.all { TwitchScopes.allows(scopes, it) }

    /** `channel.moderate` reports every kind of action, so Twitch wants a scope to read each. */
    private val MOD_LOG_SCOPES = listOf(
        "moderator:manage:banned_users",
        "moderator:manage:chat_messages",
        "moderator:manage:chat_settings",
        "moderator:manage:blocked_terms",
        "moderator:manage:unban_requests",
        "moderator:manage:warnings",
        "moderator:read:moderators",
        "moderator:read:vips",
    )
}
