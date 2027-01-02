package me.lesh.chatter.channels

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

/** The block list is asked for until it is there, but only for the account that is reading. */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockedUsersRepositoryTest {
    @get:Rule val folder = TemporaryFolder()

    /** Whose list was asked for, in order. */
    private val asked = mutableListOf<String>()

    /** What happens when a list is asked for; it is answered unless this throws. */
    private var onAsk: (userId: String) -> Unit = {}

    /** Twitch's answer for the list of an account, or for the page after a cursor. */
    private var answer: (userId: String, after: String?) -> String = { userId, _ -> page(user("7$userId", "blockedby$userId")) }

    private fun page(vararg users: HelixBlockedUser, next: String? = null) = users.joinToString(
        prefix = """{"data":[""",
        postfix = """],"pagination":{${next?.let { """"cursor":"$it"""" }.orEmpty()}}}""",
    ) { """{"user_id":"${it.userId}","user_login":"${it.userLogin}","display_name":"${it.displayName}"}""" }

    private fun user(id: String, login: String) = HelixBlockedUser(id, login, "")

    private val twitch = FakeTwitchLogin { request ->
        request.url.queryParameter("broadcaster_id")?.let { userId ->
            asked += userId
            onAsk(userId)
            answer(userId, request.url.queryParameter("after"))
        } ?: "".takeIf { request.url.encodedPath == "/helix/users/blocks" }
    }

    private suspend fun TestScope.repository(): BlockedUsersRepository {
        twitch.logIn("1")
        return BlockedUsersRepository(twitch.helix, backgroundScope)
    }

    private val files by lazy { BlockListFiles(folder.root.resolve("blocked-users")) }

    /** As after a start of the app: nothing in memory, the files as they were left. */
    private suspend fun TestScope.keepingRepository(mayKeep: (String) -> Boolean = { true }): BlockedUsersRepository {
        twitch.logIn("1")
        return BlockedUsersRepository(twitch.helix, backgroundScope, files, mayKeep, io = StandardTestDispatcher(testScheduler))
    }

    private fun BlockedUsersRepository.logins() = list.value.users.map { it.userLogin }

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

    /** Else the settings would say that nobody is blocked. */
    @Test
    fun aListTwitchNeverSentIsNotAnEmptyOne() = runTest {
        val blocked = keepingRepository()
        assertEquals(BlockListState.Known, blocked.state.value)
        val states = mutableListOf<BlockListState>()
        onAsk = {
            states += blocked.state.value
            if (states.size < 3) throw IOException("offline")
        }
        answer = { _, _ -> page() }
        blocked.load("1")
        assertEquals(listOf(BlockListState.Loading, BlockListState.Missing, BlockListState.Missing), states)
        assertEquals("Twitch says that nobody is blocked", BlockListState.Known, blocked.state.value)

        onAsk = { throw HttpException(401, """{"message":"Missing scope: user:read:blocked_users"}""") }
        blocked.load("1")
        assertEquals("a login without the permission", BlockListState.Missing, blocked.state.value)
        blocked.clear()
        assertEquals("a guest blocks nobody", BlockListState.Known, blocked.state.value)
    }

    @Test
    fun theKeptListIsKnownWhileTwitchFails() = runTest {
        files.write("1", listOf(user("71", "blockedby1")))
        val blocked = keepingRepository()
        onAsk = {
            assertEquals(BlockListState.Known, blocked.state.value)
            if (asked.size < 3) throw IOException("offline")
        }
        blocked.load("1")
        assertEquals(3, asked.size)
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

    @Test
    fun theKeptListCountsUntilTwitchAnswers() = runTest {
        files.write("1", listOf(user("5", "unblockedelsewhere"), user("71", "blockedby1")))
        val blocked = keepingRepository()
        val whileAsked = mutableListOf<List<String>>()
        onAsk = { whileAsked += blocked.logins() }
        blocked.load("1")
        assertEquals(listOf(listOf("unblockedelsewhere", "blockedby1")), whileAsked)
        assertEquals("Twitch's list replaces the kept one", listOf("blockedby1"), blocked.logins())
        assertEquals(listOf(user("71", "blockedby1")), files.read("1"))
    }

    @Test
    fun aFailedOrCutOffAnswerNeverShortensTheKeptList() = runTest {
        val kept = List(3) { user("$it", "blocked$it") }
        files.write("1", kept)
        val blocked = keepingRepository()
        var secondPage: () -> String = { throw IOException("cut off") }
        answer = { _, after -> if (after == null) page(kept[0], next = "2") else secondPage() }
        val load = launch { blocked.load("1") }
        repeat(3) {
            testScheduler.advanceTimeBy(5_000)
            testScheduler.runCurrent()
            assertEquals(kept, blocked.list.value.users)
            assertEquals(kept, files.read("1"))
        }

        secondPage = { page(kept[1]) }
        load.join()
        assertEquals(kept.take(2), files.read("1"))
    }

    /** Taken as whole, the part would show everybody missing from it again. */
    @Test
    fun aListTwitchNeverEndsDoesNotShortenTheKeptOne() = runTest {
        val kept = List(3) { user("$it", "blocked$it") }
        files.write("1", kept)
        val blocked = keepingRepository()
        answer = { _, _ -> page(kept[0], next = "same") }
        var askedAgainAt = 0L
        var shownMeanwhile = emptyList<HelixBlockedUser>()
        var writtenMeanwhile: List<HelixBlockedUser>? = null
        onAsk = {
            if (asked.size == 3) {
                askedAgainAt = currentTime
                shownMeanwhile = blocked.list.value.users
                writtenMeanwhile = files.read("1")
                answer = { _, _ -> page(kept[1]) }
            }
        }
        blocked.load("1")
        assertEquals("a wait before it is asked for again", 5_000L, askedAgainAt)
        assertEquals(kept, shownMeanwhile)
        assertEquals(kept, writtenMeanwhile)
        assertEquals(listOf(kept[1]), files.read("1"))
    }

    @Test
    fun aBrokenFileCountsAsNone() = runTest {
        files.write("1", listOf(user("5", "someone")))
        folder.root.resolve("blocked-users/1.tsv.gz").writeText("broken")
        val blocked = keepingRepository()
        onAsk = { assertEquals(emptyList<String>(), blocked.logins()) }
        blocked.load("1")
        assertEquals(listOf(user("71", "blockedby1")), files.read("1"))
    }

    @Test
    fun blockingAndUnblockingUpdateTheFileAtOnce() = runTest {
        val blocked = keepingRepository()
        blocked.load("1")
        blocked.setBlocked(user("9", "alsoblocked"), blocked = true, twitch.helix)
        assertEquals(listOf("alsoblocked", "blockedby1"), files.read("1")?.map { it.userLogin })
        blocked.setBlocked(user("71", "blockedby1"), blocked = false, twitch.helix)
        assertEquals(listOf("alsoblocked"), files.read("1")?.map { it.userLogin })
    }

    /** Twitch may have sent the page the change belongs on before it. */
    @Test
    fun whatTheUserChangesWhileTheListLoadsIsNotLost() = runTest {
        files.write("1", listOf(user("71", "blockedby1")))
        val blocked = keepingRepository()
        onAsk = { if (asked.size == 1) throw IOException("offline") }
        val load = launch { blocked.load("1") }
        testScheduler.runCurrent()
        blocked.setBlocked(user("9", "alsoblocked"), blocked = true, twitch.helix)
        blocked.setBlocked(user("71", "blockedby1"), blocked = false, twitch.helix)
        assertEquals("before Twitch's list is in", listOf("alsoblocked"), files.read("1")?.map { it.userLogin })
        load.join()
        assertEquals(listOf("alsoblocked"), blocked.logins())
        assertEquals(listOf("alsoblocked"), files.read("1")?.map { it.userLogin })
    }

    @Test
    fun anotherAccountStartsWithItsOwnKeptList() = runTest {
        files.write("1", listOf(user("71", "blockedby1")))
        val blocked = keepingRepository()
        onAsk = { throw IOException("offline") }
        val first = launch { blocked.load("1") }
        testScheduler.runCurrent()
        assertEquals(listOf("blockedby1"), blocked.logins())

        first.cancelAndJoin()
        blocked.clear()
        assertEquals(emptyList<String>(), blocked.logins())
        val second = launch { blocked.load("2") }
        testScheduler.runCurrent()
        assertEquals(BlockList("2"), blocked.list.value)
        second.cancelAndJoin()
        assertEquals(listOf("blockedby1"), files.read("1")?.map { it.userLogin })
        assertNull(files.read("2"))
    }

    @Test
    fun anAccountTakenOffThePhoneTakesItsFileAlong() = runTest {
        var onPhone = true
        val blocked = keepingRepository(mayKeep = { onPhone })
        blocked.load("1")
        blocked.load("2")
        blocked.forget(setOf("1"))
        assertNull(files.read("1"))
        assertEquals(listOf("blockedby2"), files.read("2")?.map { it.userLogin })

        // Twitch confirms a block after the logout already deleted the file.
        onPhone = false
        blocked.forget(setOf("2"))
        blocked.setBlocked(user("9", "alsoblocked"), blocked = true, twitch.helix)
        assertNull(files.read("2"))
    }

    /** Without the permission nothing could correct a kept list, nor unblock anyone on it. */
    @Test
    fun aLoginWithoutThePermissionDropsTheKeptList() = runTest {
        files.write("1", listOf(user("5", "someone")))
        val blocked = keepingRepository()
        onAsk = { throw HttpException(401, """{"message":"Missing scope: user:read:blocked_users"}""") }
        blocked.load("1")
        assertEquals(emptyList<String>(), blocked.logins())
        assertNull(files.read("1"))
    }
}
