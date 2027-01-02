package me.lesh.chatter.net

import android.content.ContextWrapper
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.lesh.chatter.chat.SentWhisper
import me.lesh.chatter.chat.WhisperSender
import me.lesh.chatter.testing.FakeTwitchLogin
import okhttp3.OkHttpClient
import okhttp3.Protocol
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What Twitch may have taken is not sent again by itself; what it surely has not, is. */
class SentOnceTest {
    private val twitch = Http2Twitch()

    /** The network answers nothing until this opens, not even where Twitch is. */
    @Volatile
    private var network = CountDownLatch(0)

    /** As the app's own, which outlives the notification that waits. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // HTTP/2 without TLS, as only the frames matter here.
    private val http = OkHttpClient.Builder()
        .protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE))
        .addInterceptor { chain ->
            network.await()
            val url = chain.request().url.newBuilder().scheme("http").host("127.0.0.1").port(twitch.port).build()
            chain.proceed(chain.request().newBuilder().url(url).build())
        }
        .addNetworkInterceptor(SentOnce)
        .build()
    private val helix = HelixApi(http) { "token" }

    @After
    fun close() {
        scope.cancel()
        network.countDown()
        twitch.answerNow.countDown()
        twitch.close()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    /** Has a connection open, as after any other request, and says what became of [send]. */
    private fun failureOf(next: Next, send: suspend () -> Unit): IOException? = runBlocking {
        withTimeout(15_000) {
            helix.users(listOf("friend"))
            twitch.next = next
            try {
                send()
                null
            } catch (e: IOException) {
                e
            }
        }
    }

    @Test
    fun aWhisperGoesOutOnceWhenItsAnswerIsLost() {
        val failure = failureOf(Next.TakeAndHangUp) { helix.sendWhisper("1", "2", "see you at eight") }

        assertEquals(listOf("""{"message":"see you at eight"}"""), twitch.taken.toList())
        assertTrue("$failure", failure is AnswerLostException)
    }

    @Test
    fun anAnnouncementGoesOutOnceWhenItsAnswerIsLost() {
        val failure = failureOf(Next.TakeAndHangUp) { helix.announce("1", "1", "raid in five minutes") }

        assertEquals(listOf("""{"message":"raid in five minutes"}"""), twitch.taken.toList())
        assertTrue("$failure", failure is AnswerLostException)
    }

    @Test
    fun aRequestWithoutHarmIsStillRepeated() {
        val failure = failureOf(Next.TakeAndHangUp) { http.send("PUT", "https://api.twitch.tv/helix/chat/pins", emptyMap(), "{}") }

        assertEquals(null, failure)
        assertEquals(listOf("{}", "{}"), twitch.taken.toList())
    }

    @Test
    fun aWhisperTwitchSentBackUnreadGoesOutAgain() {
        val failure = failureOf(Next.Refuse) { helix.sendWhisper("1", "2", "hello") }

        assertEquals(null, failure)
        assertEquals(listOf("""{"message":"hello"}"""), twitch.taken.toList())
    }

    @Test
    fun aWhisperGoesOutAgainWhenTwitchWasClosingTheConnection() {
        val failure = failureOf(Next.GoAway) { helix.sendWhisper("1", "2", "hello") }

        assertEquals(null, failure)
        assertEquals(listOf("""{"message":"hello"}"""), twitch.taken.toList())
    }

    @Test
    fun theFirstWhisperAfterAPauseUsesANewConnection() {
        val failure = failureOf(Next.Take) {
            twitch.hangUp()
            helix.sendWhisper("1", "2", "hello")
        }

        assertEquals(null, failure)
        assertEquals(listOf("""{"message":"hello"}"""), twitch.taken.toList())
    }

    @Test
    fun aWhisperThatNeverWentOutIsNotCalledUnconfirmed() {
        val failure = failureOf(Next.Take) {
            twitch.close()
            helix.sendWhisper("1", "2", "hello")
        }

        assertFalse("$failure", failure == null || failure is AnswerLostException)
        assertEquals(emptyList<String>(), twitch.taken.toList())
    }

    /**
     * A whisper from a notification that gives up after [maxWaitMs], and what comes of it later.
     * WhisperSender's own texts need a phone, so only the answers after the time is up count.
     */
    private fun answerIn(maxWaitMs: Long, kept: CompletableDeferred<SentWhisper>): String = runBlocking {
        val login = FakeTwitchLogin().apply { logIn("1") }
        val sender = WhisperSender(ContextWrapper(null), helix, login.auth) { kept.complete(it) }
        scope.sendWithin(maxWaitMs, notSent = "not connected", onItsWay = "not confirmed") { departure ->
            "answered: " + sender.send("friend", "2", "see you at eight", "1", id = "w1", departure = departure)
        }
    }

    @Test
    fun aWhisperTwitchAnswersTooLateIsUnconfirmedAndStillKept() {
        val kept = CompletableDeferred<SentWhisper>()
        twitch.next = Next.TakeAndAnswerLate

        assertEquals("not confirmed", answerIn(1_000, kept))
        assertFalse(kept.isCompleted)

        twitch.answerNow.countDown()
        assertEquals("w1", runBlocking { withTimeout(5_000) { kept.await() } }.id)
        assertEquals(listOf("""{"message":"see you at eight"}"""), twitch.taken.toList())
    }

    @Test
    fun aWhisperThatCouldNotLeaveInTimeNeverDoes() {
        val kept = CompletableDeferred<SentWhisper>()
        network = CountDownLatch(1)

        assertEquals("not connected", answerIn(1_000, kept))

        network.countDown()
        TimeUnit.MILLISECONDS.sleep(500)
        assertEquals(emptyList<String>(), twitch.taken.toList())
        assertFalse(kept.isCompleted)
    }

    @Test
    fun aRequestCalledOffJustBeforeItLeavesStaysHere() {
        val departure = Departure().apply { callOff() }
        val failure = failureOf(Next.Take) { helix.sendWhisper("1", "2", "hello", departure) }

        assertFalse("$failure", failure == null || failure is AnswerLostException)
        assertEquals(emptyList<String>(), twitch.taken.toList())
    }

    /** What Twitch does with the next request that has a body; those after it are taken. */
    private enum class Next { Take, TakeAndAnswerLate, TakeAndHangUp, Refuse, GoAway }

    /** Speaks as much HTTP/2 as one request at a time takes: 200 for the lookup, 204 for each body. */
    private class Http2Twitch {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val connections = Collections.synchronizedList(mutableListOf<Socket>())
        val port get() = server.localPort

        val taken: MutableList<String> = Collections.synchronizedList(mutableListOf())

        @Volatile
        var next = Next.Take
        val answerNow = CountDownLatch(1)

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    connections += socket
                    thread(isDaemon = true) { runCatching { socket.use(::serve) } }
                }
            }
        }

        fun hangUp() {
            connections.forEach(Socket::close)
            // Until the phone has heard of it.
            TimeUnit.MILLISECONDS.sleep(200)
        }

        fun close() {
            server.close()
            hangUp()
        }

        private fun serve(socket: Socket) {
            val input = DataInputStream(socket.getInputStream().buffered())
            val output = DataOutputStream(socket.getOutputStream().buffered())
            input.readFully(ByteArray(PREFACE_BYTES))
            output.frame(SETTINGS, 0, 0)
            var body = ""
            while (true) {
                val length = input.readUnsignedByte() shl 16 or input.readUnsignedShort()
                val type = input.readUnsignedByte()
                val flags = input.readUnsignedByte()
                val stream = input.readInt()
                val payload = ByteArray(length).also(input::readFully)
                if (type == SETTINGS && flags and ACK == 0) output.frame(SETTINGS, ACK, 0)
                if (type == DATA) body += payload.decodeToString()
                if (type != DATA && type != HEADERS || flags and END_STREAM == 0) continue
                if (body.isEmpty()) {
                    output.frame(HEADERS, END_HEADERS, stream, byteArrayOf(STATUS_200))
                    output.frame(DATA, END_STREAM, stream, """{"data":[]}""".toByteArray())
                    continue
                }
                val now = next
                next = Next.Take
                if (now == Next.Take || now == Next.TakeAndAnswerLate || now == Next.TakeAndHangUp) taken += body
                body = ""
                if (now == Next.TakeAndAnswerLate) answerNow.await()
                when (now) {
                    Next.Take, Next.TakeAndAnswerLate -> output.frame(HEADERS, END_HEADERS or END_STREAM, stream, byteArrayOf(STATUS_204))
                    Next.TakeAndHangUp -> return
                    Next.Refuse -> output.frame(RST_STREAM, 0, stream, int(REFUSED_STREAM))
                    // Names the last request it still took: the one before.
                    Next.GoAway -> output.frame(GOAWAY, 0, 0, int(stream - 2) + int(0))
                }
            }
        }

        private fun DataOutputStream.frame(type: Int, flags: Int, stream: Int, payload: ByteArray = ByteArray(0)) {
            writeByte(payload.size shr 16)
            writeShort(payload.size)
            writeByte(type)
            writeByte(flags)
            writeInt(stream)
            write(payload)
            flush()
        }

        private fun int(value: Int): ByteArray = ByteArray(4) { (value shr (24 - 8 * it)).toByte() }

        private companion object {
            const val PREFACE_BYTES = 24
            const val DATA = 0
            const val HEADERS = 1
            const val RST_STREAM = 3
            const val SETTINGS = 4
            const val GOAWAY = 7
            const val ACK = 1
            const val END_STREAM = 1
            const val END_HEADERS = 4
            const val REFUSED_STREAM = 7

            /** HPACK's own numbers for these two. */
            const val STATUS_200 = 0x88.toByte()
            const val STATUS_204 = 0x89.toByte()
        }
    }
}
