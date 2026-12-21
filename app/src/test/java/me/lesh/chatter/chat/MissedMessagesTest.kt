package me.lesh.chatter.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.net.RecentMessages
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What a reconnect loads, and when the chat says that something is missing. Times are in seconds. */
@OptIn(ExperimentalCoroutinesApi::class)
class MissedMessagesTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val settings = MutableStateFlow(Settings(messageLimit = 2_000))
    private val buffers = MessageBuffers(scope, dispatcher, settings)

    private val builder = MessageBuilder(
        object : EmoteSource {
            override fun lookup(channelId: String?, word: String): Emote? = null
            override fun lookupOwnTwitch(channelId: String?, word: String): Emote? = null
        },
        { _, _, _ -> emptyList() },
    )

    private val notices = object : ChatNotices {
        override fun chatCleared() = ""
        override fun timeout(name: String, seconds: Int) = ""
        override fun ban(name: String) = ""
        override fun notConfirmed() = ""
        override fun messagesMissing() = "missing"
        override fun messagesMaybeMissing() = "maybe missing"
    }

    /** Everything written per channel, as the history service has it; null while it is down. */
    private var written: MutableMap<String, List<Int>>? = HashMap()
    private var serviceError: String? = null
    /** What moderators did during the gap, after everything in [written]. */
    private val moderation = mutableListOf<String>()
    private val requests = mutableListOf<Triple<String, Int, Long?>>()
    private val lastLive = HashMap<String, Long>()
    private val ready = HashSet<String>()
    private var answerGate: CompletableDeferred<Unit>? = null

    /** What the last merge was told. */
    private var missedFrom: Long? = null
    private fun missedFrom(channel: String) = missed.missedFrom(channel)

    private val missed: MissedMessages = MissedMessages(
        buffers,
        notices,
        dispatcher,
        messageLimit = { settings.value.messageLimit },
        lastLive = { lastLive[it] ?: 0L },
        roomStateReady = { it in ready },
        fetch = { channel, limit, after ->
            requests += Triple(channel, limit, after)
            answerGate?.await()
            val times = written?.get(channel).orEmpty().takeIf { written != null } ?: throw IOException("down")
            RecentMessages(
                times.filter { after == null || it * 1_000L > after }.takeLast(limit).map { line(channel, it) } + moderation,
                errorCode = serviceError,
            )
        },
        merge = { channel, lines, watermark ->
            missedFrom = missedFrom(channel)
            val history = HistoryLines(lines)
            buffers.markDeleted(channel, predicate = history::deletes)
            buffers.merge(channel, buffers.neverIn(channel, history.items { build(it, historical = true) }, watermark))
        },
    )

    private fun line(channel: String, at: Int) =
        "@id=$channel-$at;tmi-sent-ts=${at * 1_000L};rm-received-ts=${at * 1_000L} :a!a@a.tmi.twitch.tv PRIVMSG #$channel :$at"

    private fun build(line: String, historical: Boolean = false) = build(IrcMessage.parse(line)!!, historical)

    private fun build(msg: IrcMessage, historical: Boolean) = builder.build(msg, "", null, MentionMatcher("", emptyList()), historical)

    private fun live(channel: String, times: Iterable<Int>) = times.forEach { at ->
        buffers.add(build(line(channel, at))!!)
        lastLive[channel] = at * 1_000L
    }

    private fun TestScope.shown(page: String): List<String> = shownItems(page).map { it.text }

    private fun TestScope.shownItems(page: String): List<ChatItem> {
        val watcher = launch { buffers.messages(page).collect {} }
        advanceUntilIdle()
        return buffers.messages(page).value.also { watcher.cancel() }
    }

    private fun texts(times: Iterable<Int>) = times.map(Int::toString)

    @Test
    fun aFilledGapLeavesNoLine() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..100)
        missed.connectionLost()
        written!!["a"] = (1..700).toList()
        live("a", 701..702)

        val fresh = missed.fill("a")

        assertEquals(texts(101..700), fresh.map { it.text })
        assertEquals(texts(1..702), shown("a"))
        assertEquals("a few seconds before the last message", listOf(Triple("a", 800, 95_000L)), requests)
    }

    @Test
    fun mergingKnowsFromWhenOnMessagesWereMissed() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..100)
        assertEquals("no gap", null, missed.missedFrom("a"))
        missed.connectionLost()
        written!!["a"] = (1..110).toList()

        missed.fill("a")

        assertEquals(95_000L, missedFrom)
        assertEquals("filled", null, missed.missedFrom("a"))
    }

    @Test
    fun aChannelWithoutMessagesMissedNothing() = runTest(dispatcher) {
        buffers.open("a")
        buffers.open("b")
        live("b", 1..1)
        missed.connectionLost()
        written!!["a"] = (1..5).toList()

        assertEquals(5, missed.fill("a").size)
        assertEquals(null, missedFrom)
    }

    @Test
    fun whatWasDeletedDuringTheGapIsMarkedInTheChat() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written!!["a"] = listOf(1, 2, 3)
        moderation += "@target-msg-id=a-2;tmi-sent-ts=9000;rm-received-ts=9000 :tmi.twitch.tv CLEARMSG #a :2"

        assertTrue("nothing was missed", missed.fill("a").isEmpty())
        assertEquals(listOf("2"), shownItems("a").filter { it.deleted }.map { it.text })
    }

    @Test
    fun aTimeoutDuringTheGapSparesWhatWasWrittenAfterIt() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written!!["a"] = listOf(1, 2, 3, 4)
        moderation += "@ban-duration=5;tmi-sent-ts=5000;rm-received-ts=5000 :tmi.twitch.tv CLEARCHAT #a :a"
        // Back from the timeout, and written before the gap was filled.
        live("a", 11..12)

        missed.fill("a")

        assertEquals(texts(1..4) + texts(11..12), shown("a"))
        assertEquals(listOf("11", "12"), shownItems("a").filter { !it.deleted }.map { it.text })
    }

    @Test
    fun aGapThatIsTooLargeIsMarkedWhereItIs() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..100)
        missed.connectionLost()
        written!!["a"] = (1..1_000).toList()
        live("a", 1_001..1_001)

        missed.fill("a")

        assertEquals(texts(1..100) + "missing" + texts(201..1_001), shown("a"))
    }

    @Test
    fun anAnswerThatIsFullButReachesBackIsComplete() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..100)
        missed.connectionLost()
        // Exactly 800 after the overlap, the oldest of them from before the drop.
        written!!["a"] = (1..895).toList()

        missed.fill("a")

        assertEquals(texts(1..895), shown("a"))
    }

    @Test
    fun aFailedLoadOnlySaysThatSomethingMayBeMissing() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written = null
        live("a", 50..51)

        assertTrue(missed.fill("a").isEmpty())

        assertEquals(listOf("1", "2", "3", "maybe missing", "50", "51"), shown("a"))
    }

    @Test
    fun aServiceThatDidNotListenMayLackTheNewest() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        serviceError = RecentMessages.NOT_LISTENING
        written!!["a"] = listOf(1, 2, 3)

        missed.fill("a")

        assertEquals(listOf("1", "2", "3", "maybe missing"), shown("a"))
    }

    @Test
    fun nothingWrittenMeanwhileLeavesNoTrace() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written!!["a"] = listOf(1, 2, 3)

        assertTrue(missed.fill("a").isEmpty())

        assertEquals(listOf("1", "2", "3"), shown("a"))
    }

    @Test
    fun aQuietChannelIsMarkedAtTheDropInACombinedChat() = runTest(dispatcher) {
        buffers.setGroups(mapOf("group" to listOf("busy", "quiet")))
        buffers.open("busy")
        buffers.open("quiet")
        live("quiet", 1..1)
        live("busy", 2..9)
        missed.connectionLost()
        written!!["busy"] = (2..12).toList()
        missed.fill("busy")
        written = null

        missed.fill("quiet")

        assertEquals(texts(1..9) + "maybe missing" + texts(10..12), shown("group"))
        assertEquals(listOf("1", "maybe missing"), shown("quiet"))
    }

    @Test
    fun aSecondTryAtTheSameGapReplacesTheLine() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        written = null
        repeat(2) {
            missed.connectionLost()
            missed.fill("a")
        }
        assertEquals("one line for one gap", listOf("1", "2", "3", "maybe missing"), shown("a"))

        missed.connectionLost()
        written = hashMapOf("a" to (1..5).toList())
        missed.fill("a")

        assertEquals(texts(1..5), shown("a"))
    }

    @Test
    fun aDropWhileLoadingKeepsTheOlderGap() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        live("a", 10..11)
        missed.connectionLost()
        written!!["a"] = (1..15).toList()

        missed.fill("a")

        assertEquals(texts(1..15), shown("a"))
    }

    @Test
    fun aSmallMessageLimitAsksForNoMoreThanFits() = runTest(dispatcher) {
        settings.value = Settings(messageLimit = 200)
        buffers.open("a")
        live("a", 1..300)
        missed.connectionLost()
        written!!["a"] = (1..1_000).toList()

        missed.fill("a")

        assertEquals(200, requests.single().second)
        assertEquals("all from before the gap is trimmed, so no line at the top", texts(801..1_000), shown("a"))
    }

    @Test
    fun trimmedMessagesDoNotCountAsMissed() = runTest(dispatcher) {
        settings.value = Settings(messageLimit = 100)
        buffers.open("a")
        live("a", 1..300)
        // Within the overlap, but trimmed by now.
        settings.value = Settings(messageLimit = 2)
        buffers.trimAll(2)
        missed.connectionLost()
        settings.value = Settings(messageLimit = 100)
        written!!["a"] = (1..301).toList()

        assertEquals(listOf("301"), missed.fill("a").map { it.text })
    }

    @Test
    fun aChannelWithoutMessagesIsLoadedLikeTheFirstTime() = runTest(dispatcher) {
        buffers.open("a")
        missed.connectionLost()
        written!!["a"] = (1..500).toList()

        missed.fill("a")

        assertEquals(listOf(Triple("a", 100, null)), requests)
        assertEquals(texts(401..500), shown("a"))
    }

    @Test
    fun aForgottenChannelIsNotAskedFor() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        missed.forget("a")

        assertTrue(missed.fill("a").isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test
    fun liveMessagesCannotMoveTheReconnectTrimBoundary() = runTest(dispatcher) {
        settings.value = Settings(messageLimit = 5)
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written!!["a"] = (1..5).toList()
        answerGate = CompletableDeferred()
        val filling = async { missed.fill("a") }
        runCurrent()
        live("a", 6..10)

        answerGate!!.complete(Unit)
        val fresh = filling.await()

        assertEquals(listOf("4", "5"), fresh.map { it.text })
        assertEquals(listOf("6", "7", "8", "9", "10"), shown("a"))
    }

    @Test
    fun aDelayedJoinGetsATailAfterItsRoomState() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written!!["a"] = (1..4).toList()
        answerGate = CompletableDeferred()
        val filling = async {
            missed.fill("a") {
                ready += "a"
                true
            }
        }
        runCurrent()
        assertEquals(1, requests.size)
        written!!["a"] = (1..5).toList()

        answerGate!!.complete(Unit)
        answerGate = null
        val fresh = filling.await()

        assertEquals(2, requests.size)
        assertEquals(listOf("4", "5"), fresh.map { it.text })
        assertEquals(texts(1..5), shown("a"))
    }

    @Test
    fun aJoinThatNeverBecomesReadyLeavesAWarning() = runTest(dispatcher) {
        settings.value = Settings(messageLimit = 3)
        buffers.open("a")
        live("a", 1..2)
        missed.connectionLost()
        written!!["a"] = (1..2).toList()
        answerGate = CompletableDeferred()
        val filling = async { missed.fill("a") { answerGate!!.await(); false } }
        runCurrent()
        live("a", 3..4)

        answerGate!!.complete(Unit)
        filling.await()

        assertEquals(1, requests.size)
        assertEquals(listOf("maybe missing", "3", "4"), shown("a"))
    }

    @Test
    fun aChannelWithoutMessagesDoesNotWaitForRoomState() = runTest(dispatcher) {
        buffers.open("a")
        missed.connectionLost()
        written!!["a"] = listOf(1)
        var waited = false

        missed.fill("a") {
            waited = true
            false
        }

        assertTrue("first load", !waited)
        assertEquals(1, requests.size)
    }

    @Test
    fun aDisconnectCancelsTheWaitWithoutClosingTheGap() = runTest(dispatcher) {
        buffers.open("a")
        live("a", 1..3)
        missed.connectionLost()
        written!!["a"] = (1..4).toList()
        val filling = async { missed.fill("a") { awaitCancellation() } }
        runCurrent()
        assertEquals(1, requests.size)

        filling.cancel()
        runCurrent()
        assertTrue(filling.isCancelled)

        assertEquals(listOf("a"), missed.channels())
        assertEquals(texts(1..3), shown("a"))
        assertEquals(1, requests.size)
    }
}
