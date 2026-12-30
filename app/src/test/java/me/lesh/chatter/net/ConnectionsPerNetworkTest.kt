package me.lesh.chatter.net

import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.internal.concurrent.TaskRunner
import okhttp3.internal.connection.asBufferedSocket
import okhttp3.internal.http2.Header
import okhttp3.internal.http2.Http2Connection
import okhttp3.internal.http2.Http2Stream
import okio.buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** The services answer with the number of the connection a request came in on. */
class ConnectionsPerNetworkTest {
    private val service = Service()
    private val connections = ConnectionsPerNetwork()
    private val http2 = client(Protocol.H2_PRIOR_KNOWLEDGE)
    private val http1 = client(Protocol.HTTP_1_1)

    private fun client(protocol: Protocol) = OkHttpClient.Builder()
        .protocols(listOf(protocol))
        .readTimeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .addInterceptor(connections)
        .build()

    @After
    fun close() {
        service.close()
        listOf(http1, http2).forEach { it.dispatcher.executorService.shutdown() }
    }

    private suspend fun OkHttpClient.ask(path: String = ""): String =
        fetch(Request.Builder().url("http://127.0.0.1:${service.port}/$path").build())

    private fun test(block: suspend () -> Unit) = runBlocking { withTimeout(20_000) { block() } }

    @Test
    fun aRequestAfterASwitchDoesNotWaitOnTheDeadNetwork() = test {
        for (http in listOf(http1, http2)) {
            connections.setNetwork(WIFI)
            val old = http.ask()
            service.networkDies()

            connections.setNetwork(MOBILE)

            assertEquals("${old.toInt() + 1}", http.ask())
        }
    }

    @Test
    fun aRequestLeftOnTheDeadNetworkDrawsNoOthersToIt() = runBlocking {
        connections.setNetwork(WIFI)
        http2.ask()
        service.networkDies()
        val timeout = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) {
            try {
                http2.ask()
                null
            } catch (e: SocketTimeoutException) {
                e
            }
        }
        service.awaitUnanswered()

        connections.setNetwork(MOBILE)

        assertEquals("2", http2.ask())
        assertEquals("2", http2.ask())
        assertNotNull(timeout.await())
    }

    @Test
    fun theDeadNetworkIsLeftAlsoWhenNoneTookOverAtFirst() = test {
        connections.setNetwork(WIFI)
        http2.ask()
        service.networkDies()

        connections.setNetwork(null)
        connections.setNetwork(MOBILE)

        assertEquals("2", http2.ask())
    }

    @Test
    fun whatRunsOnTheOldNetworkFinishesThere() = runBlocking {
        connections.setNetwork(WIFI)
        val picture = async(Dispatchers.IO, CoroutineStart.UNDISPATCHED) { http2.ask("slow") }
        service.awaitUnanswered()

        connections.setNetwork(MOBILE)
        assertEquals("2", http2.ask())
        service.answerSlow.countDown()

        assertEquals("1", picture.await())
    }

    @Test
    fun theSameNetworkReportedAgainKeepsTheConnection() = test {
        http2.ask()
        repeat(5) {
            connections.setNetwork(WIFI)
            assertEquals("1", http2.ask())
        }
    }

    /** What the others rest on: without a switch the request really is lost. */
    @Test
    fun withoutASwitchTheRequestTimesOut() {
        connections.setNetwork(WIFI)
        test { http2.ask() }
        service.networkDies()

        assertThrows(SocketTimeoutException::class.java) { test { http2.ask() } }
    }

    private class Service {
        private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val opened = AtomicInteger()
        private val unanswered = CountDownLatch(1)

        /** Connections up to this number take everything in and answer nothing. */
        @Volatile private var dead = 0
        val port get() = server.localPort
        val answerSlow = CountDownLatch(1)

        init {
            thread(isDaemon = true) {
                while (true) {
                    val socket = runCatching { server.accept() }.getOrNull() ?: break
                    val number = opened.incrementAndGet()
                    thread(isDaemon = true) { runCatching { serve(socket, number) } }
                }
            }
        }

        fun networkDies() {
            dead = opened.get()
        }

        fun awaitUnanswered() = check(unanswered.await(5, TimeUnit.SECONDS))

        fun close() {
            answerSlow.countDown()
            server.close()
        }

        private fun serve(socket: Socket, number: Int) {
            val connection = socket.asBufferedSocket()
            if (connection.source.peek().readUtf8(3) == "GET") {
                while (true) {
                    do {
                        val line = connection.source.readUtf8LineStrict()
                    } while (line.isNotEmpty())
                    if (number <= dead) continue
                    connection.sink.writeUtf8("HTTP/1.1 200 OK\r\nContent-Length: ${"$number".length}\r\n\r\n$number").flush()
                }
            }
            val listener = object : Http2Connection.Listener() {
                override fun onStream(stream: Http2Stream) = answer(stream, number)
            }
            Http2Connection.Builder(client = false, TaskRunner.INSTANCE).socket(connection, "phone").listener(listener).build().start()
        }

        private fun answer(stream: Http2Stream, number: Int) {
            val slow = stream.takeHeaders()[":path"] == "/slow"
            if (number <= dead || slow) unanswered.countDown()
            if (number <= dead) return
            if (slow) answerSlow.await()
            stream.writeHeaders(listOf(Header(":status", "200")), outFinished = false, flushHeaders = false)
            stream.sink.buffer().use { it.writeUtf8("$number") }
        }
    }

    private companion object {
        const val WIFI = 1L
        const val MOBILE = 2L
        const val TIMEOUT_MS = 2_000L
    }
}
