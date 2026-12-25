package me.lesh.chatter.chat

import java.util.regex.Matcher
import java.util.regex.Pattern

/**
 * Finds any of a list of words as a whole word, case-insensitive: "lukas" matches "@lukas" and
 * "Lukas:", not "lukasz". Shared by mentions, the mute list and plain rules.
 *
 * The regex tries every entry at every position, so [TextWords] first rules out what cannot match.
 * It only ever rules out: whether something matches is up to the regex alone.
 *
 * Runs for every message, several times, so the matchers are kept and reset: on Android each new
 * Matcher is a native ICU object, which costs more than the match itself.
 */
class WordMatcher private constructor(entries: List<String>) {
    private val hashes: IntArray

    /** The entries [hashes] stands for: none of them can match a text without one of the hashes. */
    private val hashed: Matcher?

    /** Entries without a hash, like ":)" or "straße", looked for in every text. */
    private val others: Matcher?

    init {
        val hashOf = entries.associateWith { TextWords(it).longestWord() }
        hashes = hashOf.values.filterNotNull().distinct().sorted().toIntArray()
        hashed = matcherFor(entries.filter { hashOf[it] != null })
        others = matcherFor(entries.filter { hashOf[it] == null })
    }

    private val bits = hashes.fold(0L) { bits, hash -> bits or TextWords.bitOf(hash) }

    fun containsIn(text: String): Boolean = containsIn(TextWords(text))

    /** For looking for several matchers in one text, which is split into words only once. */
    internal fun containsIn(words: TextWords): Boolean =
        (hashed != null && words.mayContain(hashes, bits) && finds(hashed, words.text)) ||
            (others != null && finds(others, words.text))

    @Synchronized
    private fun finds(matcher: Matcher, text: String): Boolean = matcher.reset(text).find()

    companion object {
        /** Null when no word is left after trimming, so callers can skip the check. */
        fun of(words: Collection<String>): WordMatcher? {
            val entries = words.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
            return if (entries.isEmpty()) null else WordMatcher(entries)
        }

        private fun matcherFor(entries: List<String>): Matcher? {
            if (entries.isEmpty()) return null
            val pattern = entries.joinToString("|", "(?<![\\p{L}\\p{N}_])(?:", ")(?![\\p{L}\\p{N}_])") { Pattern.quote(it) }
            return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE).matcher("")
        }
    }
}
