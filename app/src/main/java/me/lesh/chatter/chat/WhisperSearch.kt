package me.lesh.chatter.chat

/** What a search of the whispers found: [people] by name, [whispers] by their text, newest first. */
data class WhisperSearchResult(
    val people: List<WhisperConversation>,
    val whispers: List<WhisperMatch>,
) {
    val isEmpty: Boolean get() = people.isEmpty() && whispers.isEmpty()
}

/** A whisper whose text matched, with the conversation it belongs to. */
data class WhisperMatch(val conversation: WhisperConversation, val whisper: InboxWhisper)

/**
 * The conversations whose person matches [query] by display name, login or the nickname given
 * in Chatter, and the whispers that contain it. Case is ignored; an @ before a name is too, since
 * that is how names are written in chat.
 */
fun searchWhispers(
    conversations: List<WhisperConversation>,
    query: String,
    /** By lower-case login. */
    nicknames: Map<String, String>,
): WhisperSearchResult {
    val text = query.trim()
    if (text.isEmpty()) return WhisperSearchResult(emptyList(), emptyList())
    val name = text.removePrefix("@")
    val people = if (name.isEmpty()) emptyList() else conversations.filter { conversation ->
        conversation.displayName.contains(name, ignoreCase = true) ||
            conversation.login.contains(name, ignoreCase = true) ||
            nicknames[conversation.login]?.contains(name, ignoreCase = true) == true
    }
    val whispers = conversations
        .flatMap { conversation ->
            conversation.whispers.filter { it.text.contains(text, ignoreCase = true) }.map { WhisperMatch(conversation, it) }
        }
        .sortedByDescending { it.whisper.timestamp }
    return WhisperSearchResult(people, whispers)
}

/**
 * [text] cut so that the first match of [query] shows in a row of two lines: words well before it
 * give way to an ellipsis. A match near the start leaves the text as it is.
 */
fun excerptAround(text: String, query: String, lead: Int = EXCERPT_LEAD): String {
    val at = text.indexOf(query.trim(), ignoreCase = true)
    if (at <= lead) return text
    // From the first word that starts within the lead, so the excerpt does not open with half of one.
    val space = text.indexOf(' ', at - lead - 1).takeIf { it in 0 until at }
    val from = space?.plus(1) ?: (at - lead)
    return "…" + text.substring(from)
}

/** How many characters of a whisper stay in front of its match; about half a row on a phone. */
private const val EXCERPT_LEAD = 24
