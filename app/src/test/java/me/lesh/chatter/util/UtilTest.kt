package me.lesh.chatter.util

import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutocompleteTest {
    private fun e(name: String) = Emote(name, name, "", EmoteProvider.SevenTv)

    @Test
    fun currentWordAtCursor() {
        assertEquals("LU", Autocomplete.currentWord("hello LU", 8)?.text)
        assertEquals("hello", Autocomplete.currentWord("hello LU", 3)?.text)
        assertNull(Autocomplete.currentWord("hello ", 6))
    }

    @Test
    fun emoteRanking() {
        val list = listOf(e("OMEGALUL"), e("LULW"), e("LUL"), e("lulWut"), e("KEKW"))
        assertEquals(listOf("LUL", "LULW", "lulWut", "OMEGALUL"), Autocomplete.rankEmotes("LUL", list).map { it.name })
        assertTrue(Autocomplete.rankEmotes("", list).isEmpty())
    }

    @Test
    fun smileysRankMostUsedFirstAndMatchTheirLongForm() {
        val list = listOf(e(":("), e(":D"), e(";)"), e(":)"), e("Kappa"))
        assertEquals(listOf(":)", ":D", ":("), Autocomplete.rankEmotes(":", list).map { it.name })
        assertEquals(listOf(";)"), Autocomplete.rankEmotes(";", list).map { it.name })
        assertEquals(listOf(":)"), Autocomplete.rankEmotes(":-)", list).map { it.name })
        assertEquals(listOf(":D"), Autocomplete.rankEmotes(":d", list).map { it.name })
    }

    @Test
    fun userRankingKeepsRecency() {
        val users = listOf("zed", "Alice", "bob", "alfred")
        assertEquals(listOf("Alice", "alfred"), Autocomplete.rankUsers("@al", users))
        assertEquals(users, Autocomplete.rankUsers("@", users))
        // Names complete without "@" too.
        assertEquals(listOf("Alice", "alfred"), Autocomplete.rankUsers("al", users))
    }

    private fun emotesNear(typed: String, vararg names: String) = Autocomplete.emotesOneLetterOff(typed, names.map(::e)).map { it.name }

    @Test
    fun oneSlipStillFindsTheName() {
        for (typed in listOf("peepoHapy", "peepoHapppy", "peepoHappx", "peepoHpapy", "eepoHappy", "xpeepoHappy", "peepoHapp", "peepoHappyy", "epepoHappy", "peepohapy")) {
            assertEquals(typed, listOf("peepoHappy"), emotesNear(typed, "peepoHappy", "peepoSad", "Kappa"))
        }
        for (typed in listOf("@jonhson", "jonhson", "@Jonson", "@johnsson", "@johmson")) {
            assertEquals(typed, listOf("Johnson"), Autocomplete.usersOneLetterOff(typed, listOf("Alice", "Johnson")))
        }
    }

    @Test
    fun moreThanOneSlipFindsNothing() {
        for (typed in listOf("peepoHay", "peepHapy", "peepoHaypp", "peepoppyHa", "peepoHappy")) {
            assertEquals(typed, emptyList<String>(), emotesNear(typed, "peepoHappy"))
        }
    }

    @Test
    fun shortWordsNumbersAndOtherScriptsAreNoTypos() {
        assertEquals("four letters typed", emptyList<String>(), emotesNear("Sage", "Sadge"))
        assertEquals("the @ is no letter", emptyList<String>(), Autocomplete.usersOneLetterOff("@jhon", listOf("Johnn")))
        assertEquals("a short emote", emptyList<String>(), emotesNear("wants", "ants"))
        assertEquals(listOf("Sadge"), emotesNear("Saddge", "Sadge"))
        assertEquals(emptyList<String>(), emotesNear("10000", "10001"))
        assertEquals(emptyList<String>(), emotesNear("Kappa,", "Kappa"))
        assertEquals(emptyList<String>(), Autocomplete.usersOneLetterOff("@さくらんぼう", listOf("さくらんぼ")))
        assertEquals(emptyList<String>(), Autocomplete.usersOneLetterOff("@Иваннов", listOf("Иванов")))
        assertEquals(listOf("max_99"), Autocomplete.usersOneLetterOff("@mxa_99", listOf("max_99")))
    }

    @Test
    fun replaceWord() {
        val word = Autocomplete.currentWord("hi LU", 5)!!
        assertEquals("hi LULW " to 8, Autocomplete.replace("hi LU", word, "LULW"))

        val middle = Autocomplete.currentWord("hi LU there", 5)!!
        assertEquals("hi LULW there" to 8, Autocomplete.replace("hi LU there", middle, "LULW"))
    }

    @Test
    fun insertAddsSpaces() {
        assertEquals("hi Kappa " to 9, Autocomplete.insert("hi", 2, "Kappa"))
        assertEquals("Kappa " to 6, Autocomplete.insert("", 0, "Kappa"))
    }
}

class RateLimiterTest {
    @Test
    fun slidingWindow() {
        val limiter = RateLimiter(30_000)
        repeat(20) {
            assertTrue(limiter.hasRoom(1_000L + it, 20))
            limiter.record(1_000L + it)
        }
        assertFalse(limiter.hasRoom(2_000, 20))
        assertTrue("oldest expired", limiter.hasRoom(31_000, 20))
        limiter.record(31_000)
        assertFalse(limiter.hasRoom(31_000, 20))
    }

    @Test
    fun onlyWhatIsRecordedCounts() {
        val limiter = RateLimiter(30_000)
        repeat(5) { assertTrue(limiter.hasRoom(1_000, 1)) }
        limiter.record(1_000)
        assertFalse(limiter.hasRoom(1_000, 1))
    }
}

class ChannelNameTest {
    @Test
    fun normalize() {
        assertEquals("forsen", ChannelRepository.normalize(" #Forsen "))
        assertEquals("xqc", ChannelRepository.normalize("https://www.twitch.tv/xQc?sr=a"))
        assertEquals("a_b1", ChannelRepository.normalize("@a_b1"))
        assertNull(ChannelRepository.normalize("not valid!"))
        assertNull(ChannelRepository.normalize(""))
    }
}
