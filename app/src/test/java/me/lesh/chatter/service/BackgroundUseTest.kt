package me.lesh.chatter.service

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.LiveAlertChoices
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BackgroundUseTest {
    private val alertOn = LiveAlertChoices(on = setOf("lirik"))

    private fun loggedIn(scopes: Set<String>? = null, userId: String = "1") =
        AuthState.LoggedIn(Account("viewer", userId, "token", refreshToken = "refresh", expiresAt = 0, scopes = scopes))

    private fun use(
        auth: AuthState = loggedIn(),
        list: List<String> = emptyList(),
        choices: LiveAlertChoices = LiveAlertChoices(),
        liveNotifications: Boolean = true,
        guestsCount: Boolean = false,
    ) = BackgroundUse.of(auth, list, choices, liveNotifications, guestsCount)

    @Test
    fun anAlertForAFollowedChannelIsEnoughWithoutAnyChannelInTheList() {
        assertEquals(BackgroundUse.LiveChecks, use(choices = alertOn))
        assertEquals(BackgroundUse.LiveChecks, use(loggedIn(scopes = setOf("user:read:follows")), choices = alertOn))
        assertEquals("the login is read a moment later", BackgroundUse.LiveChecks, use(AuthState.Loading, choices = alertOn))
    }

    @Test
    fun withoutChannelsAndAlertsNothingRuns() {
        assertNull(use())
        assertNull("only turned off, for a channel since removed", use(choices = LiveAlertChoices(off = setOf("forsen"))))
        assertNull("live notifications are off as a whole", use(choices = alertOn, liveNotifications = false))
        assertNull("the login may not read what it follows", use(loggedIn(scopes = setOf("chat:read")), choices = alertOn))
    }

    @Test
    fun channelsInTheListKeepTheChatWhateverTheAlerts() {
        val list = listOf("forsen")
        assertEquals(BackgroundUse.Chat, use(list = list))
        assertEquals(BackgroundUse.Chat, use(list = list, choices = alertOn, liveNotifications = false))
        assertEquals("the login is read a moment later", BackgroundUse.Chat, use(AuthState.Loading, list))
    }

    @Test
    fun nothingRunsForAGuestOrAfterTheLogout() {
        for (list in listOf(emptyList(), listOf("forsen"))) {
            assertNull(use(AuthState.LoggedOut, list, alertOn))
            assertNull(use(AuthState.Guest, list, alertOn))
        }
        assertEquals("a profiling build", BackgroundUse.Chat, use(AuthState.Guest, listOf("forsen"), guestsCount = true))
        assertNull("nobody follows anything", use(AuthState.Guest, choices = alertOn, guestsCount = true))
    }

    @Test
    fun followsWhatTheUserChanges() = runTest {
        val twitch = FakeTwitchLogin()
        val store = MemoryStore()
        suspend fun store(change: MutablePreferences.() -> Unit) {
            store.edit { it.change() }
            runCurrent()
        }
        store { this[ALERTS_ON] = "lirik" }
        val channels = ChannelRepository(store, twitch.helix, backgroundScope)
        val settings = SettingsRepository(MemoryStore(), backgroundScope)
        val auth = MutableStateFlow<AuthState>(loggedIn())
        val seen = mutableListOf<BackgroundUse?>()
        backgroundScope.launch { BackgroundUse.follow(auth, channels, settings.liveNotifications).collect { seen += it } }
        runCurrent()
        assertEquals("the empty state before the stores are read is no answer", listOf(BackgroundUse.LiveChecks), seen)

        store { this[CHANNELS] = "forsen" }
        store { this[CHANNELS] = "" }
        assertEquals(listOf(BackgroundUse.LiveChecks, BackgroundUse.Chat, BackgroundUse.LiveChecks), seen)

        seen.clear()
        auth.value = loggedIn(userId = "2")
        runCurrent()
        assertEquals("another account changes nothing", emptyList<BackgroundUse?>(), seen)

        settings.setLiveNotifications(false)
        runCurrent()
        settings.setLiveNotifications(true)
        runCurrent()
        channels.setLiveAlert("lirik", enabled = false)
        runCurrent()
        assertEquals(listOf(null, BackgroundUse.LiveChecks, null), seen)
    }

    private companion object {
        val CHANNELS = stringPreferencesKey("channels")
        val ALERTS_ON = stringPreferencesKey("live_alerts_on")
    }
}
