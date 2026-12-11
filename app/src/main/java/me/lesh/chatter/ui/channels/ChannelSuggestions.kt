package me.lesh.chatter.ui.channels

import me.lesh.chatter.net.HelixChannelSearch

data class ChannelSuggestion(val channel: HelixChannelSearch, val moderated: Boolean)

/**
 * What the add-channel sheet lists for [query]: the [moderated] channels whose name starts with it,
 * live ones first, then Twitch's search [results] without those. Twitch ranks its search by
 * popularity, so a small channel the user moderates would only show up once its name is nearly
 * typed out; nothing shows for an empty query, so the list only appears when asked for.
 */
fun channelSuggestions(
    query: String,
    moderated: List<HelixChannelSearch>,
    results: List<HelixChannelSearch>,
): List<ChannelSuggestion> {
    val typed = query.trim()
    if (typed.isEmpty()) return emptyList()
    val searched = results.associateBy { it.id }
    val matches = moderated
        .filter { it.login.startsWith(typed, ignoreCase = true) || it.displayName.startsWith(typed, ignoreCase = true) }
        .map { ch ->
            searched[ch.id]?.let { found ->
                ch.copy(isLive = ch.isLive || found.isLive, thumbnailUrl = ch.thumbnailUrl.ifEmpty { found.thumbnailUrl })
            } ?: ch
        }
        .sortedWith(compareByDescending<HelixChannelSearch> { it.isLive }.thenBy { it.login.lowercase() })
    val matchedIds = matches.mapTo(HashSet()) { it.id }
    return matches.map { ChannelSuggestion(it, moderated = true) } +
        results.filter { it.id !in matchedIds }.map { ChannelSuggestion(it, moderated = false) }
}
