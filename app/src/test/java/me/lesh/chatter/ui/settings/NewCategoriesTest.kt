package me.lesh.chatter.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NewCategoriesTest {
    private val released = LocalDate.of(2026, 11, 23)

    private fun shows(installed: String = "2026-10-01", today: String = "2026-11-25", opened: Boolean = false) =
        showsAsNew(released, LocalDate.parse(installed), LocalDate.parse(today), opened)

    @Test
    fun `is new to somebody who updated`() = assertTrue(shows())

    @Test
    fun `is not marked once it was opened`() = assertFalse(shows(opened = true))

    @Test
    fun `is not marked for somebody who installed Chatter with it`() {
        assertFalse(shows(installed = "2026-11-23"))
        assertFalse(shows(installed = "2026-11-24"))
    }

    @Test
    fun `stops being news after two months`() {
        assertTrue(shows(today = "2027-01-21"))
        assertFalse(shows(today = "2027-01-22"))
    }
}
