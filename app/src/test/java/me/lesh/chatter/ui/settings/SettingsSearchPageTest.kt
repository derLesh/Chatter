package me.lesh.chatter.ui.settings

import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.SettingsPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsSearchPageTest {
    private val appearance = SettingsPage.Appearance
    private val messages = SettingsPage.Messages

    private val strings = mapOf(
        appearance.title to "Appearance",
        appearance.summary to "Theme and text",
        messages.title to "Messages",
        messages.summary to "What the chat shows",
        COLORS to "Colors",
        NAME_COLORS to "Name colors",
        PURE_BLACK to "Pure black",
        PURE_BLACK_HINT to "Darker colors on OLED screens",
        THEME to "Theme",
        TEXT_SIZE to "Text size: %1\$d",
    )

    private val page = SearchEntry(appearance.title, SearchPlace(appearance), appearance.summary, also = listOf(COLORS), key = null)
    private val named = SearchEntry(NAME_COLORS, SearchPlace(appearance, COLORS))
    private val pureBlack = SearchEntry(
        PURE_BLACK, SearchPlace(appearance), PURE_BLACK_HINT,
        shownWhen = ShownWhen(THEME) { _, dark -> dark },
    )
    private val textSize = SearchEntry(TEXT_SIZE, SearchPlace(messages))

    // Out of order on purpose: the ranking, not the index, puts the page first.
    private val index = listOf(pureBlack, textSize, named, page)

    private fun search(query: String) = searchSettings(query, { strings.getValue(it) }, index)

    @Test
    fun pagesComeFirstThenTitlesThenWhatOnlyMentionsTheQuery() {
        val results = search("colors")
        assertEquals(listOf(page, named, pureBlack), results.map { it.entry })
        assertEquals(
            listOf("Appearance", "Name colors", "Pure black"),
            results.map { it.title },
        )
    }

    @Test
    fun theSubtitleSaysWhyAResultMatched() {
        assertEquals(
            listOf("Theme and text · Colors", "Appearance › Colors", "Appearance · Darker colors on OLED screens"),
            search("colors").map { it.subtitle },
        )
    }

    @Test
    fun aTitleIsFoundWithoutItsNumber() {
        val results = search("text size")
        assertEquals(listOf(textSize), results.map { it.entry })
        assertEquals("Text size", results.single().title)
        assertEquals("Messages", results.single().subtitle)
    }

    @Test
    fun aBlankQueryFindsNothing() {
        assertEquals(emptyList<SearchResult>(), search(" "))
    }

    @Test
    fun aHiddenSettingOpensAtTheOneThatShowsIt() {
        assertEquals(THEME, pureBlack.openAt(Settings(), dark = false))
        assertEquals(PURE_BLACK, pureBlack.openAt(Settings(), dark = true))
        assertEquals(NAME_COLORS, named.openAt(Settings(), dark = false))
        assertNull(page.openAt(Settings(), dark = false))
    }

    private companion object {
        const val COLORS = 1
        const val NAME_COLORS = 2
        const val PURE_BLACK = 3
        const val PURE_BLACK_HINT = 4
        const val THEME = 5
        const val TEXT_SIZE = 6
    }
}
