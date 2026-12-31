package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.channels.RemovedPage
import me.lesh.chatter.settings.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Messages written between asking for a channel's history and Twitch confirming its JOIN. */
@OptIn(ExperimentalCoroutinesApi::class)
class JoinGapTest : JoinGapSetup() {
    @Test
    fun theChannelOnScreenShowsItsHistoryAtOnceAndTheRestAfterItsJoin() {
        say("c1", "before")
        pass(10_000)
        openApp()
        assertEquals("not later than without a gap to fill", listOf("before"), shown("c1"))
        say("c1", "between")
        pass(200)
        say("c1", "live")
        pass(4_000)

        assertEquals(listOf("before", "between", "live"), shown("c1"))
        val (first, second) = askedFor("c1")
        assertEquals("the first at once", listOf(10_000L, null), listOf(first.at, first.after))
        assertEquals("the second only from the newest message on", 1_000_000_000L - 5_000, second.after)
        assertEquals("no unread line at every start", emptyList<GapFilled>(), gaps)
        pass(300_000)
        assertEquals(2, askedFor("c1").size)
    }

    @Test
    fun otherChannelsAreAskedForOnceAfterTheirJoin() {
        names.forEach { say(it, "before-$it") }
        openApp()
        pass(5_000)
        names.forEach { say(it, "between-$it") }
        assertEquals("nobody asks for them before", emptyList<Asked>(), askedFor("c25"))
        pass(10_000)
        names.forEach { say(it, "live-$it") }
        pass(1_000)

        names.forEach { assertEquals(listOf("before-$it", "between-$it", "live-$it"), shown(it)) }
        assertEquals("only the channel on screen twice", (names + "c1").sorted(), asked.map { it.channel }.sorted())
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aChannelOpenedBeforeItsJoinIsAskedForAtOnceAndAgainAfterIt() {
        say("c25", "before")
        openApp()
        pass(3_000)
        chat.windows.setChannels(this, setOf("c25"))
        scope.runCurrent()
        assertEquals(listOf("before"), shown("c25"))
        say("c25", "between")
        pass(12_000)
        assertEquals(listOf("before", "between"), shown("c25"))
        assertEquals(2, askedFor("c25").size)
    }

    /** The app opens it only after looking up its name and picture. */
    @Test
    fun aChannelJustAddedIsAskedForBeforeItIsOnScreen() {
        openApp()
        pass(20_000)
        lateinit var removed: RemovedPage
        scope.launch { removed = channels.remove("c25")!! }
        pass(1_000)
        confirmed -= "c25"
        asked.clear()
        say("c25", "before")
        scope.launch { channels.putBack(removed) }
        scope.runCurrent()
        assertEquals(listOf(scope.currentTime), askedFor("c25").map { it.at })
        say("c25", "between")
        pass(4_000)
        assertEquals(listOf("before", "between"), shown("c25"))
        assertEquals(2, askedFor("c25").size)
    }

    @Test
    fun aChannelOpenedWhileItsEmotesLoadIsAskedForAtOnce() {
        requests.hold = { it.url.host == "api.betterttv.net" }
        openApp()
        // The channel on screen has the first three seconds to itself.
        pass(4_000)
        val openedAt = scope.currentTime
        chat.windows.setChannels(this, setOf("c25"))
        scope.runCurrent()
        assertEquals(listOf(openedAt), askedFor("c25").map { it.at })
    }

    @Test
    fun aReconnectAsksOncePerChannelTwiceOnScreenAndMissesNothing() {
        openApp()
        pass(15_000)
        names.forEach { say(it, "live-$it") }
        pass(1_000)
        asked.clear()
        reconnect { names.forEach { say(it, "offline-$it") } }
        scope.runCurrent()
        assertEquals("on screen without waiting for the JOIN", listOf("live-c1", "offline-c1"), shown("c1"))
        pass(2_000)
        assertEquals("the pill does not wait for channels nobody sees", null, chat.connectionStatus.value)
        names.forEach { say(it, "between-$it") }
        pass(12_000)

        names.forEach { assertEquals(listOf("live-$it", "offline-$it", "between-$it"), shown(it)) }
        assertEquals((names + "c1").sorted(), asked.map { it.channel }.sorted())
        assertTrue(asked.all { it.after != null })
        assertEquals("the unread line stands above what was missed", names.toSet(), gaps.map { it.channel }.toSet())
    }

    /** Twitch is slow, or the JOINs of the last connection still use up the limit. */
    @Test
    fun aSlowJoinAfterAReconnectDoesNotHoldUpTheChannelOnScreen() {
        openApp()
        pass(15_000)
        say("c1", "live")
        asked.clear()
        confirming = false
        reconnect { say("c1", "offline") }
        pass(2_000)
        assertEquals(listOf("live", "offline"), shown("c1"))
        assertEquals(null, chat.connectionStatus.value)
        say("c1", "between")
        confirming = true
        pass(4_000)
        assertEquals(listOf("live", "offline", "between"), shown("c1"))
        assertEquals(2, askedFor("c1").size)
    }

    @Test
    fun aRefusedSecondRequestLeavesTheChatAsItIs() {
        say("c1", "before")
        openApp()
        say("c1", "between")
        serviceStatus = 429
        pass(200)
        say("c1", "live")
        pass(300_000)
        assertEquals(listOf("before", "live"), shown("c1"))
        assertEquals(emptyList<String>(), noticesIn("c1"))
        assertEquals("asked again without being told to", 2, askedFor("c1").size)
    }

    @Test
    fun aRefusedFirstRequestIsFollowedByNoSecondUntilTheNextConnection() {
        serviceStatus = 429
        runBlocking { auth.addToken("token").getOrThrow() }
        connection.setNetwork(1, validated = true)
        connection.connect("me", "token")
        chat.resync()
        welcome()
        pass(300_000)
        assertTrue("${askedFor("c1").size}", askedFor("c1").size <= 2)
        names.drop(1).forEach { assertEquals(1, askedFor(it).size) }
        asked.clear()
        serviceStatus = 200
        reconnect { say("c7", "offline") }
        pass(15_000)
        assertEquals((names + "c1").sorted(), asked.map { it.channel }.sorted())
        assertEquals(listOf("offline"), shown("c7"))
    }

    @Test
    fun aServiceThatIsBackAfterADropFillsTheGapWithoutANewConnection() {
        openApp()
        pass(15_000)
        names.forEach { say(it, "before-$it") }
        pass(1_000)
        serviceStatus = 500
        reconnect { names.forEach { say(it, "offline-$it") } }
        pass(2_000)
        say("c1", "live-c1")
        pass(30_000)
        assertTrue("tried several times", askedFor("c1").count { it.status == 500 } >= 3)
        assertEquals(listOf("before-c1", "maybe missing", "live-c1"), rowsIn("c1").map { it.text })
        serviceStatus = 200
        pass(130_000)
        assertEquals(listOf("before-c1", "offline-c1", "live-c1"), rowsIn("c1").map { it.text })
        names.drop(1).forEach { assertEquals(listOf("before-$it", "offline-$it"), shown(it)) }
        assertEquals("the unread line stands above what was missed", names.toSet(), gaps.map { it.channel }.toSet())
        asked.clear()
        keepAlive(minutes = 10)
        assertEquals(emptyList<Asked>(), asked)
    }

    @Test
    fun aServiceThatIsBackAfterTheStartBringsTheHistoryWithoutANewConnection() {
        val failures = mutableListOf<String>()
        scope.launch { chat.historyFailed.collect(failures::add) }
        names.forEach { say(it, "before-$it") }
        serviceStatus = 500
        openApp()
        say("c1", "live-c1")
        pass(20_000)
        assertEquals(emptyList<String>(), shown("c2"))
        serviceStatus = 200
        pass(150_000)
        assertEquals(listOf("before-c1", "live-c1"), shown("c1"))
        names.drop(1).forEach { assertEquals(listOf("before-$it"), shown(it)) }
        assertEquals("told once, not for each try", 1, failures.count { it == "c2" })
        asked.clear()
        keepAlive(minutes = 10)
        assertEquals(emptyList<Asked>(), asked)
    }

    @Test
    fun aServiceThatStaysDownIsGivenUpUntilTheNextConnection() {
        serviceStatus = 500
        openApp()
        keepAlive(minutes = 12)
        names.drop(1).forEach { assertEquals("the first and four more", 5, askedFor(it).size) }
        asked.clear()
        keepAlive(minutes = 30)
        assertEquals(emptyList<Asked>(), asked)

        reconnect { say("c2", "offline") }
        pass(25_000)
        assertTrue("a new connection starts over", askedFor("c2").size >= 2)
        serviceStatus = 200
        pass(130_000)
        assertEquals(listOf("offline"), shown("c2"))
    }

    @Test
    fun timeWithoutANetworkUsesUpNoTries() {
        names.forEach { say(it, "before-$it") }
        serviceStatus = 500
        runBlocking { auth.addToken("token").getOrThrow() }
        connection.setNetwork(null, validated = false)
        connection.connect("me", "token")
        chat.resync()
        pass(900_000)
        names.forEach { assertTrue("only the first try", askedFor(it).size <= 1) }
        asked.clear()
        connection.setNetwork(1, validated = true)
        pass(300)
        welcome()
        pass(35_000)
        assertTrue("${askedFor("c1").size} tries", askedFor("c1").size >= 3)
        serviceStatus = 200
        pass(130_000)
        names.forEach { assertEquals(listOf("before-$it"), shown(it)) }
    }

    @Test
    fun aLogoutOrARemovedChannelEndsTheTries() {
        serviceStatus = 500
        openApp()
        pass(15_000)
        scope.launch { channels.remove("c2") }
        pass(1_000)
        asked.clear()
        keepAlive(minutes = 3)
        assertEquals(emptyList<Asked>(), askedFor("c2"))
        assertTrue(askedFor("c3").isNotEmpty())
        connection.disconnect()
        chat.reset()
        pass(1_000)
        asked.clear()
        pass(900_000)
        assertEquals(emptyList<Asked>(), asked)
    }

    @Test
    fun aMentionFoundLateIsReportedOnceWithItsOwnTime() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        openApp()
        pass(15_000)
        say("c2", "before")
        pass(1_000)
        serviceStatus = 500
        reconnect { say("c2", "missed", "ping") }
        val writtenAt = said.single { "id=missed;" in it.line }.at
        pass(30_000)
        assertEquals(emptyList<String>(), mentions)
        serviceStatus = 200
        pass(130_000)
        assertEquals(listOf("missed"), mentions)
        assertEquals(listOf("missed"), notified)
        assertEquals(writtenAt, inboxChanges.filterIsInstance<MentionEvent>().single().item.timestamp)
        assertEquals(mapOf("c2" to 1), chat.unreadMentions.value)
        reconnect()
        pass(30_000)
        assertEquals(listOf("missed"), mentions)
    }

    @Test
    fun afterAnAccountSwitchTheMissedMentionsAreTheNewAccounts() {
        openApp()
        pass(15_000)
        say("c2", "before")
        pass(1_000)
        serviceStatus = 500
        reconnect {
            say("c2", "for-me", "@me")
            say("c2", "for-second", "@second")
        }
        pass(10_000)
        runBlocking { auth.addToken(SECOND_TOKEN).getOrThrow() }
        assertEquals("10", auth.account?.userId)
        connection.connect("second", SECOND_TOKEN)
        confirmed.clear()
        chat.resync()
        pass(300)
        welcome()
        pass(2_000)
        serviceStatus = 200
        pass(130_000)
        assertEquals(listOf("before", "for-me", "for-second"), shown("c2"))
        assertEquals(listOf("for-second" to "10"), inboxChanges.filterIsInstance<MentionEvent>().map { it.item.id to it.owner })
        assertEquals(listOf("for-second"), notified)
    }

    /** The history service gets some messages only seconds after they were written. */
    @Test
    fun whatTheServiceGetsLateIsNotMissingAfterTheJoin() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        names.forEach { say(it, "before-$it") }
        openApp()
        receivedAfterMs = { 2_400 }
        names.forEach { say(it, "late-$it") }
        receivedAfterMs = { 100 }
        pass(200)
        say("c1", "live")
        pass(20_000)
        assertEquals(listOf("before-c1", "late-c1", "live"), shown("c1"))
        names.take(20).drop(1).forEach { assertEquals(listOf("before-$it", "late-$it"), shown(it)) }

        asked.clear()
        reconnect {
            names.forEach { say(it, "offline-$it") }
        }
        receivedAfterMs = { 2_400 }
        names.forEach { say(it, "just-before-$it", "ping") }
        receivedAfterMs = { 100 }
        pass(200)
        say("c2", "live-c2")
        pass(20_000)
        assertEquals(listOf("before-c1", "late-c1", "live", "offline-c1", "just-before-c1"), shown("c1"))
        assertEquals(listOf("before-c2", "late-c2", "offline-c2", "just-before-c2", "live-c2"), shown("c2"))
        names.drop(2).forEach { assertEquals(listOf("before-$it", "late-$it", "offline-$it", "just-before-$it"), shown(it)) }
        assertEquals("each mention once", names.map { "just-before-$it" }.sorted(), mentions.sorted())
        assertEquals("the one on screen does not notify", names.drop(1).map { "just-before-$it" }.sorted(), notified.sorted())
        assertEquals(names.drop(1).associateWith { 1 }, chat.unreadMentions.value)
        assertEquals("no more requests than ever", (names + "c1").sorted(), asked.map { it.channel }.sorted())
        assertEquals(emptyList<String>(), noticesIn("c1") + noticesIn("c2"))
    }

    /** Twitch's own PING keeps the connection from counting as dead. */
    private fun keepAlive(minutes: Int) = repeat(minutes) {
        sockets.opened.last().receive("PING :tmi.twitch.tv\r\n")
        pass(60_000)
    }

    @Test
    fun aConnectionLostBeforeTheJoinKeepsTheGapOpen() {
        say("c1", "before")
        confirming = false
        openApp()
        say("c1", "between")
        pass(500)
        reconnect { say("c1", "offline") }
        confirming = true
        pass(3_000)
        say("c1", "live")
        pass(1_000)
        assertEquals(listOf("before", "between", "offline", "live"), shown("c1"))
    }

    /** Its answer knows nothing of what was written after it was asked for, so it must not close the new gap. */
    @Test
    fun anAnswerFromBeforeADropDoesNotCloseTheNewGap() {
        say("c1", "before")
        openApp()
        say("c1", "between")
        pass(200)
        requests.hold = { true }
        pass(800)
        val asked = phoneTime()
        say("c1", "live")
        connection.setNetwork(null, validated = false)
        confirmed.clear()
        say("c1", "offline")
        lookedUpAt = asked
        requests.hold = { false }
        requests.answer()
        pass(5_000)
        lookedUpAt = Long.MAX_VALUE
        connection.setNetwork(2, validated = true)
        pass(300)
        welcome()
        pass(3_000)
        assertEquals(listOf("before", "between", "live", "offline"), shown("c1"))
    }

    /** With a second network, the phone moves over while the first JOINs are under way. */
    @Test
    fun aNetworkSwitchWhileJoiningMissesNothing() {
        names.forEach { say(it, "before-$it") }
        openApp()
        pass(400)
        names.forEach { say(it, "between-$it") }
        connection.setNetwork(2, validated = true)
        confirmed.clear()
        pass(1_000)
        welcome()
        names.forEach { say(it, "switched-$it") }
        pass(35_000)
        names.forEach { assertEquals(it, listOf("before-$it", "between-$it", "switched-$it"), shown(it)) }
        assertTrue("${asked.size} requests", asked.size <= 2 * names.size + 1)
        assertTrue(names.drop(20).all { askedFor(it).size == 1 })
    }

    @Test
    fun aChannelRemovedWhileJoiningIsNotAskedFor() {
        openApp()
        pass(1_000)
        scope.launch { channels.remove("c25") }
        pass(30_000)
        assertEquals(emptyList<Asked>(), askedFor("c25"))
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aChannelOnScreenRemovedBeforeItsJoinIsNotAskedForAgain() {
        neverConfirmed += "c1"
        openApp()
        pass(200)
        scope.launch { channels.remove("c1") }
        pass(30_000)
        assertEquals(1, askedFor("c1").size)
    }

    /** Banned, suspended or renamed. */
    @Test
    fun aChannelThatIsNeverJoinedIsAskedForOnceAfterTheTimeAllJoinsTake() {
        neverConfirmed += listOf("c1", "c2")
        listOf("c1", "c2").forEach { say(it, "before-$it") }
        openApp()
        pass(30_000)
        assertEquals(emptyList<Asked>(), askedFor("c2"))
        pass(270_000)
        assertEquals(listOf("before-c2"), shown("c2"))
        assertEquals(listOf(1, 1), listOf(askedFor("c1").size, askedFor("c2").size))
        assertEquals(emptySet<String>(), chat.historyLoading.value)

        reconnect { say("c2", "offline-c2") }
        pass(300_000)
        assertEquals(listOf("before-c2", "offline-c2"), shown("c2"))
        assertEquals("once per connection", listOf(2, 2), listOf(askedFor("c1").size, askedFor("c2").size))
        assertEquals("the pill does not stay", null, chat.connectionStatus.value)
    }

    /** As where a network lets everything through but Twitch chat. */
    @Test
    fun withoutAConnectionToTwitchTheHistoryShowsAnyway() {
        names.forEach { say(it, "before-$it") }
        runBlocking { auth.addToken("token").getOrThrow() }
        chat.resync()
        pass(60_000)
        names.forEach { assertEquals(listOf("before-$it"), shown(it)) }
        assertEquals(names.sorted(), asked.map { it.channel }.sorted())
    }

    @Test
    fun aConnectionThatKeepsDroppingDoesNotKeepLateChannelsWaiting() {
        openApp()
        pass(15_000)
        asked.clear()
        reconnect { say("c25", "offline") }
        pass(3_000)
        assertEquals(emptyList<String>(), shown("c25"))
        reconnect()
        scope.runCurrent()
        assertEquals(listOf("offline"), shown("c25"))
        assertEquals(1, askedFor("c25").size)
    }

    @Test
    fun withRecentMessagesOffNothingIsAskedFor() {
        settings.value = Settings(loadHistory = false)
        openApp()
        pass(15_000)
        reconnect()
        pass(15_000)
        assertEquals(emptyList<Asked>(), asked)
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun switchedOffWhileJoiningNothingMoreIsAskedFor() {
        openApp()
        settings.value = Settings(loadHistory = false)
        pass(30_000)
        assertEquals(listOf("c1"), asked.map { it.channel })
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aLogoutWhileJoiningEndsAllOfIt() {
        openApp()
        pass(1_000)
        asked.clear()
        connection.disconnect()
        chat.reset()
        pass(60_000)
        assertEquals(emptyList<Asked>(), asked)
        assertEquals(emptySet<String>(), chat.historyLoading.value)
    }

    @Test
    fun aMentionInTheGapIsReportedOnceAndAnOldOneNever() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        listOf("c1", "c2", "c25").forEach { say(it, "old-$it", "ping") }
        pass(60_000)
        openApp()
        say("c1", "between-c1", "ping")
        pass(1_000)
        // Tells how far the phone's clock is off.
        say("c2", "live-c2", "ping")
        pass(4_000)
        say("c25", "between-c25", "ping")
        pass(20_000)
        assertEquals(listOf("between-c1", "between-c25", "live-c2"), mentions.sorted())
        assertEquals("the open channel does not notify", listOf("between-c25", "live-c2"), notified.sorted())
        assertEquals(mapOf("c2" to 1, "c25" to 1), chat.unreadMentions.value)

        reconnect()
        pass(20_000)
        assertEquals("a reconnect reports none again", 3, mentions.size)
    }

    @Test
    fun whatWasWrittenWithoutANetworkIsUnreadLikeWhatCameLive() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        names.forEach { say(it, "old-$it") }
        openApp()
        pass(20_000)
        noticesIn("c1")
        assertEquals("history from before the start is not new", emptyMap<String, Int>(), chat.unreadMessages.value)
        say("c3", "live")
        pass(1_000)

        reconnect {
            say("c1", "watched")
            say("c2", "missed")
            say("c2", "mention", "ping")
            transmit("c2", "@id=own;tmi-sent-ts=${phoneTime()};user-id=9 :me!me@me PRIVMSG #c2 :hi")
            say("c3", "missed-too")
            say("c4", "deleted")
            delete("c4", "deleted")
        }
        pass(20_000)
        noticesIn("c1")
        assertEquals(mapOf("c2" to 2, "c3" to 2), chat.unreadMessages.value)
        assertEquals(setOf("c2", "c3"), chat.channelsWithNews.value)
        assertEquals(listOf("mention"), mentions)

        reconnect()
        pass(20_000)
        noticesIn("c1")
        assertEquals("another reconnect counts none again", mapOf("c2" to 2, "c3" to 2), chat.unreadMessages.value)
    }

    @Test
    fun mentionsFromBeforeAChannelWasRemovedAreNotReportedAgain() {
        settings.value = Settings(mentionKeywords = listOf("ping"))
        openApp()
        pass(15_000)
        say("c2", "live")
        say("c2", "mention", "ping")
        lateinit var removed: RemovedPage
        scope.launch { removed = channels.remove("c2")!! }
        pass(1_000)
        connection.setNetwork(null, validated = false)
        confirmed.clear()
        requests.hold = { true }
        scope.launch { channels.putBack(removed) }
        pass(1_000)
        connection.setNetwork(2, validated = true)
        pass(300)
        welcome()
        requests.hold = { false }
        requests.answer()
        pass(20_000)
        assertEquals(listOf("live", "mention"), shown("c2"))
        assertEquals(listOf("mention"), mentions)
    }

    @Test
    fun aMessageDeletedInTheGapStaysDeleted() {
        say("c1", "before")
        openApp()
        say("c1", "between")
        delete("c1", "before")
        delete("c1", "between")
        pass(4_000)
        assertEquals(mapOf("before" to true, "between" to true), items("c1").associate { it.id to it.deleted })
    }
}
