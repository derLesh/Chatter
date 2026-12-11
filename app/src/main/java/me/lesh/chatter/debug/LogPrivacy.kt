package me.lesh.chatter.debug

import me.lesh.chatter.crash.CrashLog

/**
 * Takes out of a log line what could tell who uses the app: login secrets, links with their path
 * and query (a channel name or user id is often in there), error pages, email and IP addresses.
 */
internal object LogPrivacy {
    private const val HIDDEN = "[hidden]"

    // Path and query go, the host stays: which service failed is the useful part. Any case, since
    // a link typed in chat can start with "Https://".
    private val URL = Regex("""(?i)\b((?:https?|wss?)://[A-Za-z0-9.-]+(?::\d+)?)[/?#][^\s"'<>)\]]*""")
    private val EMAIL = Regex("""[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}""")
    // An error page can quote what was asked for, a name included; see HttpException.
    private val HTTP_BODY = Regex("""(?s)\b(HTTP \d{3}): .*""")
    private val IPV4 = Regex("""\b(?:\d{1,3}\.){3}\d{1,3}\b""")
    // What may be an IPv6 address: groups of hex digits and colons, maybe with "::" for the zeros
    // left out, an IPv4 address at the end and a zone like %wlan0. isIpv6 decides.
    private val IPV6_CANDIDATE = Regex(
        """(?<![\w:])(?:[0-9A-Fa-f]{0,4}:){2,7}(?:(?:\d{1,3}\.){3}\d{1,3}|[0-9A-Fa-f]{1,4})?(?:%[\w.-]+)?(?![\w:])""",
    )
    private val HEX_GROUP = Regex("[0-9A-Fa-f]{1,4}")

    /** What [clean] does after [CrashLog.hideSecrets], in this order. Internal for tests. */
    internal val RULES = listOf(
        CleaningRule(HTTP_BODY, needs = { "HTTP " in it }) { it.groupValues[1] },
        CleaningRule(URL, needs = { "://" in it }) { "${it.groupValues[1]}/…" },
        CleaningRule(EMAIL, needs = { '@' in it }) { HIDDEN },
        CleaningRule(IPV6_CANDIDATE, needs = { it.count(':') >= 2 }) { if (isIpv6(it.value)) HIDDEN else it.value },
        CleaningRule(IPV4, needs = { it.count('.') >= 3 }) { HIDDEN },
    )

    fun clean(text: String): String = cleanWithoutSecrets(CrashLog.hideSecrets(text))

    /** [clean] for a text [CrashLog.hideSecrets] has already been through. */
    fun cleanWithoutSecrets(text: String): String = RULES.fold(text) { result, rule -> rule.apply(result) }

    /**
     * Whether [text] reads as an IPv6 address: with "::" and at least one group, or written out with
     * at least four groups. A time like 12:30:05 has three and stays; so does a lone "::".
     */
    private fun isIpv6(text: String): Boolean {
        val address = text.substringBefore('%').let { a ->
            // An IPv4 address at the end stands for the last two groups.
            if ('.' in a) a.substringBeforeLast(':') + ":0:0" else a
        }
        val halves = address.split("::")
        if (halves.size > 2) return false
        val groups = halves.flatMap { half -> if (half.isEmpty()) emptyList() else half.split(':') }
        if (groups.any { !HEX_GROUP.matches(it) }) return false
        return if (halves.size == 2) groups.size in 1..7 else groups.size in 4..8
    }

    private fun String.count(char: Char): Int {
        var count = 0
        for (c in this) if (c == char) count++
        return count
    }
}

/**
 * A pattern and what each match is replaced with. [needs] is what a text has to contain before the
 * pattern can match it at all: a plain search, far cheaper than the pattern, and most log lines have
 * none of it. It may say yes too often, never too rarely.
 */
internal class CleaningRule(
    val pattern: Regex,
    val needs: (String) -> Boolean,
    private val replacement: (MatchResult) -> CharSequence,
) {
    fun apply(text: String): String = if (needs(text)) pattern.replace(text, replacement) else text
}
