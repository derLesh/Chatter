package me.lesh.chatter.ui.mod

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

/** How long ago something was, inside a sentence. */
class UnbanRequestTimeTest {
    private fun asked(ago: String, days: Int) = fillInTime("Asked %1\$s", ago, age = days * 86_400_000L, Locale.US)

    @Test
    fun aDateKeepsItsCapital() {
        assertEquals("Asked Oct 31, 2023", asked("Oct 31, 2023", days = 400))
        assertEquals("Asked Dec 21", asked("Dec 21", days = 7))
    }

    @Test
    fun wordsAreLowercasedBehindOthers() {
        assertEquals("Asked yesterday", asked("Yesterday", days = 1))
        assertEquals("Vor 6 Tagen angefragt", fillInTime("%1\$s angefragt", "Vor 6 Tagen", age = 6 * 86_400_000L, Locale.GERMANY))
    }
}
