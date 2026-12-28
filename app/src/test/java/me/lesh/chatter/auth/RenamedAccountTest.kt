package me.lesh.chatter.auth

import kotlinx.coroutines.runBlocking
import me.lesh.chatter.testing.FakeTwitchLogin
import org.junit.Assert.assertEquals
import org.junit.Test

class RenamedAccountTest {
    private var twitchName = "user1"

    private val twitch = FakeTwitchLogin { request ->
        if (request.url.encodedPath == "/helix/users" && request.url.queryParameter("id") == "1") {
            """{"data":[{"id":"1","login":"$twitchName","display_name":"$twitchName"}]}"""
        } else {
            """{"data":[]}"""
        }
    }

    @Test
    fun anAccountRenamedOnTwitchTakesItsNewLogin() = runBlocking {
        twitch.logIn("1")
        twitchName = "renamed"
        twitch.auth.refreshProfiles()
        assertEquals(listOf("renamed"), twitch.auth.accounts.value.map { it.login })
    }
}
