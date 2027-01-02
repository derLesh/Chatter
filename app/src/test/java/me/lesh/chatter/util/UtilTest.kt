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

    /** A snippet and a paste can bring line breaks into the input. */
    @Test
    fun aLineBreakNextToTheWordStays() {
        val text = "first\n@al\nlast"
        assertEquals("first\n@Alice \nlast" to 13, Autocomplete.replace(text, Autocomplete.currentWord(text, 9)!!, "@Alice"))
        assertEquals("first\nKappa last" to 12, Autocomplete.insert("first\nlast", 6, "Kappa"))
        assertEquals("first Kappa \nlast" to 12, Autocomplete.insert("first\nlast", 5, "Kappa"))
    }

    @Test
    fun currentWordAtCursor() {
        assertEquals("LU", Autocomplete.currentWord("hello LU", 8)?.text)
        assertEquals("hello", Autocomplete.currentWord("hello LU", 3)?.text)
        assertNull(Autocomplete.currentWord("hello ", 6))
        assertEquals("@al", Autocomplete.currentWord("first\n@al\nlast", 9)?.text)
        assertEquals("first", Autocomplete.currentWord("first\nlast", 5)?.text)
        assertNull(Autocomplete.currentWord("first\n", 6))
    }

    @Test
    fun deletingBackwardTakesBackWhatWasInserted() {
        assertEquals("hi " to 3, Autocomplete.deleteWordBackward("hi Kappa ", 9, 9))
        assertEquals("hi " to 3, Autocomplete.deleteWordBackward("hi Kappa", 8, 8))
        assertEquals("" to 0, Autocomplete.deleteWordBackward("Kappa ", 6, 6))
        assertEquals("the text behind the cursor stays", "a b" to 2, Autocomplete.deleteWordBackward("a Kappa b", 8, 8))
        assertEquals("in the middle of a word", "a ppa" to 2, Autocomplete.deleteWordBackward("a Kappa", 4, 4))
        assertEquals("only spaces", "" to 0, Autocomplete.deleteWordBackward("  ", 2, 2))
        assertEquals("nothing before the cursor", "Kappa" to 0, Autocomplete.deleteWordBackward("Kappa", 0, 0))
        assertEquals("" to 0, Autocomplete.deleteWordBackward("", 0, 0))
    }

    @Test
    fun deletingBackwardStopsAtALineBreak() {
        assertEquals("hello\n" to 6, Autocomplete.deleteWordBackward("hello\nKappa ", 12, 12))
        assertEquals("hello\n" to 6, Autocomplete.deleteWordBackward("hello\n  ", 8, 8))
        assertEquals("helloworld" to 5, Autocomplete.deleteWordBackward("hello\nworld", 6, 6))
    }

    @Test
    fun deletingBackwardDeletesOnlyTheSelection() {
        assertEquals("alpha " to 6, Autocomplete.deleteWordBackward("alpha beta", 6, 10))
        assertEquals("alpha " to 6, Autocomplete.deleteWordBackward("alpha beta", 10, 6))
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
}

class ChannelNameTest {
    @Test
    fun normalize() {
        assertEquals("forsen", ChannelRepository.normalize(" #Forsen "))
        assertEquals("xqc", ChannelRepository.normalize("https://www.twitch.tv/xQc?sr=a"))
        assertEquals("a_b1", ChannelRepository.normalize("@a_b1"))
        assertNull(ChannelRepository.normalize("not valid!"))
        assertNull(ChannelRepository.normalize(""))
        // Only an address can be a page of Twitch: people are called like this too.
        assertEquals("videos", ChannelRepository.normalize("videos"))
    }

    @Test
    fun anAddressNamesTheChannelItIsAbout() {
        for (address in listOf(
            "https://www.twitch.tv/forsen", "twitch.tv/forsen/", "Twitch.tv/Forsen", "HTTPS://WWW.TWITCH.TV/FORSEN", "https://m.twitch.tv/forsen/home",
            "https://www.twitch.tv/forsen?sr=a", "https://www.twitch.tv/forsen#chat", "Watch https://www.twitch.tv/forsen",
            "https://www.twitch.tv/popout/forsen/chat?popout=", "https://www.twitch.tv/moderator/forsen", "https://www.twitch.tv/popout/moderator/forsen/chat",
            "https://www.twitch.tv/embed/forsen/chat?parent=example.com", "https://player.twitch.tv/?channel=forsen&parent=example.com",
            "https://dashboard.twitch.tv/u/forsen/stream-manager", "https://dashboard.twitch.tv/popout/u/forsen/stream-manager/chat",
            "https://www.twitch.tv/forsen/videos", "https://www.twitch.tv/forsen/clip/BlushingBoldTofu",
        )) assertEquals(address, "forsen", ChannelRepository.normalize(address))
    }

    @Test
    fun anAddressAboutNoChannelNamesNone() {
        for (address in listOf(
            "https://www.twitch.tv/videos/2345678901", "https://m.twitch.tv/videos/2345678901", "https://clips.twitch.tv/BlushingBoldTofu",
            "https://www.twitch.tv/clip/BlushingBoldTofu", "https://www.twitch.tv/directory/category/chess", "https://www.twitch.tv/settings/profile",
            "https://www.twitch.tv/team/example", "https://www.twitch.tv/", "https://www.twitch.tv", "https://www.twitch.tv/moderator",
            "https://dashboard.twitch.tv/", "https://player.twitch.tv/?video=v2345678901", "https://help.twitch.tv/s", "https://nottwitch.tv/forsen",
        )) assertNull(address, ChannelRepository.normalize(address))
    }
}
