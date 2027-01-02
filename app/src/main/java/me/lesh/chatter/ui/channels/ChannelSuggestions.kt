package me.lesh.chatter.ui.channels

import me.lesh.chatter.net.HelixChannelSearch

data class ChannelSuggestion(val channel: HelixChannelSearch, val moderated: Boolean)

/** What Twitch's channel search told. */
sealed interface ChannelSearch {
    data class Found(val channels: List<HelixChannelSearch>) : ChannelSearch
    data object NeedsLogin : ChannelSearch
    data object Failed : ChannelSearch
}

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
    /** What was typed when [results] were asked for. */
    resultsFor: String? = query,
): List<ChannelSuggestion> {
    val typed = query.trim()
    if (typed.isEmpty()) return emptyList()
    // Until the new ones are there, the old ones stay as far as they still fit.
    val found = if (resultsFor == query) results else results.filter { it.login.contains(typed, ignoreCase = true) || it.displayName.contains(typed, ignoreCase = true) }
    val searched = found.associateBy { it.id }
    val matches = moderated
        .filter { it.login.startsWith(typed, ignoreCase = true) || it.displayName.startsWith(typed, ignoreCase = true) }
        .map { ch ->
            searched[ch.id]?.let { same ->
                ch.copy(isLive = ch.isLive || same.isLive, thumbnailUrl = ch.thumbnailUrl.ifEmpty { same.thumbnailUrl })
            } ?: ch
        }
        .sortedWith(compareByDescending<HelixChannelSearch> { it.isLive }.thenBy { it.login.lowercase() })
    val matchedIds = matches.mapTo(HashSet()) { it.id }
    val others = found.filter { it.id !in matchedIds }.map { ChannelSuggestion(it, moderated = false) }
    // Twitch can repeat a channel from one page to the next, and two rows with the same id close the app.
    return (matches.map { ChannelSuggestion(it, moderated = true) } + others).distinctBy { it.channel.id }
}
