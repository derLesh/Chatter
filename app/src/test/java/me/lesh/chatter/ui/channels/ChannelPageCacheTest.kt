package me.lesh.chatter.ui.channels

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.ChannelAbout
import me.lesh.chatter.channels.ChannelSettingsForm
import me.lesh.chatter.channels.SettingsPart
import org.junit.Assert.assertEquals
import org.junit.Test

class ChannelPageCacheTest {
    private val account = MutableStateFlow<String?>("one")

    @Test fun menuAndPageShareRequestsOnlyWithinOneAccount() = runTest {
        val fetched = mutableListOf<String>()
        val cache = ChannelPageCache(this, account, { fetched += it; ChannelAbout() }, { null }) { 0L }
        cache.prepare("+group")
        cache.prepare("room")
        cache.load("room")
        account.value = "two"
        cache.load("room")
        account.value = "one"
        cache.load("room")
        assertEquals(listOf("room", "room"), fetched)

        cache.invalidate("room")
        cache.load("room")
        account.value = "two"
        cache.load("room")
        assertEquals(4, fetched.size)
    }

    @Test fun whatFailedForTheMenuIsAskedAgainForThePage() = runTest {
        var online = false
        val cache = ChannelPageCache(this, account, { if (online) ChannelAbout() else null }, { null }) { 0L }
        cache.prepare("room")
        runCurrent()
        online = true
        assertEquals(ChannelAbout(), cache.load("room").first)
    }

    @Test fun partialFailuresAreRetriedButReadOnlyPagesAreKeptUntilExpiry() = runTest {
        var now = 0L
        var requests = 0
        val cache = ChannelPageCache(this, account, { ChannelAbout() }, {
            if (++requests == 1) ChannelSettingsForm(SettingsPart.Failed, SettingsPart.Failed) else null
        }) { now }
        repeat(3) { cache.load("room") }
        assertEquals(2, requests)
        now += 5 * 60_000L + 1
        cache.load("room")
        assertEquals(3, requests)
    }
}
