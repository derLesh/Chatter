package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.channels.RemovedPage
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.Parameterized
import kotlin.random.Random

/**
 * Drops, slow and missing JOINs, slow and refused answers, and channels opened, removed and put
 * back, in random order; then the chats are compared with what was written. Half of the seeds
 * refuse nothing, so there not one message may be missing.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(Parameterized::class)
class JoinGapRandomTest(private val seed: Int) : JoinGapSetup() {
    private val random = Random(seed)
    private val refusing = seed % 2 == 1

    private val closed = HashMap<String, RemovedPage>()
    private val openSince = names.associateWithTo(HashMap()) { 0L }
    private var written = 0
    private var slow = false
    private var network = 1L
    private var socketsSeen = 0
    private var socketAge = 0
    private var lastConnectionAt = 0L

    /** Mentions written in an open channel once Chatter knows how far the phone's clock is off. */
    private val newMentions = HashMap<String, Said>()

    private val steps = mutableListOf<Pair<Long, String>>()

    @Test
    fun theChatsHaveWhatWasWritten() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        receivedAfterMs = { if (random.nextInt(100) < LATE_PERCENT) random.nextLong(500, 2_500) else random.nextLong(100, 300) }
        neverConfirmed += names.drop(1).shuffled(random).take(2)
        names.forEach { write(it) }
        pass(1_000)
        openApp()
        socketsSeen = sockets.opened.size
        go(1_000)
        write("c1")
        repeat(80) { step() }
        settle()
        check()
    }

    private fun step() {
        val open = names - closed.keys
        when (random.nextInt(20)) {
            in 0..8 -> repeat(random.nextInt(1, 6)) { write(names.random(random)) }
            9, 10 -> did("open") { open.random(random).also { chat.windows.setChannels(this, setOf(it)) } }
            11 -> did("drop") { connection.setNetwork(null, validated = false); confirmed.clear() }
            12, 13 -> did("network") { connection.setNetwork(++network, validated = true) }
            14 -> did("RECONNECT") { if (confirmed.isNotEmpty()) sockets.opened.last().receive(":tmi.twitch.tv RECONNECT\r\n") }
            15 -> did("confirming") { confirming = random.nextInt(3) > 0; confirming }
            16 -> did("slow service") { slow = random.nextBoolean(); requests.hold = { slow && it.url.host == SERVICE }; slow }
            17 -> did("service") { serviceStatus = if (refusing) listOf(200, 200, 429, 500, 403).random(random) else 200; serviceStatus }
            18 -> open.takeIf { it.size > 15 }?.let { did("remove") { it.random(random).also(::remove) } }
            19 -> closed.keys.randomOrNull(random)?.let { did("put back") { putBack(it) } }
        }
        go(if (random.nextInt(8) == 0) random.nextLong(5_000, 40_000) else random.nextLong(100, 1_500))
        if (random.nextInt(4) == 0) requests.answer(lookedUpWhenAsked = random.nextBoolean())
    }

    private fun did(what: String, action: () -> Any?) {
        steps += scope.currentTime to "$what ${action()}"
        scope.runCurrent()
    }

    private fun write(channel: String) {
        val mention = random.nextInt(4) == 0
        val id = "m${written++}"
        say(channel, id, if (mention) "ping" else "text")
        if (mention && scope.currentTime > 2_000 && channel !in closed) newMentions[id] = said.last()
    }

    private fun remove(channel: String) {
        scope.launch { closed[channel] = channels.remove(channel)!! }
        scope.runCurrent()
        confirmed -= channel
        newMentions.values.removeAll { it.channel == channel && idOf(it) !in mentions }
    }

    private fun putBack(channel: String): String {
        val page = closed.remove(channel)!!
        openSince[channel] = phoneTime()
        scope.launch { channels.putBack(page) }
        return channel
    }

    /** Time goes by, and Twitch welcomes the login on each new socket. */
    private fun go(ms: Long) = repeat((ms / 100).toInt()) { _ ->
        pass(100)
        if (sockets.opened.size != socketsSeen) {
            socketsSeen = sockets.opened.size
            socketAge = 0
            confirmed.clear()
        }
        if (++socketAge == 3 && !sockets.opened.last().cancelled) welcome()
    }

    /**
     * All is well again. What was refused takes one more connection. Where nothing was, every
     * second run ends without one, as it would also repair what should have been there before.
     */
    private fun settle() {
        confirming = true
        serviceStatus = 200
        requests.hold = { false }
        requests.answer()
        if (refusing || seed % 4 == 0) {
            connection.setNetwork(null, validated = false)
            confirmed.clear()
            go(2_000)
            names.forEach { write(it) }
            lastConnectionAt = scope.currentTime
        }
        if (connection.state.value != ConnectionState.Connected) connection.setNetwork(++network, validated = true)
        go(90_000)
    }

    private fun check() {
        val open = names - closed.keys
        assertEquals("seed $seed", open - neverConfirmed, open.filter { it in confirmed })
        open.forEach { channel ->
            val there = shown(channel)
            assertEquals("shown twice in ${story(channel)}", there.distinct(), there)
            val lines = said.filter { it.channel == channel }.associateBy(::idOf)
            val times = there.map { lines.getValue(it).at }
            assertEquals("out of order in ${story(channel)}", times.sorted(), times)

            val missing = lines.values.filter { idOf(it) !in there && !excused(it) }.map(::idOf)
            assertEquals("missing in ${story(channel)}", emptyList<String>(), missing)
            assertTrue("no request after the last drop in ${story(channel)}", askedFor(channel).any { it.at >= lastConnectionAt })

            val reported = mentions.filter { it in lines }
            assertEquals("a mention twice in ${story(channel)}", reported.distinct(), reported)
            val unreported = newMentions.filter { (id, it) -> id in lines && id !in reported && !excused(it) }.keys
            assertEquals("no mention in ${story(channel)}", emptySet<String>(), unreported)
            val old = reported.filter { it !in newMentions && lines.getValue(it).at < openSince.getValue(channel) }
            assertEquals("an old mention in ${story(channel)}", emptyList<String>(), old)
        }
        assertEquals("a spinner is left, seed $seed", emptySet<String>(), chat.historyLoading.value)
        assertEquals("a pill is left, seed $seed", null, chat.connectionStatus.value)
        val connections = sockets.opened.size
        open.forEach {
            val times = askedFor(it).size
            assertTrue("$times requests on $connections connections in ${story(it)}", times <= 2 * (connections + PUT_BACK))
        }
        val before = asked.size
        // After six silent minutes the connection counts as dead and starts over.
        go(150_000)
        val late = asked.drop(before).firstOrNull()?.let { "at ${it.at} for ${story(it.channel)}" }
        assertEquals("the service was asked for no reason", null, late)
    }

    /**
     * Only a refused request is not repeated, so its messages and those until the JOIN are missing.
     * A channel never joined has only what was written before the last request.
     */
    private fun excused(message: Said): Boolean {
        val (later, earlier) = askedFor(message.channel).partition { START + it.at >= message.receivedAt }
        return later.any { it.status in REFUSALS } || earlier.lastOrNull()?.let { it.status in REFUSALS } == true ||
            message.channel in neverConfirmed && later.isEmpty()
    }

    /** All that happened, to read when a seed fails. */
    private fun story(channel: String): String {
        val requests = askedFor(channel).map { it.at to "asked after ${it.after?.minus(START)}: ${it.status}" }
        val lines = said.filter { it.channel == channel }.map { it.at - START to "wrote ${idOf(it)} ${it.line.substringAfterLast(':')}" }
        return "$channel, seed $seed:\n" + (steps + requests + lines).sortedBy { it.first }.joinToString("\n") { (at, what) -> "$at $what" }
    }

    private fun idOf(message: Said) = message.line.substringAfter("@id=").substringBefore(";")

    companion object {
        private const val SERVICE = "recent-messages.robotty.de"

        private val REFUSALS = setOf(429, 403)

        /** Of the messages, how many the service gets later than most. In real chats it was one in 30. */
        private const val LATE_PERCENT = 25

        /** Often enough for a channel removed and put back again and again. */
        private const val PUT_BACK = 5

        @JvmStatic
        @Parameterized.Parameters(name = "seed {0}")
        fun seeds() = (1..60).toList()
    }
}
