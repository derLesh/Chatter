package me.lesh.chatter.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The log as it is copied, saved and put into a bug report. */
class LogReportTest {
    private val device = listOf("Chatter" to "0.9.0 (9), release", "Android" to "16 (API 36)")
    private fun entry(number: Long, message: String, full: String = message) =
        AppLog.Entry(number, 0L, AppLog.Level.Warn, "Http", "main", message, full)

    @Test
    fun theDeviceComesFirstThenOneLinePerEntry() {
        val text = LogReport.text(device, listOf(entry(1, "first"), entry(2, "second")), full = false)
        assertEquals(
            listOf(
                "Chatter: 0.9.0 (9), release",
                "Android: 16 (API 36)",
                "Log: private (no names, links or login)",
                "",
                "1970-01-01 00:00:00.000Z W Http [main]: first",
                "1970-01-01 00:00:00.000Z W Http [main]: second",
            ),
            text.lines(),
        )
    }

    @Test
    fun aShortLogGoesIntoTheIssueWhole() {
        val issue = LogReport.forIssue(device, listOf(entry(1, "only")), full = false)
        assertTrue(issue.whole)
        assertTrue(issue.text.endsWith("W Http [main]: only"))
    }

    @Test
    fun aLongLogKeepsTheDeviceAndTheNewestLines() {
        val entries = (1L..500L).map { entry(it, "line $it with some words to make it long") }
        val issue = LogReport.forIssue(device, entries, full = false, maxEncodedChars = 2_000)
        assertFalse(issue.whole)
        assertTrue(issue.text.startsWith("Chatter: 0.9.0 (9), release"))
        assertTrue(issue.text.endsWith("line 500 with some words to make it long"))
        assertFalse(issue.text.contains("line 1 with"))
        assertTrue(LogReport.uriEncodedLength(issue.text) <= 2_000)
    }

    @Test
    fun aCutLogNamesTheFileToAttachOrElseTheClipboard() {
        val entries = (1L..500L).map { entry(it, "line $it with some words to make it long") }
        val saved = LogReport.forIssue(device, entries, full = false, savedAs = "chatter-log-2026-12-15.txt", maxEncodedChars = 2_000)
        assertTrue(saved.text.contains("Attach the whole log under \"Log file\": Chatter saved it to Downloads as chatter-log-2026-12-15.txt."))
        assertTrue(LogReport.uriEncodedLength(saved.text) <= 2_000)
        val copied = LogReport.forIssue(device, entries, full = false, maxEncodedChars = 2_000)
        assertTrue(copied.text.contains("More of the log is in the clipboard."))
    }

    @Test
    fun theFullLogSaysSoAndCarriesTheNames() {
        val text = LogReport.text(device, listOf(entry(1, "Join channel 1", full = "Join #somebody")), full = true)
        assertTrue(text.contains("Log: full (with names and links, no login)"))
        assertTrue(text.endsWith("W Http [main]: Join #somebody"))
    }

    @Test
    fun theLinkLengthCountsASpaceAsThree() {
        assertEquals(5, LogReport.uriEncodedLength("a b"))
        assertEquals(6, LogReport.uriEncodedLength("ä"))
        assertEquals(9, LogReport.uriEncodedLength("a-b_c.~()"))
    }

    @Test
    fun aDayTooLongForTheClipboardKeepsTheDeviceAndTheNewestLines() {
        val entries = (1L..30_000L).map { entry(it, "line $it with some words to make it long") }
        val copy = LogReport.forClipboard(device, entries, full = false)
        assertFalse(copy.whole)
        assertTrue("far below the megabyte Android takes, at two bytes each", copy.text.length <= 200_000)
        assertTrue("and not much below the limit", copy.text.length > 199_000)
        assertTrue(copy.text.startsWith("Chatter: 0.9.0 (9), release"))
        assertTrue(copy.text.contains("(Only the newest lines fit here. Save the log to a file to get all of it.)"))
        assertTrue(copy.text.endsWith("line 30000 with some words to make it long"))
    }

    @Test
    fun aShortLogIsCopiedAsItIsSaved() {
        val entries = listOf(entry(1, "first"), entry(2, "second"))
        val copy = LogReport.forClipboard(device, entries, full = false)
        assertTrue(copy.whole)
        assertEquals(LogReport.text(device, entries, full = false), copy.text)
    }

    @Test
    fun onlyTheLinesThatFitArePutTogether() {
        // Its message is read when its line is put together.
        val entries = listOf(entry(1, "x".repeat(5_000)), entry(2, "newest"))
        val copy = LogReport.forClipboard(device, entries, full = false, maxChars = 1_000)
        assertFalse(copy.whole)
        assertTrue(copy.text.endsWith("newest"))
        assertTrue(copy.text.length <= 1_000)
    }
}
