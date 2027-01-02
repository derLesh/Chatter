package me.lesh.chatter.testing

import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit

/** Runs each request where it is made, so the test's clock covers it. */
internal class RightHere : AbstractExecutorService() {
    override fun execute(command: Runnable) = command.run()
    override fun shutdown() = Unit
    override fun shutdownNow(): List<Runnable> = emptyList()
    override fun isShutdown() = false
    override fun isTerminated() = false
    override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
}
