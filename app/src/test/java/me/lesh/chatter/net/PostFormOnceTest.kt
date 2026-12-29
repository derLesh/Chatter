package me.lesh.chatter.net

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class PostFormOnceTest {
    /**
     * Answers the first request on a connection and hangs up on the second, like a kept connection that
     * dies. OkHttp sends an ordinary form again over a new one then.
     */
    @Test
    fun aFormIsNotSentAgainWhenTheAnswerGetsLost() = runBlocking {
        val posts = AtomicInteger()
        ServerSocket(0, 50, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                runCatching { while (true) server.accept().let { thread(isDaemon = true) { runCatching { it.use { serve(it, posts) } } } } }
            }
            val url = "http://127.0.0.1:${server.localPort}/"
            val http = OkHttpClient()
            http.getJson<JsonObject>(url)
            try {
                http.postFormOnce<JsonObject>(url, mapOf("refresh_token" to "r"))
                fail("The answer never came")
            } catch (_: IOException) {
                // Lost, as it should be.
            }
            assertEquals(1, posts.get())
        }
    }

    /** The parser's own message quotes the answer, and messages reach the screen and the log. */
    @Test
    fun anUnexpectedAnswerIsNotQuoted() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("")
                .body("""{"access_token":["s3cret"]""".toResponseBody()).build()
        }.build()
        try {
            http.postFormOnce<JsonObject>("https://id.twitch.tv/oauth2/token", emptyMap())
            fail("Not an answer to use")
        } catch (e: IOException) {
            assertEquals("Unexpected answer from id.twitch.tv", e.message)
            assertEquals(null, e.cause)
        }
    }

    private fun serve(socket: Socket, posts: AtomicInteger) {
        val input = socket.getInputStream().bufferedReader()
        while (true) {
            val request = input.readLine() ?: return
            var length = 0
            while (true) {
                val header = input.readLine()?.takeIf { it.isNotEmpty() } ?: break
                if (header.startsWith("Content-Length:", ignoreCase = true)) length = header.substringAfter(':').trim().toInt()
            }
            repeat(length) { input.read() }
            if (request.startsWith("POST")) {
                posts.incrementAndGet()
                return
            }
            socket.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n{}".toByteArray()) }.flush()
        }
    }
}
