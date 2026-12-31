package me.lesh.chatter.net

import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

/** A picture larger than the limit fails, whether or not the server says its size. */
class ImageSizeLimitTest {
    private var answer = ""
    private val server = FakeHost { answer }
    private val http = OkHttpClient.Builder().addInterceptor(ImageSizeLimit(maxBytes = 1_000)).build()

    private fun fetch(): ByteArray =
        http.newCall(Request.Builder().url(server.url).build()).execute().use { it.body.bytes() }

    @After
    fun close() = server.close()

    @Test
    fun aPictureWithinTheLimitLoads() {
        answer = "HTTP/1.1 200 OK\r\nContent-Length: 1000\r\nConnection: close\r\n\r\n" + "x".repeat(1_000)
        assertEquals(1_000, fetch().size)
    }

    @Test
    fun aPictureThatSaysItIsTooLargeIsNotRead() {
        answer = "HTTP/1.1 200 OK\r\nContent-Length: 1001\r\nConnection: close\r\n\r\n" + "x".repeat(1_001)
        try {
            fetch()
            fail("a picture over the limit cannot load")
        } catch (e: IOException) {
            // Expected.
        }
    }

    @Test
    fun aPictureThatDoesNotSayItsSizeStopsAtTheLimit() {
        // Without a length the body runs until the connection closes.
        answer = "HTTP/1.1 200 OK\r\nConnection: close\r\n\r\n" + "x".repeat(50_000)
        try {
            fetch()
            fail("a picture over the limit cannot load")
        } catch (e: IOException) {
            // Expected.
        }
    }
}
