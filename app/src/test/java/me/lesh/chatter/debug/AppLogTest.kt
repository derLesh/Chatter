package me.lesh.chatter.debug

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The log in memory: what it keeps, how much, the stand-ins for channel names, and its own thread. */
class AppLogTest {
    @Before
    fun startEmpty() = AppLog.clear()

    @Test
    fun keepsTheNewestLinesOnly() {
        repeat(AppLog.KEPT + 5) { AppLog.d("Test", "line $it") }
        val entries = AppLog.entries()
        assertEquals(AppLog.KEPT, entries.size)
        assertEquals("line 5", entries.first().private)
        assertEquals("line ${AppLog.KEPT + 4}", entries.last().private)
    }

    @Test
    fun linesAreCleanedBeforeTheyAreKept() {
        AppLog.w("Test", "Failed: https://api.ivr.fi/v2/twitch/user?login=somebody")
        assertEquals("Failed: https://api.ivr.fi/…", AppLog.entries().single().private)
    }

    @Test
    fun anErrorSaysItsKindAndWhereInChatter() {
        AppLog.e("Test", "Broke", IllegalStateException("bad state"))
        val message = AppLog.entries().single().private
        assertTrue(message, message.startsWith("Broke: java.lang.IllegalStateException: bad state (at AppLogTest."))
    }

    @Test
    fun aChannelKeepsItsStandInInThePrivateLogAndItsNameInTheFullOne() {
        AppLog.i("Test", "Join ${AppLog.channel("SomeStreamer")}")
        AppLog.i("Test", "Join ${AppLog.channel("somestreamer")}")
        AppLog.i("Test", "Join ${AppLog.channel("another_one")}")
        val (first, again, other) = AppLog.entries()
        assertTrue(first.private, first.private.matches(Regex("""Join channel \d+""")))
        assertEquals(first.private, again.private)
        assertNotEquals(first.private, other.private)
        assertEquals("Join #somestreamer", first.full)
    }

    @Test
    fun theFullLogKeepsLinksAndErrorPagesButNeverTheLogin() {
        AppLog.w("Test", "GET ${AppLog.hidden("https://api.ivr.fi/v2/twitch/user?login=somebody", "api.ivr.fi")} → HTTP 404: no such user")
        AppLog.w("Test", "Asked with access_token=secret123")
        val (link, token) = AppLog.entries()
        assertEquals("GET api.ivr.fi → HTTP 404", link.private)
        assertEquals("GET https://api.ivr.fi/v2/twitch/user?login=somebody → HTTP 404: no such user", link.full)
        assertFalse(token.full, token.full.contains("secret123"))
    }

    @Test
    fun linesFromManyThreadsKeepTheOrderTheyWereWrittenIn() {
        val threads = (0 until 4).map { t -> thread { repeat(500) { AppLog.d("Test", "thread $t line $it") } } }
        threads.forEach { it.join() }
        val entries = AppLog.entries()
        assertEquals(2_000, entries.size)
        assertEquals("numbered in order", entries.map { it.number }.sorted(), entries.map { it.number })
        assertEquals("timed in order", entries.map { it.at }.sorted(), entries.map { it.at })
        for (t in 0 until 4) {
            val lines = entries.filter { it.private.startsWith("thread $t ") }.map { it.private.substringAfterLast(' ').toInt() }
            assertEquals(List(500) { it }, lines)
        }
    }

    @Test
    fun aLineIsPutTogetherAndCleanedOnTheLogsOwnThread() {
        val putTogetherOn = CompletableFuture<String>()
        val before = AppLog.revision.value
        AppLog.v("Test") {
            putTogetherOn.complete(Thread.currentThread().name)
            "Failed: https://api.ivr.fi/v2/twitch/user?login=somebody"
        }
        assertEquals("AppLog", putTogetherOn.get(5, TimeUnit.SECONDS))
        waitUntil { AppLog.revision.value != before }
        assertEquals("Failed: https://api.ivr.fi/…", AppLog.entries().single().private)
    }

    @Test
    fun aLineWrittenOnAnotherThreadIsThereAtOnceAndCleaned() {
        thread { AppLog.w("Test", "Asked with access_token=secret123") }.join()
        val entry = AppLog.entries().single()
        assertEquals("Asked with access_token=[hidden]", entry.private)
        assertEquals("Asked with access_token=[hidden]", entry.full)
    }

    @Test
    fun aLineThatCannotBePutTogetherIsLeftOutAndTheLogGoesOn() {
        AppLog.v("Test") { error("broken") }
        AppLog.d("Test", "next")
        val (broken, next) = AppLog.entries()
        assertTrue(broken.private, broken.private.startsWith("Left out"))
        assertEquals("next", next.private)
    }

    @Test
    fun marksComeOutLikeTheRegularExpressionThatDefinesThem() {
        // Every text of up to seven of these characters; the marks are START, SPLIT and END.
        val alphabet = "\u0002\u001F\u0003a"
        val marked = Regex("\u0002([^\u001F\u0003]*)\u001F([^\u0003]*)\u0003")
        var texts = listOf("")
        repeat(7) {
            texts = texts.flatMap { text -> alphabet.map { text + it } }
            for (text in texts) {
                assertEquals(marked.replace(text) { it.groupValues[1] }, AppLog.unmark(text, full = true))
                assertEquals(marked.replace(text) { it.groupValues[2] }, AppLog.unmark(text, full = false))
            }
        }
    }

    private fun waitUntil(condition: () -> Boolean) {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < until) { "waited 5 s" }
            Thread.sleep(1)
        }
    }
}
