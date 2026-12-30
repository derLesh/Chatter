package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The buffers on a test dispatcher: single-threaded like in the app, advanced by the test so the
 * publishing can be observed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MessageBuffersTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val settings = MutableStateFlow(Settings(messageLimit = 3))
    private val moderated = MutableStateFlow(emptySet<String>())
    private val buffers = MessageBuffers(scope, dispatcher, settings, moderated)

    private fun message(channel: String, id: String, text: String = id, login: String = "someone") =
        ChatItem(
            id = id,
            channel = channel,
            kind = MessageKind.Chat,
            timestamp = id.hashCode().toLong(),
            login = login,
            text = text,
        )

    /**
     * Runs a test with collectors on the given channels, since nothing is published to unwatched
     * channels. The collectors are cancelled at the end.
     */
    private fun watching(vararg channels: String, body: TestScope.(shown: (String) -> List<ChatItem>) -> Unit) =
        runTest(dispatcher) {
            channels.forEach { buffers.open(it) }
            val watchers = channels.map { channel -> launch { buffers.messages(channel).collect {} } }
            advanceUntilIdle()
            body { channel -> buffers.messages(channel).value }
            watchers.forEach { it.cancel() }
        }

    @Test
    fun anUnconfirmedOwnMessageGivesWayToTwitchsCopyFromHistory() = watching("forsen") { shown ->
        val echo = message("forsen", "local-1", text = "hello  there", login = "lukas")
            .copy(isOwn = true, timestamp = 10_000, deleted = true)
        val other = message("forsen", "local-2", text = "something else", login = "lukas").copy(isOwn = true, timestamp = 11_000)
        buffers.add(echo)
        buffers.add(other)
        // Sent again right away, so it went out with an extra mark; and on a slightly different clock.
        val copy = message("forsen", "real-1", text = "hello there" + RepeatedMessages.SUFFIX, login = "lukas")
            .copy(isOwn = true, timestamp = 10_400)
        buffers.dropEchoesOf("forsen", listOf(copy))
        buffers.merge("forsen", listOf(copy))
        advanceUntilIdle()
        assertEquals(listOf("real-1", "local-2"), shown("forsen").map { it.id })
    }

    @Test
    fun anOwnMessageMuchLaterIsNotTakenForTheEcho() = watching("forsen") { shown ->
        buffers.add(message("forsen", "local-1", text = "gg", login = "lukas").copy(isOwn = true, timestamp = 10_000))
        buffers.dropEchoesOf("forsen", listOf(message("forsen", "real-9", text = "gg", login = "lukas").copy(isOwn = true, timestamp = 120_000)))
        advanceUntilIdle()
        assertEquals(listOf("local-1"), shown("forsen").map { it.id })
    }

    @Test
    fun aMessageTheChatAlreadyHasIsNotTakenForTheEcho() = watching("forsen") { shown ->
        val first = message("forsen", "real-1", text = "gg", login = "lukas").copy(isOwn = true, timestamp = 10_000)
        buffers.add(first)
        buffers.add(first.copy(id = "local-2", timestamp = 11_000))
        buffers.dropEchoesOf("forsen", listOf(first))
        advanceUntilIdle()
        assertEquals(listOf("real-1", "local-2"), shown("forsen").map { it.id })
    }

    @Test
    fun aMessageFromASharedChatPartnerOrAnAnnouncementIsNotTakenForTheEcho() = watching("forsen") { shown ->
        val echo = message("forsen", "local-1", text = "gg", login = "lukas").copy(isOwn = true, timestamp = 10_000)
        buffers.add(echo)
        buffers.dropEchoesOf("forsen", listOf(echo.copy(id = "copy", sourceRoomId = "77"), echo.copy(id = "notice", kind = MessageKind.UserNotice)))
        advanceUntilIdle()
        assertEquals(listOf("local-1"), shown("forsen").map { it.id })
    }

    @Test
    fun emotesThatArriveLateAreDrawnIntoTheMessagesAlreadyOnScreen() = watching("forsen") { shown ->
        // Stands in for the emote tables: empty until the provider answers.
        var known = emptySet<String>()
        fun body() = MessageBody.lazily(
            segments = { listOf(if ("catJAM" in known) Segment.Text("<emote>") else Segment.Text("catJAM")) },
            badges = { emptyList() },
            worthKeeping = { known.isEmpty() },
        )
        buffers.add(message("forsen", "1").copy(body = body()))
        advanceUntilIdle()
        assertEquals(listOf(Segment.Text("catJAM")), shown("forsen").single().segments)

        known = setOf("catJAM")
        buffers.rebuildAll()
        advanceUntilIdle()
        assertEquals(listOf(Segment.Text("<emote>")), shown("forsen").single().segments)
    }

    @Test
    fun aSevenTvBadgeToldAfterTheMessageIsAddedToIt() = watching("forsen") { shown ->
        val twitch = Badge("https://twitch/sub.png", "Subscriber", set = "subscriber")
        val oldSevenTv = Badge("https://7tv/old.webp", "Old", BadgeProvider.SevenTv, set = "old")
        val newSevenTv = Badge("https://7tv/new.webp", "New", BadgeProvider.SevenTv, set = "new")
        fun body() = MessageBody.lazily(segments = { emptyList() }, badges = { listOf(twitch, oldSevenTv) })
        buffers.add(message("forsen", "1", login = "lukas").copy(body = body()))
        buffers.add(message("forsen", "2", login = "someone").copy(body = body()))
        advanceUntilIdle()

        buffers.restyle("Lukas", newSevenTv, paint = null)
        advanceUntilIdle()

        val (lukas, someone) = shown("forsen")
        assertEquals(listOf(twitch, newSevenTv), lukas.badges)
        assertEquals(listOf(twitch, oldSevenTv), someone.badges)
    }

    @Test
    fun aMessageIsNotBuiltAgainOnceEveryProviderHasAnswered() = watching("forsen") { shown ->
        var builds = 0
        val body = MessageBody.lazily(
            segments = { builds++; emptyList() },
            badges = { emptyList() },
            worthKeeping = { false },
        )
        buffers.add(message("forsen", "1").copy(body = body))
        advanceUntilIdle()
        buffers.rebuildAll()
        advanceUntilIdle()
        assertEquals(1, builds)
        assertTrue(shown("forsen").single().segments.isEmpty())
    }

    @Test
    fun aMessageCanBeTakenBackOutByItsId() = watching("forsen") { shown ->
        buffers.add(message("forsen", "1"))
        buffers.add(message("forsen", "2"))
        advanceUntilIdle()
        buffers.remove("forsen", "1")
        advanceUntilIdle()
        assertEquals(listOf("2"), shown("forsen").map { it.id })

        buffers.add(message("forsen", "1"))
        advanceUntilIdle()
        assertEquals(
            "the id is free again, so the same line can be shown once more",
            listOf("2", "1"),
            shown("forsen").map { it.id },
        )
    }

    @Test
    fun theSameMessageTwiceIsKeptOnce() = watching("forsen") { shown ->
        buffers.add(message("forsen", "1"))
        buffers.add(message("forsen", "1"))
        advanceUntilIdle()
        assertEquals(1, shown("forsen").size)
    }

    @Test
    fun aMessageForAChannelThatIsNotJoinedGoesNowhere() = watching("forsen") { shown ->
        buffers.add(message("xqc", "1"))
        advanceUntilIdle()
        assertTrue(shown("forsen").isEmpty())
        assertTrue(shown("xqc").isEmpty())
    }

    @Test
    fun aMessageThatWasTrimmedAwayCanArriveAgain() = watching("forsen") { shown ->
        listOf("1", "2", "3", "4").forEach { buffers.add(message("forsen", it)) }
        buffers.add(message("forsen", "1"))
        advanceUntilIdle()
        // The id went with the message, so it counts as new again and pushes the limit along.
        assertEquals(listOf("3", "4", "1"), shown("forsen").map { it.id })
    }

    @Test
    fun historyIsFoldedInByTheTimeItWasWritten() = watching("forsen") { shown ->
        buffers.add(message("forsen", "live").copy(timestamp = 300))
        buffers.merge(
            "forsen",
            listOf(
                message("forsen", "old").copy(timestamp = 100),
                message("forsen", "older").copy(timestamp = 200),
                message("forsen", "live").copy(timestamp = 300),
            ),
        )
        advanceUntilIdle()
        assertEquals(listOf("old", "older", "live"), shown("forsen").map { it.id })
    }

    @Test
    fun theBackgroundsKeepAlternatingAcrossAMerge() = watching("forsen") { shown ->
        settings.value = Settings(messageLimit = 10)
        buffers.add(message("forsen", "live").copy(timestamp = 300))
        buffers.merge("forsen", listOf(message("forsen", "old").copy(timestamp = 100)))
        advanceUntilIdle()
        assertEquals(listOf(false, true), shown("forsen").map { it.alternate })
    }

    private fun answer(id: String, parent: String) =
        message("forsen", id).copy(reply = ReplyInfo(parentId = parent, parentLogin = "troll", parentDisplayName = "troll", parentBody = "awful"))

    @Test
    fun answersKnowThatWhatTheyQuoteWasDeleted() = watching("forsen") { shown ->
        settings.value = Settings(messageLimit = 10, deletedMessages = DeletedMessages.Hidden)
        listOf(message("forsen", "root"), message("forsen", "other"), answer("before", "root"), answer("kept", "other")).forEach(buffers::add)
        buffers.markDeleted("forsen") { it.id == "root" }
        buffers.add(answer("after", "root"))
        buffers.merge("forsen", listOf(answer("missed", "root")))
        advanceUntilIdle()
        val answers = shown("forsen").filter { it.reply != null }
        assertEquals(setOf("before", "after", "missed"), answers.filter { it.reply!!.parentDeleted }.map { it.id }.toSet())
        assertTrue(answers.first { it.id == "before" }.answered()!!.deleted)
        assertFalse(answers.first { it.id == "kept" }.answered()!!.deleted)
    }

    @Test
    fun deletedMessagesAreStruckThroughOrHiddenAsTheSettingSays() = watching("forsen") { shown ->
        buffers.add(message("forsen", "1", login = "rulebreaker"))
        buffers.add(message("forsen", "2"))
        buffers.markDeleted("forsen") { it.login == "rulebreaker" }
        advanceUntilIdle()
        assertEquals(listOf(true, false), shown("forsen").map { it.deleted })

        settings.value = Settings(messageLimit = 3, deletedMessages = DeletedMessages.Hidden)
        buffers.republishAll()
        advanceUntilIdle()
        assertEquals(listOf("2"), shown("forsen").map { it.id })
    }

    @Test
    fun hiddenDeletedMessagesStayWhereTheUserIsAMod() = watching("forsen", "xqc") { shown ->
        settings.value = Settings(deletedMessages = DeletedMessages.Hidden)
        moderated.value = setOf("forsen")
        listOf("forsen", "xqc").forEach { channel ->
            buffers.add(message(channel, "$channel-1"))
            buffers.markDeleted(channel) { true }
        }
        advanceUntilIdle()
        assertEquals("off until turned on", emptyList<String>(), shown("forsen").map { it.id })

        settings.value = Settings(deletedMessages = DeletedMessages.Hidden, showDeletedWhereMod = true)
        buffers.republishAll()
        advanceUntilIdle()
        assertEquals(listOf("forsen-1"), shown("forsen").map { it.id })
        assertEquals(emptyList<String>(), shown("xqc").map { it.id })
    }

    @Test
    fun mutingAWordTakesWhatIsAlreadyThereWithIt() = watching("forsen") { shown ->
        buffers.add(message("forsen", "1", text = "spoiler ahead"))
        buffers.add(message("forsen", "2", text = "nothing to see"))
        buffers.dropMuted(MuteFilter(keywords = listOf("spoiler")))
        advanceUntilIdle()
        assertEquals(listOf("2"), shown("forsen").map { it.id })
    }

    @Test
    fun whatTheUserMayNoLongerSeeIsGoneBeforeAnyoneOpensTheChatAgain() = runTest(dispatcher) {
        buffers.open("forsen")
        val watching = launch { buffers.messages("forsen").collect {} }
        buffers.add(message("forsen", "secret"))
        buffers.add(message("forsen", "public"))
        advanceUntilIdle()
        watching.cancel()
        advanceUntilIdle()
        buffers.changeAll { if (it.id == "secret") null else it }
        assertEquals(listOf("public"), buffers.messages("forsen").value.map { it.id })
    }

    @Test
    fun unreadIsCountedPerChannelAndClearedWhenItIsRead() = watching("forsen") { _ ->
        buffers.countUnread("forsen")
        buffers.countUnread("forsen")
        buffers.countUnread("xqc")
        buffers.add(message("forsen", "1")) // the counts come with a publish
        advanceUntilIdle()
        assertEquals(mapOf("forsen" to 2, "xqc" to 1), buffers.unreadMessages.value)

        buffers.clearUnread("forsen")
        advanceUntilIdle()
        assertEquals(mapOf("xqc" to 1), buffers.unreadMessages.value)
    }

    @Test
    fun nothingIsPublishedWhileNobodyIsWatching() = runTest(dispatcher) {
        buffers.open("forsen")
        val flow = buffers.messages("forsen")
        buffers.add(message("forsen", "1"))
        advanceUntilIdle()
        assertTrue("no subscriber, no work", flow.value.isEmpty())

        // Collecting catches up on everything that arrived meanwhile.
        val watcher = launch { flow.collect {} }
        advanceUntilIdle()
        assertEquals(listOf("1"), flow.value.map { it.id })
        watcher.cancel()
    }

    @Test
    fun aChannelThatIsLeftTakesItsMessagesAndItsCountWithIt() = watching("forsen") { _ ->
        buffers.add(message("forsen", "1"))
        buffers.countUnread("forsen")
        advanceUntilIdle()

        buffers.close("forsen")
        advanceUntilIdle()
        assertEquals(emptyMap<String, Int>(), buffers.unreadMessages.value)
        assertEquals(emptyList<String>(), buffers.channels())

        // Joining again starts empty.
        buffers.open("forsen")
        val second = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertTrue(buffers.messages("forsen").value.isEmpty())
        second.cancel()
    }

    @Test
    fun onlyTheOneUsersMessagesComeBackForTheirCard() = watching("forsen") { _ ->
        buffers.add(message("forsen", "1", login = "lukas"))
        buffers.add(message("forsen", "2", login = "someone"))
        buffers.add(message("forsen", "3", login = "LUKAS"))
        advanceUntilIdle()
        val theirs = async { buffers.from("forsen", "lukas", limit = 30) }
        advanceUntilIdle()
        assertEquals(listOf("1", "3"), theirs.getCompleted().map { it.id })
    }

    /**
     * A combined chat of forsen and xqc watched on its own; the channels are joined but not on
     * screen, as in the app.
     */
    private fun watchingCombined(body: TestScope.(shown: () -> List<ChatItem>) -> Unit) = runTest(dispatcher) {
        buffers.open("forsen")
        buffers.open("xqc")
        buffers.setGroups(mapOf("+both" to listOf("forsen", "xqc")))
        val watcher = launch { buffers.messages("+both").collect {} }
        advanceUntilIdle()
        body { buffers.messages("+both").value }
        watcher.cancel()
    }

    private fun at(channel: String, id: String, timestamp: Long) = message(channel, id).copy(timestamp = timestamp)

    private fun held(id: String) = AutoModHold(id, HoldReason.Other, owner = "me")

    private fun decideOldest(buffers: MessageBuffers, channel: String) {
        val oldest = buffers.oldestHeld(channel) ?: return
        buffers.update(channel, oldest.id) { it.copy(autoMod = it.autoMod?.copy(state = AutoModHold.State.Denied)) }
    }

    private fun MessageBuffers.oldestHeld(channel: String): ChatItem? {
        var oldest: ChatItem? = null
        findLast(channel) {
            if (it.awaitsDecision) oldest = it
            false
        }
        return oldest
    }

    @Test
    fun aHeldMessageStaysInACombinedChatAsWell() = watchingCombined { shown ->
        settings.value = Settings(messageLimit = 4)
        buffers.add(at("xqc", "held", 5).copy(autoMod = held("held")))
        repeat(10) {
            buffers.add(at("forsen", "f$it", 10L + it))
            advanceUntilIdle()
        }
        assertEquals("message by message", listOf("held", "f7", "f8", "f9"), shown().map { it.id })
        repeat(10) { buffers.add(at("forsen", "g$it", 30L + it)) }
        advanceUntilIdle()
        assertEquals("all at once", listOf("held", "g7", "g8", "g9"), shown().map { it.id })

        decideOldest(buffers, "xqc")
        advanceUntilIdle()
        assertEquals("decided, it is an old line", listOf("g7", "g8", "g9"), shown().map { it.id }.takeLast(3))
        assertFalse("held" in shown().map { it.id })
    }

    @Test
    fun aChannelsOwnOrderIsKeptInACombinedChat() = watchingCombined { shown ->
        // The user's own line uses the phone's clock, which can be ahead of Twitch's.
        buffers.add(at("forsen", "own", 300))
        buffers.add(at("forsen", "reply", 250))
        buffers.add(at("xqc", "x1", 280))
        advanceUntilIdle()
        assertEquals(
            "forsen's lines stay in the order they were put in",
            listOf("x1", "own", "reply"),
            shown().map { it.id },
        )
    }

    @Test
    fun theRowsOfACombinedChatAlternateOnTheirOwn() = watchingCombined { shown ->
        // Both are their channel's first message, so both are shaded the same.
        buffers.add(at("forsen", "f1", 100))
        buffers.add(at("xqc", "x1", 200))
        advanceUntilIdle()
        assertEquals(listOf(false, true), shown().map { it.alternate })
    }

    @Test
    fun aRowOfACombinedChatKeepsItsShadeWhenTheOldestGo() = watchingCombined { shown ->
        buffers.add(at("forsen", "f1", 100))
        buffers.add(at("xqc", "x1", 200))
        buffers.add(at("forsen", "f2", 300))
        advanceUntilIdle()
        val before = shown().associate { it.id to it.alternate }

        buffers.add(at("xqc", "x2", 400))
        advanceUntilIdle()
        assertEquals("the limit of three pushed f1 out", listOf("x1", "f2", "x2"), shown().map { it.id })
        assertEquals(before["x1"], shown()[0].alternate)
        assertEquals(before["f2"], shown()[1].alternate)
        assertEquals(!shown()[1].alternate, shown()[2].alternate)
    }

    @Test
    fun aCombinedChatIsHeldToTheLimitOfOneChannel() = watchingCombined { shown ->
        listOf(1L, 2L, 3L).forEach { buffers.add(at("forsen", "f$it", it * 10)) }
        listOf(1L, 2L, 3L).forEach { buffers.add(at("xqc", "x$it", it * 10 + 5)) }
        advanceUntilIdle()
        assertEquals(listOf("x2", "f3", "x3"), shown().map { it.id })
    }

    @Test
    fun theSameMessageInTwoChannelsIsOneRow() = watchingCombined { shown ->
        buffers.add(at("forsen", "shared", 100))
        buffers.add(at("xqc", "shared", 100))
        advanceUntilIdle()
        assertEquals(listOf("shared"), shown().map { it.id })
    }

    @Test
    fun aSharedChatMessageIsOneRowAsWrittenInItsOwnChannel() = watchingCombined { shown ->
        // Each channel of the session gets a copy under its own id; only source-id is shared.
        buffers.add(at("forsen", "f-copy", 100).copy(sharedId = "s1"))
        buffers.add(at("xqc", "x-copy", 100).copy(sharedId = "s1", sourceRoomId = "forsen-id"))
        // Written in a partner outside the combined chat: both copies are partner copies.
        buffers.add(at("forsen", "f-other", 200).copy(sharedId = "s2", sourceRoomId = "third"))
        buffers.add(at("xqc", "x-other", 200).copy(sharedId = "s2", sourceRoomId = "third"))
        advanceUntilIdle()
        assertEquals(listOf("f-copy", "x-other"), shown().map { it.id })
    }

    @Test
    fun aCombinedChatFollowsWhenItsChannelsChange() = watchingCombined { shown ->
        buffers.open("moondye7")
        buffers.add(at("xqc", "x1", 100))
        buffers.add(at("moondye7", "m1", 200))
        advanceUntilIdle()
        assertEquals(listOf("x1"), shown().map { it.id })

        buffers.setGroups(mapOf("+both" to listOf("forsen", "moondye7")))
        advanceUntilIdle()
        assertEquals(listOf("m1"), shown().map { it.id })
    }

    @Test
    fun deletedMessagesLeaveACombinedChatAsTheSettingSays() = watchingCombined { shown ->
        settings.value = Settings(messageLimit = 3, deletedMessages = DeletedMessages.Hidden)
        buffers.add(at("forsen", "f1", 100))
        buffers.add(at("xqc", "x1", 200))
        buffers.markDeleted("forsen") { true }
        advanceUntilIdle()
        assertEquals(listOf("x1"), shown().map { it.id })
    }

    @Test
    fun aCombinedChatShowsDeletedMessagesOnlyOfItsModeratedChannels() = watchingCombined { shown ->
        settings.value = Settings(deletedMessages = DeletedMessages.Hidden, showDeletedWhereMod = true)
        moderated.value = setOf("forsen")
        buffers.add(at("forsen", "f1", 100))
        buffers.add(at("xqc", "x1", 200))
        buffers.markDeleted("forsen") { true }
        buffers.markDeleted("xqc") { true }
        advanceUntilIdle()
        assertEquals(listOf("f1"), shown().map { it.id })

        // Appended to what is shown rather than rebuilt, as when the history holds deleted messages.
        buffers.add(at("xqc", "x2", 300).copy(deleted = true))
        buffers.add(at("forsen", "f2", 400).copy(deleted = true))
        advanceUntilIdle()
        assertEquals(listOf("f1", "f2"), shown().map { it.id })

        moderated.value = emptySet()
        buffers.republishAll()
        advanceUntilIdle()
        assertEquals(emptyList<String>(), shown().map { it.id })
    }

    @Test
    fun aCombinedChatOfBusyChannelsInterleavesTheirMessages() = watchingCombined { shown ->
        settings.value = Settings(messageLimit = 6)
        advanceUntilIdle()
        listOf("f1" to 10L, "x1" to 11L, "f2" to 12L).forEach { (id, t) -> buffers.add(at(if (id[0] == 'f') "forsen" else "xqc", id, t)) }
        advanceUntilIdle()
        listOf("x2" to 13L, "f3" to 14L, "x3" to 15L, "x4" to 16L, "f4" to 17L).forEach { (id, t) ->
            buffers.add(at(if (id[0] == 'f') "forsen" else "xqc", id, t))
            advanceUntilIdle()
        }
        assertEquals(listOf("f2", "x2", "f3", "x3", "x4", "f4"), shown().map { it.id })
        assertTrue("rows alternate", shown().zipWithNext().all { (a, b) -> a.alternate != b.alternate })
    }

    /**
     * A combined chat shows the same whether built incrementally (a publish per message) or at
     * once: random messages in three channels, some out of order, some deleted, some Shared Chat
     * copies, some held by AutoMod and decided later.
     */
    @Test
    fun aCombinedChatBuiltBitByBitIsTheSameAsOneBuiltAtOnce() = runTest(dispatcher) {
        val channels = listOf("a", "b", "c")
        val random = kotlin.random.Random(42)
        settings.value = Settings(messageLimit = 8)
        val live = MessageBuffers(this, dispatcher, settings)
        val ops = ArrayList<(MessageBuffers) -> Unit>()
        fun replayed(): List<String> {
            val fresh = MessageBuffers(this, dispatcher, settings)
            channels.forEach { fresh.open(it) }
            fresh.setGroups(mapOf("+all" to channels))
            ops.forEach { it(fresh) }
            val watcher = launch { fresh.messages("+all").collect {} }
            advanceUntilIdle()
            return fresh.messages("+all").value.map { it.id }.also {
                watcher.cancel()
                // Drops the combined chat and its subscription watcher.
                fresh.setGroups(emptyMap())
            }
        }
        channels.forEach { live.open(it) }
        live.setGroups(mapOf("+all" to channels))
        val watcher = launch { live.messages("+all").collect {} }
        advanceUntilIdle()

        var time = 1_000L
        repeat(120) { n ->
            val channel = channels[random.nextInt(channels.size)]
            // Mostly later than everything so far, sometimes slightly earlier.
            time += if (random.nextInt(8) == 0) -random.nextLong(1, 30) else random.nextLong(1, 20)
            val item = at(channel, "m$n", time).let {
                when (random.nextInt(12)) {
                    0 -> it.copy(sharedId = "s${n / 2}")
                    1 -> it.copy(sharedId = "s${n / 2}", sourceRoomId = "partner")
                    2 -> it.copy(autoMod = held("m$n"))
                    else -> it
                }
            }
            val op: (MessageBuffers) -> Unit = when (random.nextInt(15)) {
                0 -> { buffers -> buffers.markDeleted(channel) { it.id == "m${n - 3}" } }
                1 -> { buffers -> decideOldest(buffers, channel) }
                else -> { buffers -> buffers.add(item) }
            }
            ops += op
            op(live)
            advanceUntilIdle()
            assertEquals("after step $n", replayed(), live.messages("+all").value.map { it.id })
        }
        assertTrue("something was shown", live.messages("+all").value.isNotEmpty())
        watcher.cancel()
        live.setGroups(emptyMap())
    }
    @Test
    fun nearbyArrivalsRebuildOnlyTheirChannelsOnce() = watching("a", "b", "c") { shown ->
        val builds = HashMap<String, Int>()
        listOf("a", "b", "c").forEach { channel ->
            val source = object : MessageBody.Source {
                override fun segments(): List<Segment> {
                    builds[channel] = (builds[channel] ?: 0) + 1
                    return listOf(Segment.Text(channel))
                }
                override fun badges() = emptyList<me.lesh.chatter.badges.Badge>()
                override fun worthKeeping() = true
                override fun affectedBy(channelIds: Set<String>) = channel in channelIds
            }
            buffers.add(message(channel, channel).copy(body = MessageBody.from(source)))
        }
        advanceUntilIdle()
        val untouched = shown("c").single()
        buffers.rebuildAfterArrival(setOf("a"))
        advanceTimeBy(50)
        buffers.rebuildAfterArrival(setOf("b"))
        buffers.rebuildAfterArrival(setOf("a"))
        advanceUntilIdle()
        assertEquals(mapOf("a" to 2, "b" to 2, "c" to 1), builds)
        assertTrue(untouched === shown("c").single())
        buffers.rebuildAfterArrival(null)
        advanceUntilIdle()
        assertEquals(mapOf("a" to 3, "b" to 3, "c" to 2), builds)
    }

    private fun own(channel: String, id: String) = message(channel, id).copy(isOwn = true)

    /** Every list [page] shows from now on. The test body runs on the worker's scheduler, so none is missed. */
    private fun TestScope.publicationsOf(page: String): List<List<String>> {
        val seen = mutableListOf<List<String>>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            buffers.messages(page).drop(1).collect { items -> seen += items.map { it.id } }
        }
        return seen
    }

    @Test
    fun anOwnMessageShowsAtOnceAndAnotherChattersWaits() = watching("a") { shown ->
        buffers.add(message("a", "other"))
        runCurrent()
        assertEquals(emptyList<ChatItem>(), shown("a"))
        buffers.add(own("a", "local-1"))
        runCurrent()
        assertEquals(listOf("other", "local-1"), shown("a").map { it.id })
    }

    @Test
    fun ownMessagesSentQuicklyAndTheirConfirmationsStayBundled() = watching("a") { _ ->
        val lists = publicationsOf("a")
        buffers.add(own("a", "local-1"))
        runCurrent()
        advanceTimeBy(20)
        buffers.add(own("a", "local-2"))
        buffers.rename("a", "local-1", "1")
        advanceTimeBy(20)
        buffers.add(own("a", "local-3"))
        buffers.rename("a", "local-2", "2")
        advanceUntilIdle()
        assertEquals(listOf(listOf("local-1"), listOf("1", "2", "local-3")), lists)
    }

    @Test
    fun anOwnMessageLeavesTheRhythmOfTheOthersAlone() = watching("a", "b") { shown ->
        buffers.add(message("a", "1"))
        buffers.add(message("b", "1"))
        advanceTimeBy(60)
        buffers.add(own("a", "local-1"))
        runCurrent()
        assertEquals(emptyList<ChatItem>(), shown("b"))
        buffers.add(message("a", "2"))
        advanceTimeBy(41)
        assertEquals(listOf("1", "local-1", "2"), shown("a").map { it.id })
        assertEquals(listOf("1"), shown("b").map { it.id })
    }

    @Test
    fun theFirstHistoryOfTheOpenChatShowsAtOnceAndLaterOnesWait() = watching("a") { shown ->
        buffers.merge("a", listOf(message("a", "1"), message("a", "2")))
        runCurrent()
        assertEquals(listOf("1", "2"), shown("a").map { it.id })
        advanceUntilIdle()
        buffers.merge("a", listOf(message("a", "3")))
        runCurrent()
        assertEquals(listOf("1", "2"), shown("a").map { it.id })
        advanceUntilIdle()
        assertEquals(listOf("1", "2", "3"), shown("a").map { it.id })
    }

    @Test
    fun aChatOpenedAgainWaitsSoItsListDoesNotChangeEarlyInASwipe() = runTest(dispatcher) {
        buffers.open("a")
        buffers.add(message("a", "1"))
        val watcher = launch { buffers.messages("a").collect {} }
        runCurrent()
        assertEquals(emptyList<ChatItem>(), buffers.messages("a").value)
        advanceUntilIdle()
        assertEquals(listOf("1"), buffers.messages("a").value.map { it.id })
        watcher.cancel()
    }

    @Test
    fun aCombinedChatShowsOwnMessagesAndItsFirstHistoryAtOnce() = watchingCombined { shown ->
        buffers.merge("forsen", listOf(at("forsen", "1", 10)))
        runCurrent()
        assertEquals(listOf("1"), shown().map { it.id })
        advanceUntilIdle()
        buffers.add(at("xqc", "local-1", 20).copy(isOwn = true))
        runCurrent()
        assertEquals(listOf("1", "local-1"), shown().map { it.id })
    }

    @Test
    fun aChannelLeftBeforeItsOwnMessageShowedPublishesNothing() = watching("a") { _ ->
        val lists = publicationsOf("a")
        buffers.add(own("a", "local-1"))
        buffers.close("a")
        advanceUntilIdle()
        assertEquals(emptyList<List<String>>(), lists)
    }

    @Test
    fun recentMessagesArePublishedBeforeOlderBodiesArePrepared() = watching("a", "+all") { shown ->
        settings.value = settings.value.copy(messageLimit = 2_000)
        buffers.setGroups(mapOf("+all" to listOf("a")))
        var builds = 0
        repeat(2_000) { index ->
            buffers.add(
                message("a", "$index").copy(
                    body = MessageBody.lazily(
                        segments = { builds++; listOf(Segment.Text("$index")) },
                        badges = { emptyList() },
                    ),
                ),
            )
        }
        advanceTimeBy(100)
        runCurrent()
        assertEquals(100, builds)
        listOf("a", "+all").forEach { channel ->
            assertEquals((1_900 until 2_000).map { "$it" }, shown(channel).map { it.id })
            assertTrue(shown(channel).all { it.body.isPrepared })
        }
        // A new line can be ingested before the next preparation chunk.
        buffers.open("b")
        buffers.add(message("b", "new"))
        advanceTimeBy(1)
        runCurrent()
        assertTrue("each watched list prepares at most one chunk", builds in 150..200)
        advanceUntilIdle()
        assertEquals(2_000, builds)
        listOf("a", "+all").forEach { channel ->
            assertEquals(2_000, shown(channel).size)
            assertEquals("1999", shown(channel).last().id)
            assertTrue(shown(channel).all { it.body.isPrepared })
        }
    }

    @Test
    fun rebuildingHistoryKeepsDisplayedRowsWhileOlderReplacementsArePrepared() = watching("a") { shown ->
        settings.value = settings.value.copy(messageLimit = 300)
        repeat(300) { index ->
            buffers.add(
                message("a", "$index").copy(
                    body = MessageBody.lazily(
                        segments = { listOf(Segment.Text("$index")) },
                        badges = { emptyList() },
                        worthKeeping = { true },
                    ),
                ),
            )
        }
        advanceUntilIdle()
        val previous = shown("a").associateBy { it.id }
        buffers.rebuildAll()
        advanceTimeBy(100)
        runCurrent()
        assertEquals(previous.keys.toList(), shown("a").map { it.id })
        assertTrue(previous.getValue("0").body === shown("a").first().body)
        assertTrue(shown("a").all { it.body.isPrepared })
        advanceUntilIdle()
        assertTrue(previous.getValue("0").body !== shown("a").first().body)
    }

    @Test
    fun aSharedChatCopyKeepsItsSourceChannelsBadgesNeeded() = runTest(dispatcher) {
        buffers.open("a")
        buffers.open("b")
        buffers.add(message("b", "copy").copy(sourceRoomId = "source"))
        buffers.close("a")
        assertTrue(buffers.usesBadgeChannel("source"))
        buffers.close("b")
        assertTrue(!buffers.usesBadgeChannel("source"))
    }

    @Test
    fun aSearchReadsAwayFromTheWorkerAndBuildsOnlyWhatItFinds() = runTest(dispatcher) {
        val searching = StandardTestDispatcher(testScheduler)
        val buffers = MessageBuffers(scope, dispatcher, MutableStateFlow(Settings(messageLimit = 500)), moderated, searching)
        buffers.open("a")
        val built = mutableSetOf<String>()
        fun lazy(id: String, text: String) = message("a", id, text).copy(
            badgesTag = "moderator/1",
            body = MessageBody.lazily(segments = { built += id; listOf(Segment.Text(text)) }, badges = { emptyList() }),
        )
        repeat(300) { buffers.add(lazy("$it", if (it % 100 == 0) "gg x.com" else "hello")) }
        val hits = buffers.search(listOf("a"), ChatSearch.parse("gg has:link badge:mod"), emptyMap())
        assertEquals(setOf("0", "100", "200"), hits.map { it.item.id }.toSet())
        assertTrue(hits.all { it.item.body.isPrepared })
        assertEquals(setOf("0", "100", "200"), built)
    }

    @Test
    fun aCancelledSearchBuildsNothing() = runTest(dispatcher) {
        val buffers = MessageBuffers(scope, dispatcher, settings, moderated, StandardTestDispatcher(testScheduler))
        buffers.open("a")
        var built = 0
        buffers.add(message("a", "1", "gg").copy(body = MessageBody.lazily(segments = { built++; emptyList() }, badges = { emptyList() })))
        val search = launch { buffers.search(listOf("a"), ChatSearch.parse("gg"), emptyMap()) }
        search.cancel()
        advanceUntilIdle()
        assertEquals(0, built)
    }
}
