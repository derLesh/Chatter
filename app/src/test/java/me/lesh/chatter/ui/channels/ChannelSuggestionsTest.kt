package me.lesh.chatter.ui.channels

import me.lesh.chatter.net.HelixChannelSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelSuggestionsTest {
    private fun channel(login: String, name: String = login, live: Boolean = false, picture: String = "") =
        HelixChannelSearch(id = "id-$login", login = login, displayName = name, isLive = live, thumbnailUrl = picture)

    private val iLoveTwitch = channel("ilovetwitch", "ILoveTwitch")
    private val moderated = listOf(iLoveTwitch, channel("smallstreamer"))

    private fun List<ChannelSuggestion>.logins() = map { it.channel.login }

    @Test
    fun aModeratedChannelLeadsFromTheFirstLetters() {
        val results = listOf(channel("illojuan"), channel("ilyosha"))

        val suggestions = channelSuggestions("IL", moderated, results)

        assertEquals(listOf("ilovetwitch", "illojuan", "ilyosha"), suggestions.logins())
        assertEquals(listOf(true, false, false), suggestions.map { it.moderated })
    }

    @Test
    fun whatWasFoundForAnotherNameGoesAtOnce() {
        val results = listOf(channel("illojuan"), channel("ilyosha"))

        assertEquals(listOf("illojuan"), channelSuggestions("illo", emptyList(), results, resultsFor = "il").logins())
        assertTrue(channelSuggestions("xqc", emptyList(), results, resultsFor = "il").isEmpty())
    }

    @Test
    fun nothingShowsBeforeTyping() {
        assertTrue(channelSuggestions("  ", moderated, emptyList()).isEmpty())
    }

    @Test
    fun onlyNamesStartingWithTheTextMatch() {
        assertEquals(listOf("smallstreamer"), channelSuggestions("small", moderated, emptyList()).logins())
        assertTrue(channelSuggestions("twitch", moderated, emptyList()).isEmpty())
    }

    @Test
    fun theDisplayNameMatchesToo() {
        val localized = channel("koreanlogin", "한국어")

        assertEquals(listOf("koreanlogin"), channelSuggestions("한", listOf(localized), emptyList()).logins())
    }

    @Test
    fun aChannelTheSearchAlsoFoundShowsOnceAndTakesItsLiveStateAndPicture() {
        val found = channel("ilovetwitch", "ILoveTwitch", live = true, picture = "https://example.com/p.png")

        val suggestions = channelSuggestions("ilo", moderated, listOf(found))

        assertEquals(1, suggestions.size)
        assertTrue(suggestions[0].moderated)
        assertTrue(suggestions[0].channel.isLive)
        assertEquals("https://example.com/p.png", suggestions[0].channel.thumbnailUrl)
    }

    /** The rows are keyed by the channel's id, and a key twice closes the app. */
    @Test
    fun aChannelTwitchSendsTwiceShowsOnce() {
        assertEquals(listOf("ilovetwitch"), channelSuggestions("ilo", moderated + moderated, emptyList()).logins())
        assertEquals(listOf("illojuan"), channelSuggestions("illo", emptyList(), List(2) { channel("illojuan") }).logins())
    }

    @Test
    fun liveModeratedChannelsComeFirst() {
        val mods = listOf(channel("abc"), channel("abd", live = true))

        assertEquals(listOf("abd", "abc"), channelSuggestions("ab", mods, emptyList()).logins())
    }
}
