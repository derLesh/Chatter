package me.lesh.chatter.ui.channels

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import java.util.Locale

class ViewerCountTest {
    private val usual = Locale.getDefault()

    @Before
    fun inEnglish() = Locale.setDefault(Locale.US)

    @After
    fun backToUsual() = Locale.setDefault(usual)

    @Test
    fun aCountThatWouldRoundUpToAThousandThousandIsAMillion() {
        assertEquals("999", formatViewers(999))
        assertEquals("1.0K", formatViewers(1_000))
        assertEquals("999.9K", formatViewers(999_949))
        assertEquals("1.0M", formatViewers(999_950))
    }
}
