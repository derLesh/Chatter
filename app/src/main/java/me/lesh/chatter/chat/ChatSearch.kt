package me.lesh.chatter.chat

/**
 * A search of the messages loaded in a chat, read from what the user typed: words the message must
 * all contain, and filters written as Chatterino has them, `key:value`. A filter may name several
 * values split by commas, of which one has to match, and `!` in front of it turns it around:
 *
 * - `from:name` the sender, by login, display name or nickname
 * - `badge:mod`, `badge:vip`, `badge:sub`, `badge:broadcaster`, or any other Twitch badge set
 * - `has:link`
 * - `is:mention`, `is:reply`, `is:first-msg`
 *
 * A filter still without a value, as while typing `from:@`, is left out. Anything else with a colon,
 * like a time or a link, is a word. Case is ignored throughout.
 */
data class ChatSearch(val words: List<String>, val conditions: List<SearchCondition>) {
    /** Whether there is nothing to search for, so every message would match. */
    val isEmpty: Boolean get() = words.isEmpty() && conditions.isEmpty()

    /** [nicknames] by lowercase login, for `from:`. */
    fun matches(item: ChatItem, nicknames: Map<String, String>): Boolean {
        if (item.kind == MessageKind.Notice) return false
        if (words.isNotEmpty()) {
            val text = if (item.systemText != null) item.systemText + " " + item.text else item.text
            if (words.any { !text.contains(it, ignoreCase = true) }) return false
        }
        return conditions.all { it.filter.matches(item, nicknames) != it.negated }
    }

    companion object {
        fun parse(query: String): ChatSearch {
            val words = ArrayList<String>()
            val conditions = ArrayList<SearchCondition>()
            for (token in query.split(WHITESPACE)) {
                if (token.isEmpty() || isUnfinished(token.removePrefix("!"))) continue
                val condition = conditionOf(token)
                if (condition != null) conditions += condition else words += token
            }
            return ChatSearch(words, conditions)
        }

        private fun conditionOf(token: String): SearchCondition? {
            val negated = token.startsWith('!')
            val filter = filterOf(if (negated) token.drop(1) else token) ?: return null
            return SearchCondition(filter, negated)
        }

        private fun isUnfinished(token: String) =
            keyOf(token) in FILTER_KEYS && valuesOf(token).isEmpty()

        private fun keyOf(token: String) = token.substringBefore(':', "").lowercase()

        private fun valuesOf(token: String) =
            token.substringAfter(':', "").split(',').map { it.trim().removePrefix("@").lowercase() }.filter { it.isNotEmpty() }

        private fun filterOf(token: String): SearchFilter? {
            val key = keyOf(token)
            val values = valuesOf(token)
            if (values.isEmpty()) return null
            return when (key) {
                "from" -> SearchFilter.From(values.toSet())
                "badge" -> SearchFilter.WithBadge(values.flatMapTo(HashSet()) { BADGE_ALIASES[it] ?: listOf(it) })
                "has", "is" -> values.map { value -> SearchFlag.entries.firstOrNull { it.key == key && it.value == value } ?: return null }
                    .let { SearchFilter.Flagged(it.toSet()) }
                else -> null
            }
        }

        /** The Twitch badge sets a short name stands for; a lead mod is a mod, a founder a sub. */
        private val BADGE_ALIASES = mapOf(
            "mod" to AuthorRole.Moderator.badgeSets,
            "moderator" to AuthorRole.Moderator.badgeSets,
            "sub" to AuthorRole.Subscriber.badgeSets,
            "subscriber" to AuthorRole.Subscriber.badgeSets,
            "streamer" to listOf("broadcaster"),
        )

        private val FILTER_KEYS = setOf("from", "badge", "has", "is")

        private val WHITESPACE = Regex("\\s+")
    }
}

/** A [filter], or with [negated] its opposite. */
data class SearchCondition(val filter: SearchFilter, val negated: Boolean = false)

/**
 * Filters read only what every message has, never its [MessageBody]: a search looks at every message
 * loaded, and building them all for drawing would take seconds.
 */
sealed interface SearchFilter {
    fun matches(item: ChatItem, nicknames: Map<String, String>): Boolean

    /** Lowercase logins, display names or nicknames. */
    data class From(val names: Set<String>) : SearchFilter {
        override fun matches(item: ChatItem, nicknames: Map<String, String>): Boolean {
            val login = item.login?.lowercase() ?: return false
            return login in names ||
                item.displayName?.lowercase() in names ||
                nicknames[login]?.lowercase() in names
        }
    }

    /** A chatter picked from a result: others can have that name as a display name or nickname. */
    data class FromLogin(val login: String) : SearchFilter {
        override fun matches(item: ChatItem, nicknames: Map<String, String>): Boolean = item.login.equals(login, ignoreCase = true)
    }

    /** Twitch badge set ids, as in the `badges` tag. */
    data class WithBadge(val sets: Set<String>) : SearchFilter {
        override fun matches(item: ChatItem, nicknames: Map<String, String>): Boolean =
            item.badgesTag?.splitToSequence(',')?.any { it.substringBefore('/') in sets } == true
    }

    data class Flagged(val flags: Set<SearchFlag>) : SearchFilter {
        override fun matches(item: ChatItem, nicknames: Map<String, String>): Boolean = flags.any { it.matches(item) }
    }
}

/** What `has:` and `is:` ask of a message; [key] and [value] are how they are written. */
enum class SearchFlag(val key: String, val value: String) {
    Link("has", "link") {
        override fun matches(item: ChatItem) = MessageBuilder.hasLink(item.text)
    },
    Mention("is", "mention") {
        override fun matches(item: ChatItem) = item.isMention
    },
    Reply("is", "reply") {
        override fun matches(item: ChatItem) = item.reply != null
    },
    FirstMessage("is", "first-msg") {
        override fun matches(item: ChatItem) = item.isFirstMessage
    },
    ;

    abstract fun matches(item: ChatItem): Boolean
}

/** A message a search found, with the chat [page] it was found on, which a jump goes to. */
data class SearchHit(val page: String, val item: ChatItem)

/**
 * The messages of [lists], each a chat page with its messages, that [search] matches, newest first.
 * Each message is found once: one on several pages, as a channel's own and its combined chat, on
 * the first; a whisper, which every channel holds a copy of, once; and a Shared Chat message, which
 * each channel of the session gets under its own id, as the copy written in the channel itself.
 *
 * [stillWanted] runs before each chat and may throw to end a search nobody waits for anymore.
 */
fun searchChat(
    lists: List<Pair<String, List<ChatItem>>>,
    search: ChatSearch,
    nicknames: Map<String, String>,
    stillWanted: () -> Unit = {},
): List<SearchHit> {
    if (search.isEmpty) return emptyList()
    val hits = LinkedHashMap<String, SearchHit>()
    for ((page, items) in lists) {
        stillWanted()
        for (item in items) {
            if (!search.matches(item, nicknames)) continue
            val key = when {
                item.whisper != null -> "whisper/" + item.id
                item.sharedId != null -> "shared/" + item.sharedId
                else -> item.channel + "/" + item.id
            }
            val found = hits[key]
            if (found == null || (found.item.sourceRoomId != null && item.sourceRoomId == null)) hits[key] = SearchHit(page, item)
        }
    }
    return hits.values.sortedByDescending { it.item.timestamp }
}

/**
 * The filters the search offers as chips, so nobody has to know how they are written. Each adds
 * its [condition] to what was typed.
 */
enum class QuickFilter(val condition: SearchCondition) {
    /** The streamer, the mods and the VIPs: whom a busy chat is often read for. */
    Team(SearchCondition(SearchFilter.WithBadge(setOf("broadcaster", "moderator", "lead_moderator", "vip")))),
    Mentions(SearchCondition(SearchFilter.Flagged(setOf(SearchFlag.Mention)))),
    Links(SearchCondition(SearchFilter.Flagged(setOf(SearchFlag.Link)))),
    FirstMessages(SearchCondition(SearchFilter.Flagged(setOf(SearchFlag.FirstMessage)))),
}

/** This search narrowed by [quickFilters] and, if given, to the chatter [fromLogin]. */
fun ChatSearch.narrowed(quickFilters: Set<QuickFilter>, fromLogin: String?): ChatSearch {
    val from = fromLogin?.let { SearchCondition(SearchFilter.FromLogin(it)) }
    if (quickFilters.isEmpty() && from == null) return this
    return copy(conditions = conditions + quickFilters.map { it.condition } + listOfNotNull(from))
}
