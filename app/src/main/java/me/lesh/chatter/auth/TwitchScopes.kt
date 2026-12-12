package me.lesh.chatter.auth

/**
 * The scopes Chatter asks for, all at login. That includes what only planned features need: a token
 * cannot gain scopes, so each one added later sends every user to log in again. Left out is what
 * reaches past the chat, like the stream key, the email address or the videos.
 */
object TwitchScopes {
    val ALL = listOf(
        // The chat itself, over IRC.
        "chat:read", "chat:edit",
        // The user's own emotes in the picker, and the follow count on the account page.
        "user:read:emotes", "user:read:follows",
        // /color.
        "user:manage:chat_color",
        // Whispers arrive over IRC only for tokens with whispers:read. Sending goes through Helix,
        // which wants user:manage:whispers.
        "whispers:read", "user:manage:whispers",
        // The block list, blocking from the user card, and /block.
        "user:read:blocked_users", "user:manage:blocked_users",
        // The chatter list for name suggestions; Twitch only answers where the user moderates.
        "moderator:read:chatters",
        // Moderator commands and the user card's timeout, ban and delete; only where the user is
        // moderator or broadcaster.
        "moderator:manage:banned_users", "moderator:manage:chat_messages", "moderator:manage:chat_settings",
        "moderator:manage:announcements", "moderator:manage:shoutouts",
        // /shield, and /monitor and /restrict for suspicious chatters.
        "moderator:manage:shield_mode", "moderator:manage:suspicious_users",
        // The marks on monitored and restricted chatters' messages, over EventSub, which does not
        // take the manage scope above for it.
        "moderator:read:suspicious_users",
        // /mod, /vip, /mods, /vips and /raid in the user's own channel.
        "channel:manage:moderators", "channel:manage:vips", "channel:manage:raids",
        // /commercial in the user's own channel.
        "channel:edit:commercial",
        // /clip.
        "clips:edit",
        // The names of rewards redeemed with a message in the user's own channel.
        "channel:read:redemptions",
        // Title and category of the user's own channel, from the channel settings, and /marker.
        "channel:manage:broadcast",
        // Messages AutoMod holds, over EventSub, and letting them in or denying them.
        "moderator:manage:automod",
        // With the moderation scopes above: which mod did what, over EventSub. The warnings one is
        // also for /warn.
        "moderator:manage:blocked_terms", "moderator:manage:unban_requests", "moderator:manage:warnings",
        "moderator:read:moderators", "moderator:read:vips",
        // Whether a mod let the user's own message through after AutoMod held it, over EventSub.
        "user:read:chat",
        // The channels the user moderates, suggested first when adding a channel.
        "user:read:moderated_channels",

        // Not used yet. Sending chat and whispers over EventSub, and the user's subs.
        "user:write:chat", "user:read:whispers", "user:read:subscriptions",
        // Not used yet. More moderation: AutoMod settings and how long someone follows.
        "moderator:manage:automod_settings", "moderator:read:followers",
        // Not used yet. The user's own channel: snoozing ads, polls, predictions, rewards, subs,
        // bits, hype trains, goals and charity.
        "channel:moderate", "channel:manage:ads",
        "channel:manage:polls", "channel:manage:predictions", "channel:manage:redemptions",
        "channel:read:subscriptions", "bits:read", "channel:read:hype_train", "channel:read:goals",
        "channel:read:charity",
    )

    /**
     * Whether a token with [granted] may use [scope]. [granted] is null for accounts stored before
     * scopes were kept; those may try and Twitch decides.
     */
    fun allows(granted: Set<String>?, scope: String): Boolean = granted == null || scope in granted

    /**
     * Scopes Chatter uses that [granted] lacks, e.g. from a login by an older version. Logging in
     * again asks for them.
     */
    fun missing(granted: Set<String>?): Set<String> = if (granted == null) emptySet() else ALL.toSet() - granted
}
