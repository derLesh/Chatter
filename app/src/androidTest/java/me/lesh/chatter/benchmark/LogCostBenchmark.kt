package me.lesh.chatter.benchmark

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.debug.HttpLog
import me.lesh.chatter.irc.IrcConnection
import me.lesh.chatter.irc.IrcMessage
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * What one log line costs: CPU time on the thread that writes it, and on all of the app's threads
 * together until the line is cleaned, kept and in the file's buffer. Garbage collection counts
 * too, since it runs on threads of its own.
 *
 * Not a BenchmarkRule test: the rule times the calling thread only, and the cleaning may run on
 * another one. The results go to `LogCost.txt` in
 * `app/build/outputs/connected_android_test_additional_output/`, and to logcat with the tag
 * `LogCost`, where the log's own lines may push them out:
 *
 * ```sh
 * ./gradlew :app:connectedMicrobenchmarkAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=me.lesh.chatter.benchmark.LogCostBenchmark
 * ```
 */
@RunWith(AndroidJUnit4::class)
class LogCostBenchmark {
    /** What the socket thread logs one by one in a busy channel: everything but PRIVMSG. */
    @Test
    fun ircLine() {
        val lines = BusyChannel.lines(20_000).filterNot { " PRIVMSG " in it }.map { IrcMessage.parse(it)!! }
        measure("irc line") { i -> AppLog.v("IrcConnection") { IrcConnection.describe(lines[i % lines.size]) } }
    }

    /** What every image loaded over the network writes. */
    @Test
    fun imageLine() {
        val urls = List(200) { "https://cdn.7tv.app/emote/01F6MZGCNG000255K4X1K7NT${it.toString().padStart(2, '0')}/2x.webp".toHttpUrl() }
        measure("image line") { i ->
            val url = urls[i % urls.size]
            AppLog.v("Images", "GET ${AppLog.hidden(HttpLog.full(url), instead = HttpLog.shown(url))} → 200 (h2, 12 kB) in 34 ms")
        }
    }

    /** A short line without names, links or numbers. */
    @Test
    fun plainLine() = measure("plain line") { AppLog.v("IrcConnection", "PING answered") }

    private fun measure(name: String, writeLine: (Int) -> Unit) {
        repeat(LINES) { writeLine(it) }
        AppLog.flushNow()
        val rounds = List(ROUNDS) {
            val allBefore = processCpuNanos()
            val callerBefore = Debug.threadCpuTimeNanos()
            repeat(LINES) { writeLine(it) }
            val caller = Debug.threadCpuTimeNanos() - callerBefore
            AppLog.flushNow()
            val all = processCpuNanos() - allBefore
            caller / LINES to all / LINES
        }
        val caller = rounds.map { it.first }.sorted()[ROUNDS / 2]
        val all = rounds.map { it.second }.sorted()[ROUNDS / 2]
        val result = "$name: ${caller / 1000.0} µs on the calling thread, ${all / 1000.0} µs on all threads (median of $ROUNDS × $LINES)"
        Log.i(TAG, result)
        InstrumentationRegistry.getArguments().getString("additionalTestOutputDir")?.let { dir ->
            File(dir, "$TAG.txt").appendText(result + "\n")
        }
    }

    /** CPU time of every thread of this process, from the kernel's scheduler statistics. */
    private fun processCpuNanos(): Long = File("/proc/self/task").listFiles().orEmpty().sumOf { task ->
        runCatching { File(task, "schedstat").readText().substringBefore(' ').toLong() }.getOrDefault(0L)
    }

    companion object {
        private const val TAG = "LogCost"
        private const val LINES = 2_000
        private const val ROUNDS = 7

        /** The app starts with the test and logs its own start; that should be over first. */
        @JvmStatic
        @BeforeClass
        fun letTheStartSettle() = Thread.sleep(10_000)
    }
}
