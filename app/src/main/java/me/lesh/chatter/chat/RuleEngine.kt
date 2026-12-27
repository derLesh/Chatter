package me.lesh.chatter.chat

import com.google.re2j.Pattern as Re2Pattern

/**
 * Applies the user's [ChatRule]s to every arriving message.
 *
 * Rules run in the user's order; the first hide wins. Highlights and notifies continue, so one rule
 * can color a message and another make it notify. Silence and unmention are exceptions and win
 * wherever they stand. Patterns are compiled once; a broken regex never matches instead of
 * throwing in the middle of the chat.
 *
 * User regexes run over text anyone in chat wrote. A backtracking engine (Android's ICU regex, like
 * java.util.regex) can take minutes on `(a+)+$` with a crafted message and cannot be interrupted,
 * which would stall the message path. So user patterns run on RE2/J, linear in the text length. RE2
 * has no lookarounds or backreferences; such patterns are not used, and the rules page says so
 * ([skips]). Telling safe ones apart by shape does not work: `(a|a)*$` and `(a|aa){1,30}$` blow up
 * just like `(a+)+$`.
 */
class RuleEngine(rules: List<ChatRule> = emptyList()) {
    private class Compiled(val rule: ChatRule, val matcher: ItemMatcher)

    private val compiled: List<Compiled> = rules
        .filter { it.enabled && it.isComplete }
        .mapNotNull { rule -> matcherOf(rule)?.let { Compiled(rule, it) } }

    private val hasUnmention = compiled.any { it.rule.action == RuleAction.Unmention }

    val isEmpty: Boolean get() = compiled.isEmpty()

    /**
     * The message after the rules, or null if one hides it. The user's own messages are returned
     * unchanged.
     */
    fun apply(item: ChatItem): ChatItem? {
        if (compiled.isEmpty() || item.isOwn) return item
        val texts = ItemTexts(item)
        // Looked for first: wherever it stands in the list, an unmention beats every notify.
        val unmentioned = hasUnmention && compiled.any { it.rule.action == RuleAction.Unmention && acts(it, texts) }
        var result = if (unmentioned) item.copy(isMention = false, silenced = Silenced.Mention) else item
        for (c in compiled) {
            if (c.rule.action == RuleAction.Unmention || !acts(c, texts)) continue
            when (c.rule.action) {
                RuleAction.Hide -> return null
                RuleAction.Highlight -> result = result.copy(
                    highlight = c.rule.color ?: result.highlight ?: ChatItem.MENTION_HIGHLIGHT,
                )
                RuleAction.Notify -> if (!unmentioned) result = result.copy(
                    isMention = true,
                    highlight = c.rule.color ?: result.highlight,
                )
                RuleAction.Silence -> if (result.silenced == null) result = result.copy(silenced = Silenced.Notification)
                RuleAction.Unmention -> Unit
            }
        }
        return result
    }

    /** The rules that act on [item], in order. */
    fun matching(item: ChatItem): List<ChatRule> {
        val texts = ItemTexts(item)
        return compiled.filter { acts(it, texts) }.map { it.rule }
    }

    private fun acts(c: Compiled, texts: ItemTexts): Boolean =
        (c.rule.channel == null || c.rule.channel.equals(texts.item.channel, ignoreCase = true)) && c.matcher.matches(texts)

    /** What the rules look at, shared by all of them so each text is split into words once. */
    private class ItemTexts(val item: ChatItem) {
        val message = TextWords(item.text.take(MAX_TEXT))
        val login = TextWords(item.login.orEmpty().take(MAX_TEXT))

        // Most display names are the login in other case, which needs no second look.
        val displayName = item.displayName?.takeUnless { it.equals(item.login, ignoreCase = true) }?.let { TextWords(it.take(MAX_TEXT)) }
    }

    private fun interface ItemMatcher {
        fun matches(texts: ItemTexts): Boolean
    }

    /** One compiled pattern, whichever engine runs it. */
    private fun interface TextMatcher {
        fun containsIn(words: TextWords): Boolean
    }

    companion object {
        /** Twitch's message length limit. */
        private const val MAX_TEXT = 500

        /**
         * Whether a regex rule with [pattern] is skipped because RE2 cannot run it (broken, or
         * needs a lookaround or backreference). The rules page shows it.
         */
        fun skips(pattern: String): Boolean = re2(pattern) == null

        /**
         * Why a regex rule with [pattern] is skipped, or null if it is not. What Java reads but RE2
         * does not is valid and needs a lookaround or backreference; compiling it runs nothing.
         */
        fun problem(pattern: String): PatternProblem? = when {
            re2(pattern) != null -> null
            runCatching { java.util.regex.Pattern.compile(pattern) }.isSuccess -> PatternProblem.Unsupported
            else -> PatternProblem.Broken
        }

        private fun re2(pattern: String): Re2Pattern? =
            runCatching { Re2Pattern.compile(pattern, Re2Pattern.CASE_INSENSITIVE) }.getOrNull()

        private fun matcherOf(rule: ChatRule): ItemMatcher? {
            if (rule.target == RuleTarget.Role) {
                val role = rule.role ?: return null
                return ItemMatcher { texts -> texts.item.badgesTag?.let(role::isIn) == true }
            }
            val pattern = compile(rule) ?: return null
            return when (rule.target) {
                RuleTarget.Author -> ItemMatcher { pattern.containsInName(it) }
                RuleTarget.Any -> ItemMatcher { pattern.containsIn(it.message) || pattern.containsInName(it) }
                else -> ItemMatcher { pattern.containsIn(it.message) }
            }
        }

        private fun TextMatcher.containsInName(texts: ItemTexts) =
            containsIn(texts.login) || texts.displayName?.let(::containsIn) == true

        private fun compile(rule: ChatRule): TextMatcher? {
            if (!rule.regex) {
                // Plain patterns match whole words like a mention, so "sub" does not match
                // "subscribe". Quoted, so nothing in them repeats.
                val word = WordMatcher.of(listOf(rule.pattern)) ?: return null
                return TextMatcher(word::containsIn)
            }
            // Kept and reset, like WordMatcher's, instead of a new one per message.
            val matcher = (re2(rule.pattern) ?: return null).matcher("")
            return TextMatcher { words -> synchronized(matcher) { matcher.reset(words.text).find() } }
        }
    }
}

/** Why a regex rule cannot be used. */
enum class PatternProblem {
    /** Not a regular expression, like an unclosed bracket. */
    Broken,

    /** A lookaround or backreference, which RE2 leaves out so no message can stall the chat. */
    Unsupported,
}
