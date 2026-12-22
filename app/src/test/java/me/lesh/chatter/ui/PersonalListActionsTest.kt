package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.channels.BlockedUsersRepository
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A block list action never writes as the account that became active while it waited. */
class PersonalListActionsTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val target = HelixBlockedUser("9", "someone", "Someone")

    @After
    fun stop() = scope.cancel()

    @Test
    fun aBlockIsNotSentByTheNextAccountAfterTokenRefresh() = runBlocking {
        val twitch = FakeTwitchLogin()
        twitch.logIn("2")
        twitch.logIn("1")
        val helix = HelixApi(twitch.http) {
            twitch.auth.switchTo("2")
            twitch.auth.freshToken()
        }
        val api = helix.onlyForActiveAccount(twitch.auth)!!
        val blocked = BlockedUsersRepository(helix, scope)

        assertFalse(blocked.setBlocked(target, blocked = true, api))
        assertTrue(twitch.requests.none { it.url.encodedPath == "/helix/users/blocks" })
    }

    @Test
    fun anUnblockIsNotSentByTheNextAccountAfterTokenRefresh() = runBlocking {
        val twitch = FakeTwitchLogin()
        twitch.logIn("2")
        twitch.logIn("1")
        val helix = HelixApi(twitch.http) {
            twitch.auth.switchTo("2")
            twitch.auth.freshToken()
        }
        val api = helix.onlyForActiveAccount(twitch.auth)!!
        val blocked = BlockedUsersRepository(helix, scope)

        assertFalse(blocked.setBlocked(target, blocked = false, api))
        assertTrue(twitch.requests.none { it.url.encodedPath == "/helix/users/blocks" })
    }

    /** The login lookup can answer after the account switched; its write must not follow. */
    @Test
    fun aBlockByLoginIsNotSentByTheNextAccount() = runBlocking {
        lateinit var twitch: FakeTwitchLogin
        twitch = FakeTwitchLogin { request ->
            if (request.url.queryParameter("login") != "someone") return@FakeTwitchLogin null
            runBlocking { twitch.auth.switchTo("2") }
            """{"data":[{"id":"9","login":"someone","display_name":"Someone"}]}"""
        }
        twitch.logIn("2")
        twitch.logIn("1")
        val api = twitch.helix.onlyForActiveAccount(twitch.auth)!!
        val blocked = BlockedUsersRepository(twitch.helix, scope)

        val user = api.users(listOf("someone")).single()
        val target = HelixBlockedUser(user.id, user.login, user.displayName)
        assertFalse(blocked.setBlocked(target, blocked = true, api))
        assertTrue(twitch.requests.none { it.url.encodedPath == "/helix/users/blocks" })
    }
}
