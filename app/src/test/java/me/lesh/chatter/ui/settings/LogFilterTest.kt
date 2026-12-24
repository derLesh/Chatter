package me.lesh.chatter.ui.settings

import me.lesh.chatter.debug.AppLog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class LogFilterTest {
    private fun entry(number: Long, level: AppLog.Level, tag: String, message: String, full: String = message) =
        AppLog.Entry(number, 0L, level, tag, "main", message, full)

    private val entries = listOf(
        entry(1, AppLog.Level.Info, "Irc", "Join channel 1", full = "Join #somebody"),
        entry(2, AppLog.Level.Warn, "Http", "GET failed"),
        entry(3, AppLog.Level.Debug, "Irc", "Socket open"),
    )

    private fun shown(query: String = "", levels: Set<AppLog.Level> = AppLog.Level.entries.toSet(), tags: List<String> = emptyList(), withNames: Boolean = false) =
        entries.filter(LogFilter(query, levels, tags, withNames)::matches).map { it.number }

    @Test
    fun withoutAFilterEverythingShows() = assertEquals(listOf(1L, 2L, 3L), shown())

    @Test
    fun theSearchReadsTheMessageAndTheSource() {
        assertEquals(listOf(2L), shown(query = "get FAILED"))
        assertEquals(listOf(1L, 3L), shown(query = "irc"))
    }

    @Test
    fun namesAreFoundOnlyWhileTheyShow() {
        assertEquals(emptyList<Long>(), shown(query = "somebody"))
        assertEquals(listOf(1L), shown(query = "somebody", withNames = true))
    }

    @Test
    fun levelsAndSourcesNarrowEachOther() {
        assertEquals(listOf(1L), shown(levels = setOf(AppLog.Level.Info, AppLog.Level.Warn), tags = listOf("Irc")))
    }

    @Test
    fun typingFiltersTheLinesButCountsTheSourcesOnlyOnce() {
        val lines = LogLines(entries)
        val everything = lines.view(LogFilter("", AppLog.Level.entries.toSet(), emptyList(), withNames = false))
        val found = lines.view(LogFilter("socket", AppLog.Level.entries.toSet(), emptyList(), withNames = false))
        assertEquals(listOf(3L), found.shown.map { it.number })
        assertEquals("of the whole day", listOf("Irc" to 2, "Http" to 1), found.sources)
        assertSame(everything.sources, found.sources)
    }
}
