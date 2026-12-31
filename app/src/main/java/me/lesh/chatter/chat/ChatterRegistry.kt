package me.lesh.chatter.chat

/**
 * Users known in a channel: recent chatters plus Twitch's chatter list where the user moderates.
 * Feeds name autocomplete and lets [MessageBuilder] color "@name" in that user's color.
 *
 * Only touched on [ChatRepository]'s worker.
 */
class ChatterRegistry {
    /** Display name and chat color; the color is null if they never picked one. */
    data class Chatter(val displayName: String, val color: Int?)

    private val perChannel = HashMap<String, LinkedHashMap<String, Chatter>>()

    /**
     * Everyone Twitch lists as present, by lowercase login. Twitch reports no color, so mentions of
     * them are colored from the login until they chat.
     */
    private val present = HashMap<String, Map<String, String>>()

    /** [present]'s entries sorted by display name, once per list rather than on every keystroke. */
    private val presentByName = HashMap<String, List<Map.Entry<String, String>>>()

    fun remember(channel: String, login: String, displayName: String?, color: Int?) {
        val map = perChannel.getOrPut(channel) { LinkedHashMap(64, 0.75f, true) }
        val key = login.lowercase()
        val name = displayName ?: login
        // The get already moves a regular to the end; a new entry only when something changed.
        val known = map[key]
        if (known != null && known.displayName == name && known.color == color) return
        map[key] = Chatter(name, color)
        if (map.size > MAX_CHATTERS) map.remove(map.keys.first())
    }

    /** Replaces the channel's Twitch chatter list (login to display name). */
    fun setPresent(channel: String, users: Map<String, String>) {
        if (users.isEmpty()) {
            present.remove(channel)
            presentByName.remove(channel)
        } else {
            present[channel] = users
            presentByName[channel] = users.entries.sortedBy { it.value }
        }
    }

    /** Drops Twitch's chatter lists of other channels, which only their mods may see. */
    fun keepPresentOnly(channels: Set<String>) {
        present.keys.retainAll(channels)
        presentByName.keys.retainAll(channels)
    }

    /**
     * The chatter if known in this channel. Someone from Twitch's list who has not written yet has
     * no color.
     */
    fun find(channel: String, login: String): Chatter? {
        val key = login.lowercase()
        return perChannel[channel]?.get(key)
            ?: present[channel]?.get(key)?.let { Chatter(it, null) }
    }

    /**
     * The login of the one chatter known in this channel who shows [name], which is the only name most
     * people see of someone who writes it in another script. Null if several share it. Looks at all of
     * them, so it is for names that are no login.
     */
    fun loginShownAs(channel: String, name: String): String? {
        val recent = perChannel[channel].orEmpty()
        val logins = recent.entries.asSequence().filter { it.value.displayName.equals(name, ignoreCase = true) }.map { it.key } +
            present[channel].orEmpty().entries.asSequence().filter { it.key !in recent && it.value.equals(name, ignoreCase = true) }.map { it.key }
        return logins.take(2).toList().singleOrNull()
    }

    /** [login]'s chat color, from any open channel they wrote in. */
    fun colorOf(login: String): Int? {
        val key = login.lowercase()
        return perChannel.values.firstNotNullOfOrNull { it[key]?.color }
    }

    /**
     * Names for autocomplete: recent chatters first, then everyone else Twitch lists. Each once, as
     * the suggestions are told apart by name: Twitch lets several accounts use the same display name
     * in Japanese, Korean or Chinese. [without] has lowercase logins to leave out.
     */
    fun names(channel: String, without: Set<String> = emptySet()): List<String> {
        val recent = perChannel[channel]?.entries?.filter { it.key !in without }?.map { it.value.displayName }?.reversed().orEmpty()
        val seen = perChannel[channel]?.keys.orEmpty()
        val rest = presentByName[channel]?.filter { it.key !in seen && it.key !in without }?.map { it.value }.orEmpty()
        return (recent + rest).distinctBy { it.lowercase() }
    }

    /** Like [names], with each one's login, to start a whisper with them. */
    fun people(channel: String): List<KnownChatter> {
        val recent = perChannel[channel]?.entries?.map { (login, chatter) -> KnownChatter(login, chatter.displayName, chatter.color) }
            ?.reversed().orEmpty()
        val rest = presentByName[channel] ?: return recent
        val seen = perChannel[channel]?.keys.orEmpty()
        return recent + rest.filter { it.key !in seen }.map { KnownChatter(it.key, it.value, null) }
    }

    fun remove(channel: String) {
        perChannel.remove(channel)
        present.remove(channel)
        presentByName.remove(channel)
    }

    fun clear() {
        perChannel.clear()
        present.clear()
        presentByName.clear()
    }

    private companion object {
        const val MAX_CHATTERS = 500
    }
}

/** Someone seen in an open channel; [login] in lower case, [color] null if unknown. */
data class KnownChatter(val login: String, val displayName: String, val color: Int?)

/** Who Twitch lists in a chat: [entries] as far as fetched, [total] counting everyone. */
data class ChatterList(val entries: List<Entry>, val total: Int) {
    /** [login] in lower case. */
    data class Entry(val login: String, val name: String)
}
