package me.lesh.chatter.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneOffset

/** One log line as it is stored on the phone, and back. */
class LogFileTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun aLineComesBackAsItWent() {
        val entry = AppLog.Entry(7, 1_700_000_000_000, AppLog.Level.Warn, "Http", "OkHttp worker", "a\ttab and\nline \\ here", "full #name")
        val back = LogFile.decode(LogFile.encode(entry), number = -1)!!
        assertEquals(-1L, back.number)
        assertEquals(entry.at, back.at)
        assertEquals(entry.level, back.level)
        assertEquals(entry.tag, back.tag)
        assertEquals(entry.thread, back.thread)
        assertEquals(entry.private, back.private)
        assertEquals(entry.full, back.full)
    }

    @Test
    fun aBrokenLineIsSkipped() {
        assertNull(LogFile.decode("not a log line", number = 0))
        assertNull(LogFile.decode("x\tW\tHttp\tmain\ta\tb", number = 0))
    }

    @Test
    fun aDayReadsTheArchiveAndTheFileInOrderWithOneNumberEach() {
        val date = LocalDate.of(2026, 11, 19)
        val noon = date.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 12 * 60 * 60 * 1000L
        fun line(at: Long, message: String) = LogFile.encode(AppLog.Entry(0, at, AppLog.Level.Info, "Chat", "main", message, message))
        val archive = LogArchive(folder.root.resolve("days"), ZoneOffset.UTC)
        archive.add(listOf(line(noon, "archived"), line(noon + 1, "archived too")), now = noon)
        val file = folder.root.resolve("log.tsv").apply { writeText(line(noon + 2, "in the file") + "\n") }
        val log = LogFile(file, archive, now = { noon })
        log.open {}
        val day = log.day(date)
        assertEquals(listOf("archived", "archived too", "in the file"), day.map { it.private })
        assertEquals(day.size, day.map { it.number }.distinct().size)
    }

    @Test
    fun appendedLinesAreInTheFileWithoutAFlushOrAWait() {
        val file = folder.root.resolve("log.tsv")
        val log = LogFile(file, LogArchive(folder.root.resolve("days")))
        log.open {}
        val entry = AppLog.Entry(1, System.currentTimeMillis(), AppLog.Level.Info, "Chat", "main", "hello", "hello")
        log.append(listOf(entry)) { listOf(entry) }
        // Waits for the file's thread, unlike day() without writing anything out itself.
        log.days()
        assertEquals(listOf(LogFile.encode(entry)), file.readLines())
    }

    @Test
    fun aRewriteTakesOnlyTheLinesAppendedBeforeIt() {
        val file = folder.root.resolve("log.tsv")
        val log = LogFile(file, LogArchive(folder.root.resolve("days")))
        log.open {}
        fun entry(n: Long) = AppLog.Entry(n, 1_700_000_000_000 + n, AppLog.Level.Info, "Chat", "main", "line $n", "line $n")
        val all = (1L..2L * AppLog.KEPT + 5).map(::entry)
        // The log in memory already holds the last five, kept while the file still wrote the others.
        val current = { all.takeLast(AppLog.KEPT + 5) }
        log.append(all.take(2 * AppLog.KEPT), current)
        log.append(all.takeLast(5), current)
        log.days()
        assertEquals(all.takeLast(AppLog.KEPT + 5).map { it.private }, file.readLines().map { LogFile.decode(it, number = 0)!!.private })
    }

    private fun entry(private: String, full: String) = AppLog.Entry(1, 1_700_000_000_000, AppLog.Level.Info, "Chat", "main", private, full)

    @Test
    fun aTextThatIsTheSameInBothLogsIsStoredOnce() {
        val line = LogFile.encode(entry("connected", "connected"))
        assertEquals("1700000000000\tI\tChat\tmain\tconnected", line)
        val back = LogFile.decode(line, number = 0)!!
        assertEquals("connected", back.private)
        assertEquals("connected", back.full)
    }

    @Test
    fun emptyTextsComeBackEmptyOnTheirOwnSide() {
        for ((private, full) in listOf("" to "", "" to "full", "private" to "")) {
            val back = LogFile.decode(LogFile.encode(entry(private, full)), number = 0)!!
            assertEquals(private, back.private)
            assertEquals(full, back.full)
        }
    }

    @Test
    fun aLineOfAnOlderVersionWithTheTextTwiceIsStillRead() {
        val same = LogFile.decode("1700000000000\tI\tChat\tmain\tconnected\tconnected", number = 0)!!
        assertEquals("connected", same.private)
        assertEquals("connected", same.full)
        val empty = LogFile.decode("1700000000000\tI\tChat\tmain\t\t", number = 0)!!
        assertEquals("", empty.private)
        assertEquals("", empty.full)
    }

    @Test
    fun theStartDeletesDaysNoLongerKeptEvenWithoutLinesToArchive() {
        val day = 24 * 60 * 60 * 1000L
        val then = LocalDate.of(2026, 11, 19).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val archive = LogArchive(folder.root.resolve("days"), ZoneOffset.UTC)
        val line = LogFile.encode(AppLog.Entry(0, then, AppLog.Level.Info, "Chat", "main", "old", "old"))
        archive.add(listOf(line), now = then)

        LogFile(folder.root.resolve("log.tsv"), archive, now = { then + LogArchive.DAYS_BACK * day }).apply { open {} }.days()
        assertEquals(listOf(LocalDate.of(2026, 11, 19)), archive.days())
        LogFile(folder.root.resolve("log.tsv"), archive, now = { then + (LogArchive.DAYS_BACK + 1) * day }).apply { open {} }.days()
        assertTrue(archive.days().isEmpty())
    }
}
