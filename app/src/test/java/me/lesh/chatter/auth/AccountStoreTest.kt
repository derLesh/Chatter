package me.lesh.chatter.auth

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AccountStoreTest {
    private val lesh = StoredAccount(
        login = "lesh",
        userId = "1",
        token = "encrypted-token",
        refreshToken = "encrypted-refresh",
        expiresAt = 1_700_000_000_000,
        displayName = "Lesh",
        avatarUrl = "https://example.invalid/lesh.png",
        createdAt = "2016-03-01T12:00:00Z",
        broadcasterType = "affiliate",
        following = 42,
    )
    private val bot = StoredAccount(login = "leshbot", userId = "2", token = "another-token")

    @Test
    fun everyFieldSurvivesTheRoundTrip() {
        assertEquals(listOf(lesh, bot), AccountStore.decode(AccountStore.encode(listOf(lesh, bot))))
    }

    @Test
    fun anEmptyStoreReadsAsNoAccounts() {
        assertTrue(AccountStore.decode(null).isEmpty())
        assertTrue(AccountStore.decode("").isEmpty())
    }

    /** A broken value must not crash the app; it reads as logged out. */
    @Test
    fun junkReadsAsNoAccounts() {
        assertTrue(AccountStore.decode("[{\"login\":\"lesh\"").isEmpty())
        assertTrue(AccountStore.decode("not json at all").isEmpty())
    }

    /** A field added by a later version must not make the list unreadable. */
    @Test
    fun anUnknownFieldIsIgnored() {
        val text = """[{"login":"lesh","userId":"1","token":"t","favouriteColor":"green"}]"""
        assertEquals(listOf(StoredAccount(login = "lesh", userId = "1", token = "t")), AccountStore.decode(text))
    }

    @Test
    fun theStoredAccountStaysActive() {
        assertEquals("2", AccountStore.activeIn(listOf("1", "2"), "2"))
    }

    /** Whatever happened to the active account, another one takes over. */
    @Test
    fun aMissingActiveAccountFallsBackToTheFirst() {
        assertEquals("1", AccountStore.activeIn(listOf("1", "2"), "99"))
        assertEquals("1", AccountStore.activeIn(listOf("1", "2"), null))
    }

    @Test
    fun noAccountsMeansNoActiveOne() {
        assertNull(AccountStore.activeIn(emptyList(), "1"))
    }

    @Test
    fun tokensToRevokeSurviveTheRoundTrip() {
        val queued = listOf("a", "b")
        assertEquals(queued, AccountStore.decodeQueue(AccountStore.encodeQueue(queued)))
    }

    /** Logging the same account out twice before Twitch answered queues its tokens once. */
    @Test
    fun aTokenIsQueuedOnce() {
        assertEquals(listOf("a"), AccountStore.decodeQueue(AccountStore.encodeQueue(listOf("a", "a"))))
    }

    @Test
    fun junkQueuesNothing() {
        assertEquals(emptyList<String>(), AccountStore.decodeQueue(null))
        assertEquals(emptyList<String>(), AccountStore.decodeQueue("{not a list"))
    }

    @Test
    fun aKeystoreThatAnswersLateStillLetsTheAccountIn() {
        var tries = 0
        val waits = mutableListOf<Int>()
        val read = runBlocking {
            AccountStore.readAll(listOf(lesh, bot), wait = { waits += it }) { entry ->
                if (entry == lesh && ++tries < 3) Opened.Unavailable else Opened.Readable(entry.login)
            }
        }
        assertEquals("in the order they were stored", listOf("lesh", "leshbot"), read.readable)
        assertTrue(read.unreadable.isEmpty())
        assertEquals(listOf(1, 2), waits)
    }

    @Test
    fun anAccountTheKeystoreNeverAnswersForIsSetAsideNotForgotten() {
        val read = runBlocking {
            AccountStore.readAll(listOf(lesh, bot), wait = {}) { entry ->
                if (entry == lesh) Opened.Unavailable else Opened.Readable(entry.login)
            }
        }
        assertEquals(listOf("leshbot"), read.readable)
        assertEquals(listOf(lesh), read.unreadable)
    }

    @Test
    fun anAccountWhoseTokenIsLostIsToldApart() {
        var asked = 0
        val read = runBlocking {
            AccountStore.readAll(listOf(lesh), wait = {}) { asked++; Opened.Lost }
        }
        assertTrue(read.readable.isEmpty())
        assertTrue(read.unreadable.isEmpty())
        assertEquals(listOf(lesh), read.lost)
        assertEquals("a lost token is not asked about again", 1, asked)
    }
}
