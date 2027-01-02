package me.lesh.chatter.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.chat.JoinGapSetup
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.chat.EmptyChatReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What an empty chat says with the real connection and loading behind it. */
@OptIn(ExperimentalCoroutinesApi::class)
class EmptyChatReasonsTest : JoinGapSetup() {
    private val both = ChannelGroup("a1b2c3d4", "Both", listOf("c1", "c2"))
    private val groups = MutableStateFlow(mapOf(both.key to both))
    private val reasons = EmptyChatReasons(
        chat.connectionStatus,
        chat.confirmedJoins,
        chat.historyLoading,
        chat.historyAnswered,
        settings,
        groups,
    )

    @Test
    fun aChatWithNothingToLoadSaysSoOnceItIsJoined() {
        confirming = false
        openApp()
        pass(1_000)
        assertEquals("the history is there already", emptySet<String>(), chat.historyLoading.value.intersect(setOf("c1")))
        assertNull(reasons.now("c1"))
        confirming = true
        pass(100)
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c1"))
        pass(20_000)
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c25"))
    }

    @Test
    fun nothingIsSaidWhileTheHistoryIsOnItsWay() {
        requests.hold = { it.url.host == "recent-messages.robotty.de" }
        openApp()
        pass(5_000)
        assertNull(reasons.now("c1"))
        requests.hold = { false }
        requests.answer()
        scope.runCurrent()
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c1"))
    }

    @Test
    fun aFailureIsSaidUntilATryWorks() {
        serviceStatus = 503
        openApp()
        pass(3_000)
        assertEquals(EmptyChatReason.LoadingFailed, reasons.now("c1"))
        serviceStatus = 200
        pass(60_000)
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c1"))
    }

    @Test
    fun withLoadingOffTheChatSaysThatAndNotThatItFailed() {
        serviceStatus = 503
        openApp()
        pass(3_000)
        settings.value = Settings(loadHistory = false)
        assertEquals(EmptyChatReason.LoadingOff, reasons.now("c1"))
    }

    /** Switching it on loads nothing until the next connect, so until then nothing is known. */
    @Test
    fun switchedOnLaterTheChatSaysNothingBeforeItAsked() {
        settings.value = Settings(loadHistory = false)
        openApp()
        pass(3_000)
        assertEquals(EmptyChatReason.LoadingOff, reasons.now("c1"))
        settings.value = Settings()
        assertNull(reasons.now("c1"))
        reconnect()
        pass(5_000)
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c1"))
    }

    @Test
    fun aReconnectIsLeftToThePillAndWhatItMissedCountsToo() {
        openApp()
        pass(15_000)
        serviceStatus = 503
        val whileAway = mutableListOf<EmptyChatReason?>()
        reconnect { whileAway += reasons.now("c1") }
        assertEquals(listOf(null), whileAway)
        pass(5_000)
        assertEquals("something may be missing", EmptyChatReason.LoadingFailed, reasons.now("c1"))
        serviceStatus = 200
        pass(60_000)
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c1"))
    }

    @Test
    fun withoutANetworkNothingIsSaid() {
        openApp()
        pass(15_000)
        connection.setNetwork(null, validated = false)
        pass(10_000)
        assertNull(reasons.now("c1"))
    }

    /** That is what [me.lesh.chatter.chat.ChatNotices.chatNotOpened] is for. */
    @Test
    fun aChannelTwitchNeverOpensIsNoEmptyChat() {
        neverConfirmed += "c1"
        openApp()
        pass(15_000)
        assertNull(reasons.now("c1"))
    }

    @Test
    fun messagesThatAreHiddenAreNotToShow() {
        settings.value = Settings(muteKeywords = listOf("spam"))
        say("c1", "spam")
        openApp()
        pass(5_000)
        assertEquals(emptyList<String>(), shown("c1"))
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now("c1"))
    }

    @Test
    fun aCombinedChatSpeaksForAllItsChannels() {
        neverConfirmed += "c2"
        openApp()
        pass(15_000)
        assertNull("c2 is not joined", reasons.now(both.key))
        neverConfirmed -= "c2"
        pass(15_000)
        assertEquals(EmptyChatReason.NothingToLoad, reasons.now(both.key))
        groups.value = emptyMap()
        assertNull(reasons.now(both.key))
    }

    @Test
    fun aRemovedChannelLeavesNothingBehind() {
        openApp()
        pass(15_000)
        scope.launch { channels.remove("c25") }
        pass(1_000)
        assertEquals(names.toSet() - "c25", chat.historyAnswered.value.keys)
    }
}
