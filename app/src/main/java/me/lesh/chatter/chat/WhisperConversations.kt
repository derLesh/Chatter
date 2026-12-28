package me.lesh.chatter.chat

/** Everything exchanged with one person in whispers; see [conversationsOf]. */
data class WhisperConversation(
    /** Their user id, or their login while no whisper carries one. */
    val key: String,
    /** Lower case; the newest one, after a change of name. */
    val login: String,
    val userId: String?,
    val displayName: String,
    /** ARGB from their whispers, or null if they never picked a color. */
    val color: Int?,
    /** Newest first. */
    val whispers: List<InboxWhisper>,
    val unread: Int,
) {
    val latest: InboxWhisper get() = whispers.first()
}

/**
 * [whispers], newest first, as one conversation per person, the most recent first. Twitch numbers
 * whispers per thread, but a thread is always between the same two people, so the person is
 * enough. They are known by user id, which survives a change of name; whispers without one (older
 * ones, or sent ones whose recipient was not looked up) join by login.
 */
fun conversationsOf(whispers: List<InboxWhisper>): List<WhisperConversation> {
    // A login can pass to someone else after a rename; its newest owner takes the id-less ones.
    val idOfLogin = HashMap<String, String>()
    for (whisper in whispers) {
        whisper.userId?.let { idOfLogin.putIfAbsent(whisper.login.lowercase(), it) }
    }
    // Prefixed, so an all-digit login cannot be taken for someone's id.
    return whispers.groupBy { whisper ->
        val login = whisper.login.lowercase()
        (whisper.userId ?: idOfLogin[login])?.let { "id:$it" } ?: "login:$login"
    }.map { (key, messages) ->
        val login = messages.first().login.lowercase()
        val received = messages.filterNot { it.outgoing }
        WhisperConversation(
            key = key,
            login = login,
            userId = messages.firstNotNullOfOrNull { it.userId },
            // Their own whispers carry their spelling; ours only what we typed.
            displayName = (received.firstOrNull { it.login.equals(login, ignoreCase = true) } ?: messages.first()).displayName,
            color = received.firstNotNullOfOrNull { it.color },
            whispers = messages,
            unread = received.count { !it.read },
        )
    }
}

/**
 * The other person in a whisper conversation, known by user id, which survives a change of name,
 * or by login while no whisper carries one.
 */
data class WhisperPartner(val login: String, val userId: String?) {
    /** Whether [whisper] came from this person or went to them. */
    fun isWith(whisper: InboxWhisper): Boolean =
        if (userId != null && whisper.userId != null) whisper.userId == userId
        else whisper.login.equals(login, ignoreCase = true)
}

/**
 * The conversation with the person behind [login] and [userId]. An older login still finds them,
 * as from a notification posted before they changed their name.
 */
fun List<WhisperConversation>.conversationWith(login: String, userId: String?): WhisperConversation? {
    userId?.let { id -> firstOrNull { it.userId == id } }?.let { return it }
    // Twitch gives a login that became free to someone else: with another id, it is another person.
    val candidates = if (userId == null) this else filter { it.userId == null }
    return candidates.firstOrNull { it.login.equals(login, ignoreCase = true) }
        // Under a name they had before: their whispers keep the login they were sent under.
        ?: candidates.firstOrNull { conversation -> conversation.whispers.any { it.login.equals(login, ignoreCase = true) } }
}
