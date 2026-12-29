package me.lesh.chatter.auth

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LoginTimesTest {
    private val now = 1_800_000_000_000L

    private fun renewing(expiresAt: Long = now + 4 * HOUR, renewedAt: Long = now) =
        Account("lesh", "1", "a", refreshToken = "r", expiresAt = expiresAt, renewedAt = renewedAt)

    private fun ending(expiresAt: Long) = Account("lesh", "1", "a", refreshToken = null, expiresAt = expiresAt)

    @Test
    fun theActiveLoginIsRenewedShortlyBeforeItsAccessTokenEnds() {
        assertEquals(now + 4 * HOUR - 30 * MINUTE, LoginTimes.nextCheck(renewing(), active = true, connected = true, now = now))
        assertEquals("a bad network gets longer to recover", now + 4 * HOUR - 10 * MINUTE, LoginTimes.nextCheck(renewing(), active = true, connected = false, now = now))
    }

    /** Unused, the refresh token of an app without a secret ends after 30 days. */
    @Test
    fun aLoginNotInUseIsRenewedOnceAWeek() {
        val expired = renewing(expiresAt = now - DAY)
        assertEquals(now + 7 * DAY, LoginTimes.nextCheck(expired, active = false, connected = true, now = now))
        assertEquals(null, LoginTimes.nextCheck(expired, active = false, connected = false, now = now))
        assertTrue("one from an older version at once", LoginTimes.nextCheck(renewing(renewedAt = 0), active = false, connected = true, now = now)!! < now)
    }

    @Test
    fun aShortLivedTokenIsNotRenewedOverAndOver() {
        assertEquals(now + 5 * MINUTE, LoginTimes.nextCheck(renewing(expiresAt = now + 10 * MINUTE), active = true, connected = true, now = now))
        assertEquals(now + MINUTE, LoginTimes.nextCheck(renewing(expiresAt = now), active = true, connected = true, now = now))
    }

    /** Set ahead when it was renewed and back since, the phone's clock would make a login look fresh for days. */
    @Test
    fun aLoginRenewedInTheFutureIsLookedAtAtOnce() {
        val fromTomorrow = renewing(expiresAt = now + DAY + 4 * HOUR, renewedAt = now + DAY)
        assertEquals(now, LoginTimes.nextCheck(fromTomorrow, active = true, connected = false, now = now))
        assertEquals(now, LoginTimes.nextCheck(fromTomorrow, active = false, connected = true, now = now))
        assertEquals(null, LoginTimes.nextCheck(fromTomorrow, active = false, connected = false, now = now))
    }

    @Test
    fun aLoginThatCannotBeRenewedIsAskedAboutWhenItShouldBeOver() {
        assertEquals(now + DAY, LoginTimes.nextCheck(ending(now + DAY), active = false, connected = true, now = now))
        assertEquals(null, LoginTimes.nextCheck(ending(now + DAY), active = false, connected = false, now = now))
        assertEquals("never ends", null, LoginTimes.nextCheck(ending(Long.MAX_VALUE), active = true, connected = true, now = now))
    }

    @Test
    fun theReminderComesAWeekAhead() {
        assertFalse(LoginTimes.endsSoon(ending(now + 7 * DAY + 1), now))
        assertTrue(LoginTimes.endsSoon(ending(now + 7 * DAY), now))
        assertTrue(LoginTimes.endsSoon(ending(now + 1), now))
        assertFalse("over, which another message says", LoginTimes.endsSoon(ending(now), now))
        assertFalse(LoginTimes.endsSoon(ending(Long.MAX_VALUE), now))
        assertFalse("renews itself", LoginTimes.endsSoon(renewing(), now))
    }

    @Test
    fun aLoginComesUpForTheReminderWhileTheAppRuns() = runTest {
        val soon = ending(now + 8 * DAY)
        val accounts = MutableStateFlow(listOf(renewing(), soon))
        val seen = mutableListOf<List<Account>>()
        backgroundScope.launch { LoginTimes.endingSoon(accounts) { now + testScheduler.currentTime }.toList(seen) }

        advanceTimeBy(DAY - HOUR)
        assertEquals(listOf(emptyList<Account>()), seen)
        advanceTimeBy(2 * HOUR)
        assertEquals(listOf(soon), seen.last())

        accounts.value = listOf(renewing())
        runCurrent()
        assertEquals(emptyList<Account>(), seen.last())
        assertEquals(3, seen.size)
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
