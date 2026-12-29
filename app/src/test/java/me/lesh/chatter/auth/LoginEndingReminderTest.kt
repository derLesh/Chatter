package me.lesh.chatter.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginEndingReminderTest {
    private val ending = MutableStateFlow(listOf(login("lesh"), login("other")))
    private val visible = MutableStateFlow(false)
    private var notificationsOn = true
    private val notified = mutableListOf<String>()
    private val kept = mutableListOf<Set<String>>()

    private fun login(name: String, notified: Boolean = false) =
        Account(name, name, "a", refreshToken = null, expiresAt = 1, endingNotified = notified)

    private fun TestScope.watch() {
        val reminder = LoginEndingReminder(
            keep = { kept += it },
            notify = { login -> notificationsOn.also { if (it) notified += login.userId } },
            markNotified = { id -> ending.value = ending.value.map { if (it.userId == id) it.copy(endingNotified = true) else it } },
        )
        backgroundScope.launch { reminder.watch(ending, visible) }
        runCurrent()
    }

    private fun TestScope.pass(millis: Long) {
        advanceTimeBy(millis)
        runCurrent()
    }

    @Test
    fun eachLoginIsNotifiedOfOnceWhileTheAppIsNotOpen() = runTest {
        watch()
        pass(60_000)
        assertEquals(listOf("lesh", "other"), notified)
        visible.value = true
        pass(60_000)
        visible.value = false
        pass(60_000)
        assertEquals(2, notified.size)
    }

    @Test
    fun startingTheAppOrTurningThePhoneNotifiesOfNothing() = runTest {
        watch()
        pass(2_000)
        visible.value = true
        pass(60_000)
        visible.value = false
        pass(1_000)
        visible.value = true
        pass(60_000)
        assertEquals(emptyList<String>(), notified)
    }

    @Test
    fun withNotificationsOffTheReminderIsMadeUpForLater() = runTest {
        notificationsOn = false
        watch()
        pass(60_000)
        assertEquals(emptyList<String>(), notified)
        notificationsOn = true
        visible.value = true
        pass(60_000)
        visible.value = false
        pass(60_000)
        assertEquals(listOf("lesh", "other"), notified)
    }

    /** It would not come back, as the login counts as notified. */
    @Test
    fun aNotificationFromBeforeTheStartStays() = runTest {
        ending.value = listOf(login("lesh", notified = true))
        watch()
        assertEquals(listOf(setOf("lesh")), kept)
    }
}
