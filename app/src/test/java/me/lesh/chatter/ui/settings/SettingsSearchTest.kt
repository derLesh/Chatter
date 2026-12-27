package me.lesh.chatter.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsSearchTest {
    private fun matches(query: String, texts: List<String>) =
        SettingsSearch.matches(SettingsSearch.words(query), texts.map(SettingsSearch::normalize))

    @Test
    fun caseAndUmlautsDoNotMatter() {
        assertTrue(matches("uber", listOf("Über")))
        assertTrue(matches("BENACHRICHT", listOf("Benachrichtigungen")))
        assertTrue(matches("grosse", listOf("Textgröße")))
    }

    @Test
    fun everyWordHasToBeThereInAnyOrder() {
        val texts = listOf("Linked images", "A url with a picture is replaced by the picture")
        assertTrue(matches("picture link", texts))
        assertFalse(matches("picture video", texts))
    }

    @Test
    fun aBlankQueryFindsNothing() {
        assertFalse(matches("", listOf("Anything")))
        assertFalse(matches("   ", listOf("Anything")))
    }

    @Test
    fun theNumberInATitleIsLeftOut() {
        assertEquals("Text size", SettingsSearch.plainTitle("Text size: %1\$d"))
        assertEquals("Gespeicherte Nachrichten pro Channel", SettingsSearch.plainTitle("Gespeicherte Nachrichten pro Channel: %1\$d"))
        assertEquals("Timestamps", SettingsSearch.plainTitle("Timestamps"))
    }
}
