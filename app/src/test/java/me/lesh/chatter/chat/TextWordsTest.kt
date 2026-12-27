package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.regex.Pattern

class TextWordsTest {
    private val flags = Pattern.CASE_INSENSITIVE or Pattern.UNICODE_CASE
    private val plain = (0..Character.MAX_CODE_POINT).filter(TextWords::isPlain).map { String(Character.toChars(it)) }

    private fun hash(word: String) = TextWords(word).longestWord()

    private fun mayContain(text: String, entry: String): Boolean {
        val hash = hash(entry)!!
        return TextWords(text).mayContain(intArrayOf(hash), TextWords.bitOf(hash))
    }

    @Test
    fun plainCharactersAreWordsWhereTheRegexSaysSo() {
        val wordCharacter = Pattern.compile("[\\p{L}\\p{N}_]", flags)
        plain.forEach { assertEquals(it, wordCharacter.matcher(it).matches(), hash(it) != null) }
    }

    @Test
    fun plainCharactersHaveTheSameHashWhereTheRegexMatchesThem() {
        val all = plain.joinToString("")
        plain.forEach { character ->
            val matcher = Pattern.compile(Pattern.quote(character), flags).matcher(all)
            while (matcher.find()) assertEquals("$character ${matcher.group()}", hash(character), hash(matcher.group()))
        }
    }

    @Test
    fun rulesOutTextsWithoutTheWord() {
        assertFalse(mayContain("subscribe to my subs", "sub"))
        assertTrue(mayContain("a new @SUB!", "sub"))
        assertTrue(mayContain("ÜBER Ёлка", "über"))
        assertTrue(mayContain("ÜBER Ёлка", "ёлка"))
        assertFalse(mayContain("hello 👍🏽 there", "sub"))
    }

    @Test
    fun aPhraseIsLookedForByItsLongestWord() {
        assertEquals(hash("followers"), hash("get followers now"))
        assertFalse(mayContain("get it now", "get followers now"))
    }

    @Test
    fun whatIsNotPlainIsLeftToTheRegex() {
        // Kelvin sign, long s, ligature, combining mark, letter outside the BMP, half an emoji.
        listOf("\u212A", "\u017F", "\uFB01", "u\u0308", "\uD801\uDC00", "\uD83D", "\uDE00", "\uD83Da").forEach {
            assertTrue(it, mayContain("hello $it", "sub"))
            assertNull(it, hash("hello$it"))
        }
        assertNull(hash(":)"))
        assertNull(hash("❤️"))
    }

    @Test
    fun findsWordsPastTheFirstFew() {
        val text = (1..200).joinToString(" ") { "w$it" }
        assertTrue(mayContain(text, "w200"))
        assertFalse(mayContain(text, "w201"))
        assertNotEquals(hash("w200"), hash("w201"))
    }
}
