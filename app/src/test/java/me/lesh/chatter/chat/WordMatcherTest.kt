package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern
import kotlin.random.Random

class WordMatcherTest {
    /** Everything [WordMatcher] finds, by the regex alone: ruling out must never change a result. */
    private fun regexOf(entries: List<String>) = Pattern.compile(
        entries.map { it.trim() }.filter { it.isNotEmpty() }
            .joinToString("|", "(?<![\\p{L}\\p{N}_])(?:", ")(?![\\p{L}\\p{N}_])") { Pattern.quote(it) },
        Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE,
    )

    private val pieces = (
        "a b sub SUB ss SS s S k K i I fi st n ä Ä ü Ü ö é É ÿ Ÿ ñ ç Ç ß ẞ ſ \u212A ı İ i\u0307 ŉ ʼn µ μ Μ \uFB01 \uFB06 " +
            "a\u0308 A\u030A å Å \u212B \u0301 \u0345 ι σ ς Σ ж Ж ё Ё \u1C82 о О ǆ ǅ Ǆ 日本 は 한국 ا ๆ \u0E31 1 2 ² ½ Ⅷ ⅷ ① Ⓐ ⓐ _ _ " +
            "@ # ! ? . , : ) ( - ' ’ … / \\ \\E \\Q | * + [ $ ^ 😀 👍🏽 👨\u200D👩\u200D👧 ❤\uFE0F ❶ 🇩🇪 𝒜 𝟙 \uD801\uDC00 \uD801\uDC28 " +
            "\uDB40\uDC00 \uD83D \uDE00 \u200B \u00AD"
        ).split(' ')

    private fun Random.text(from: List<String>, atMost: Int, spaces: Float) = buildString {
        repeat(nextInt(1, atMost + 1)) {
            if (isNotEmpty() && nextFloat() < spaces) append(' ')
            append(from.random(this@text))
        }
    }

    private fun Random.otherCase(text: String) = when (nextInt(4)) {
        0 -> text.uppercase()
        1 -> text.lowercase()
        else -> text
    }

    @Test
    fun findsExactlyWhatTheRegexFinds() {
        var found = 0
        var missed = 0
        val random = Random(1)
        repeat(12_000) { round ->
            // Half of the rounds from few pieces, so entries and texts meet often.
            val from = if (round % 2 == 0) pieces else List(6) { pieces.random(random) }
            val entries = List(random.nextInt(1, 6)) { random.text(from, 3, spaces = 0.3f) }
            val matcher = WordMatcher.of(entries)!!
            val regex = regexOf(entries)
            repeat(15) {
                val text = buildString {
                    append(random.text(from, 6, spaces = 0.6f))
                    if (random.nextBoolean()) append(listOf(" ", "", "@", "_").random(random)).append(random.otherCase(entries.random(random)))
                    if (random.nextBoolean()) append(listOf(" ", "", "!", "\u0301").random(random)).append(random.text(from, 4, spaces = 0.6f))
                }
                val expected = regex.matcher(text).find()
                if (expected) found++ else missed++
                assertEquals("$entries in \"$text\"", expected, matcher.containsIn(text))
            }
        }
        assertTrue("$found found, $missed missed", found > 30_000 && missed > 30_000)
    }

    @Test
    fun longListsAndLongTextsMatchLikeTheRegex() {
        val random = Random(2)
        val entries = List(1_000) { random.text(pieces, 4, spaces = 0.2f) + it % 300 }
        val matcher = WordMatcher.of(entries)!!
        val regex = regexOf(entries)
        repeat(300) {
            val text = (random.text(pieces, 150, spaces = 0.7f) + " " + random.otherCase(entries.random(random)) + random.text(pieces, 150, spaces = 0.7f)).take(500)
            assertEquals(text, regex.matcher(text).find(), matcher.containsIn(text))
        }
    }

    @Test
    fun matchesWholeWordsInAnyCase() {
        val matcher = WordMatcher.of(listOf("lukas", "Müll", "free followers", ":)", "straße"))!!
        listOf("@Lukas", "LUKAS:", "MÜLL!", "Free Followers here", "hi :)", "STRAßE", "Straße 5").forEach { assertTrue(it, matcher.containsIn(it)) }
        listOf("lukasz", "_lukas", "müllt", "free  followers", "followers", "straßen", "").forEach { assertFalse(it, matcher.containsIn(it)) }
    }

    @Test
    fun blankEntriesAreLeftOut() {
        assertNull(WordMatcher.of(listOf("", "  ")))
        assertTrue(WordMatcher.of(listOf("", " sub "))!!.containsIn("sub"))
    }
}
