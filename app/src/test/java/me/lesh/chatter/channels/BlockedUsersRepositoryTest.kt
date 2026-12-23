package me.lesh.chatter.channels

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.IOException

/** The block list is asked for until it is there, but only for the account that is reading. */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockedUsersRepositoryTest {
    /** Whose list was asked for, in order. */
    private val asked = mutableListOf<String>()

    /** What happens when a list is asked for; it is answered unless this throws. */
    private var onAsk: (userId: String) -> Unit = {}

    private val twitch = FakeTwitchLogin { request ->
        request.url.queryParameter("broadcaster_id")?.let { userId ->
            asked += userId
            onAsk(userId)
            """{"data":[{"user_id":"7$userId","user_login":"blockedby$userId","display_name":""}]}"""
        }
    }

    private suspend fun TestScope.repository(): BlockedUsersRepository {
        twitch.logIn("1")
        return BlockedUsersRepository(twitch.helix, backgroundScope)
    }

    private fun BlockedUsersRepository.logins() = blocked.value.map { it.userLogin }

    @Test
    fun aListThatFailedIsAskedForAgainWithGrowingWaits() = runTest {
        val blocked = repository()
        val askedAt = mutableListOf<Long>()
        onAsk = {
            askedAt += currentTime
            if (askedAt.size < 4) throw IOException("offline")
        }
        blocked.load("1")
        assertEquals(listOf("blockedby1"), blocked.logins())
        assertEquals(listOf(0L, 5_000L, 15_000L, 35_000L), askedAt)
    }

    @Test
    fun loggingOutEndsTheRetries() = runTest {
        val blocked = repository()
        onAsk = {
            blocked.clear()
            throw IOException("offline")
        }
        blocked.load("1")
        assertEquals(listOf("1"), asked)
        assertEquals(emptyList<String>(), blocked.logins())
    }

    @Test
    fun anotherAccountEndsTheRetriesAndKeepsItsOwnList() = runTest {
        val blocked = repository()
        onAsk = { if (it == "1") throw IOException("offline") }
        val first = launch { blocked.load("1") }
        testScheduler.runCurrent()
        blocked.load("2")
        first.join()
        assertEquals(1, asked.count { it == "1" })
        assertEquals(listOf("blockedby2"), blocked.logins())
    }

    @Test
    fun aLoginWithoutThePermissionIsNotAskedForAgain() = runTest {
        val blocked = repository()
        onAsk = { throw HttpException(401, """{"message":"Missing scope: user:read:blocked_users"}""") }
        blocked.load("1")
        assertEquals(listOf("1"), asked)
    }
}
