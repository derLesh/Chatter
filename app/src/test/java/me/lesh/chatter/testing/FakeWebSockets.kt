package me.lesh.chatter.testing

import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.IOException

/** Hands out sockets that go nowhere, for a test to play the server. */
class FakeWebSockets : OkHttpClient() {
    class Socket(private val request: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<String>()
        var cancelled = false
            private set
        var closed = false
            private set

        fun receive(text: String) = listener.onMessage(this, text)

        fun fail() = listener.onFailure(this, IOException("Connection reset"), null)

        override fun request() = request
        override fun queueSize() = 0L
        override fun send(text: String) = sent.add(text)
        override fun send(bytes: ByteString) = true
        override fun close(code: Int, reason: String?): Boolean {
            closed = true
            return true
        }
        override fun cancel() {
            cancelled = true
        }
    }

    val opened = mutableListOf<Socket>()

    override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket =
        Socket(request, listener).also(opened::add)
}
