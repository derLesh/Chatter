package me.lesh.chatter.util

import me.lesh.chatter.chat.CommandParser
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.TwitchSmileys

/** Input autocomplete helpers, free of Android for the tests. */
object Autocomplete {
    /** The word the cursor is in, from its start to the next space or line break; [finished] if the cursor is past that space. */
    data class Word(val start: Int, val end: Int, val text: String, val finished: Boolean = false)

    fun currentWord(typed: String, cursor: Int): Word? {
        // Twitch finds no emote next to a full-width space, but Chatter takes one between a command's words.
        val text = if (isCommand(typed)) typed.replace('\u3000', ' ') else typed
        var start = cursor
        while (start > 0 && !text[start - 1].endsWord()) start--
        var end = cursor
        while (end < text.length && !text[end].endsWord()) end++
        if (start == end) return null
        return Word(start, end, text.substring(start, end))
    }

    private fun Char.endsWord() = this == ' ' || this == '\n'

    /** The word the cursor has just left with a space. */
    fun finishedWord(text: String, cursor: Int): Word? {
        if (cursor < 1 || cursor > text.length || text[cursor - 1] != ' ') return null
        return currentWord(text, cursor - 1)?.copy(finished = true)
    }

    /** Whether [text] is a command, whose words are names and numbers; /me is a message. */
    fun isCommand(text: String): Boolean = CommandParser.plain(text).startsWith("/") && !CommandParser.isAction(text)

    private val byLength = compareBy<Emote>({ it.name.length }, { TwitchSmileys.order(it.name) }, { it.name })

    /**
     * Exact-case prefix, then case-insensitive prefix, then substring; shorter names first within
     * each group, so "LUL" comes before "LULW". A Twitch smiley typed another way, like ":-)", counts
     * as an exact match.
     */
    fun rankEmotes(query: String, emotes: List<Emote>, limit: Int = 40): List<Emote> {
        if (query.isEmpty()) return emptyList()
        val smiley = TwitchSmileys.typedBy(query)
        val exact = ArrayList<Emote>()
        val prefix = ArrayList<Emote>()
        val contains = ArrayList<Emote>()
        for (e in emotes) when {
            e.name.startsWith(query) || e.name == smiley -> exact += e
            e.name.startsWith(query, ignoreCase = true) -> prefix += e
            e.name.contains(query, ignoreCase = true) -> contains += e
        }
        return (exact.sortedWith(byLength) + prefix.sortedWith(byLength) + contains.sortedWith(byLength)).take(limit)
    }

    /** Keeps recency order (most recently active first), prefix matches first. */
    fun rankUsers(query: String, users: List<String>, limit: Int = 30): List<String> = rankUsers(query, users, limit) { listOf(it) }

    /** Like the other [rankUsers], for users who can be found by any of [namesOf]. */
    fun <T> rankUsers(query: String, users: List<T>, limit: Int, namesOf: (T) -> List<String>): List<T> {
        val q = query.removePrefix("@")
        if (q.isEmpty()) return users.take(limit)
        val (prefix, rest) = users.partition { user -> namesOf(user).any { it.startsWith(q, ignoreCase = true) } }
        return (prefix + rest.filter { user -> namesOf(user).any { it.contains(q, ignoreCase = true) } }).take(limit)
    }

    /** Replaces [word] with [replacement] and a space. Returns the new text and cursor position. */
    fun replace(text: String, word: Word, replacement: String, space: Boolean = true): Pair<String, Int> {
        val after = text.substring(word.end)
        if (!space) return text.substring(0, word.start) + replacement + after to word.start + replacement.length
        val insert = if (after.startsWith(" ")) replacement else "$replacement "
        val newText = text.substring(0, word.start) + insert + after
        return newText to (word.start + insert.length + if (after.startsWith(" ")) 1 else 0)
    }

    /** Inserts [value] at [cursor], adding spaces around it where needed. */
    fun insert(text: String, cursor: Int, value: String): Pair<String, Int> {
        val before = text.substring(0, cursor)
        val after = text.substring(cursor)
        val lead = if (before.isEmpty() || before.last().endsWord()) "" else " "
        val insert = "$lead$value "
        return (before + insert + after.trimStart(' ')) to (before.length + insert.length)
    }

    /**
     * Deletes the selected text, whichever way it was selected. Without one the word before the
     * cursor goes with the spaces after it, so what [insert] put in is gone in one step. Right after
     * a line break only the break goes. Returns the new text and cursor position.
     */
    fun deleteWordBackward(text: String, selectionStart: Int, selectionEnd: Int): Pair<String, Int> {
        val from = minOf(selectionStart, selectionEnd)
        val to = maxOf(selectionStart, selectionEnd)
        val line = text.substring(0, to).substringAfterLast('\n')
        val start = when {
            from != to -> from
            line.isEmpty() -> (to - 1).coerceAtLeast(0)
            else -> to - line.length + line.trimEnd().dropLastWhile { !it.isWhitespace() }.length
        }
        return text.removeRange(start, to) to start
    }

    /** The emotes [typed] misses by one slip, for when [rankEmotes] finds none; shorter names first. */
    fun emotesOneLetterOff(typed: String, emotes: List<Emote>): List<Emote> =
        if (!canHoldTypo(typed)) emptyList() else emotes.filter { isOneLetterOff(typed, it.name) }.sortedWith(byLength)

    /** Like [emotesOneLetterOff] for [rankUsers], in the order of [users]. */
    fun usersOneLetterOff(typed: String, users: List<String>): List<String> {
        val name = typed.removePrefix("@")
        return if (!canHoldTypo(name)) emptyList() else users.filter { isOneLetterOff(name, it) }
    }

    /**
     * Only what logins and nearly all emote names are made of. In a name in Chinese or Korean one
     * other character is another name, and "hello!" is no slip.
     */
    private fun canHoldTypo(typed: String): Boolean =
        typed.length >= MIN_TYPO_LENGTH && typed.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' || it == '_' } && !typed.all { it in '0'..'9' }

    /**
     * Whether one letter is missing, too many or wrong in [typed], or two neighbors are swapped.
     * [name] has to be long enough too: ordinary words are often one letter from a short emote.
     */
    private fun isOneLetterOff(typed: String, name: String): Boolean {
        if (name.length < MIN_TYPO_LENGTH || name.length - typed.length !in -1..1) return false
        val shorter = minOf(typed.length, name.length)
        var slip = 0
        while (slip < shorter && typed[slip].equals(name[slip], ignoreCase = true)) slip++
        fun sameFrom(inTyped: Int, inName: Int): Boolean {
            val left = typed.length - inTyped
            return left >= 0 && left == name.length - inName && typed.regionMatches(inTyped, name, inName, left, ignoreCase = true)
        }
        val swapped = slip + 1 < shorter && typed[slip].equals(name[slip + 1], ignoreCase = true) && typed[slip + 1].equals(name[slip], ignoreCase = true)
        return sameFrom(slip, slip + 1) || sameFrom(slip + 1, slip) || sameFrom(slip + 1, slip + 1) || (swapped && sameFrom(slip + 2, slip + 2))
    }

    private const val MIN_TYPO_LENGTH = 5
}
