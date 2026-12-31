package me.lesh.chatter.net

import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** Answers each request with what [answer] says for its path, verbatim, one request per connection. */
internal class FakeHost(private val answer: (path: String) -> String) : AutoCloseable {
    private val socket = ServerSocket(0)
    val url: String get() = "http://127.0.0.1:${socket.localPort}"
    val port: Int get() = socket.localPort
    val asked = CopyOnWriteArrayList<String>()

    init {
        thread(isDaemon = true) {
            while (true) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                client.use {
                    val input = it.getInputStream().bufferedReader()
                    val path = input.readLine()?.split(' ')?.getOrNull(1) ?: return@use
                    while (input.readLine()?.isNotEmpty() == true) Unit
                    asked += path
                    // Fails when the app hangs up in the middle of a picture over the limit.
                    runCatching {
                        it.getOutputStream().apply {
                            write(answer(path).toByteArray())
                            flush()
                        }
                    }
                }
            }
        }
    }

    override fun close() = socket.close()
}
