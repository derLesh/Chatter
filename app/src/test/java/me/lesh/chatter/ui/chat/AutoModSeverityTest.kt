package me.lesh.chatter.ui.chat

import me.lesh.chatter.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutoModSeverityTest {
    /** Twitch's documentation: "The level of severity, from 1 to 4, where 1 is the most severe." */
    @Test
    fun levelOneIsTheMostSevere() = assertEquals(
        listOf(
            R.string.automod_severity_very_high,
            R.string.automod_severity_high,
            R.string.automod_severity_medium,
            R.string.automod_severity_low,
        ),
        (1..4).map(::severityText),
    )

    @Test
    fun aMissingOrUnknownLevelIsLeftOut() {
        assertNull(severityText(0))
        assertNull(severityText(5))
    }
}
