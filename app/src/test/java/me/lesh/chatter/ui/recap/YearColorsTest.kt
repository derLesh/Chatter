package me.lesh.chatter.ui.recap

import me.lesh.chatter.stats.Streak
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class YearColorsTest {
    private val colors = RecapColors(background = Violet, content = Lime, accent = Ink)

    @Test
    fun everyDayOfTheYearHasItsOwnColor() {
        val streak = Streak(LocalDate.of(2028, 2, 29), LocalDate.of(2028, 3, 1))
        val sent = mapOf("2028-01-01" to 5L, "2028-02-29" to 1L, "2028-03-01" to 1L, "2028-12-31" to 20L)
        val days = yearColors(2028, sent, streak, colors)

        assertEquals("a leap year", 366, days.size)
        fun on(month: Int, day: Int) = days[LocalDate.of(2028, month, day).dayOfYear - 1]
        assertEquals(dayColor(5, max = 20, inStreak = false, colors), on(1, 1))
        assertEquals(dayColor(null, max = 20, inStreak = false, colors), on(1, 2))
        assertEquals(listOf(colors.content, colors.content), listOf(on(2, 29), on(3, 1)))
        assertEquals(colors.accent, on(12, 31))
    }
}
