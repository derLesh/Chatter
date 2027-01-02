package me.lesh.chatter.net

import kotlinx.coroutines.runBlocking
import me.lesh.chatter.testing.FakeTwitchLogin
import okhttp3.Request
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the chat commands send to Twitch, and how Twitch's answers are read; examples from Twitch's reference. */
class HelixCommandsTest {
    private val answers = HashMap<String, (Request) -> String>()
    private val twitch = FakeTwitchLogin { request -> answers[request.method + " " + request.url.encodedPath]?.invoke(request) }
    private val helix = twitch.helix

    private fun answer(call: String, body: String) = answers.put(call) { body }

    private fun sent(): Request = twitch.requests.last { it.url.encodedPath.startsWith("/helix/") }

    private fun Request.json(): String = Buffer().also { body!!.writeTo(it) }.readUtf8()

    private fun Request.query(): Map<String, String?> = url.queryParameterNames.associateWith { url.queryParameter(it) }

    private fun loggedIn(block: suspend () -> Unit) = runBlocking {
        twitch.logIn("2")
        block()
    }

    @Test
    fun aNameThatIsNoLoginFindsNobody() = loggedIn {
        answer("GET /helix/users", """{"data":[{"id":"5","login":"daniel","display_name":"다니엘"}]}""")
        assertEquals(emptyList<HelixUser>(), helix.users(listOf("다니엘")))
        assertEquals("5", helix.users(listOf("다니엘", "daniel")).single().id)
        assertEquals(mapOf("login" to "daniel"), sent().query())
    }

    /** The rows of what was found are keyed by the id, and a key twice closes the app. */
    @Test
    fun aChannelTheSearchSendsTwiceIsFoundOnce() = loggedIn {
        val channel = """{"id":"5","broadcaster_login":"daniel","display_name":"Daniel"}"""
        answer("GET /helix/search/channels", """{"data":[$channel,$channel]}""")
        assertEquals(listOf("5"), helix.searchChannels("dan").map { it.id })
    }

    @Test
    fun aWarningCarriesItsReason() = loggedIn {
        answer("POST /helix/moderation/warnings", "{}")
        helix.warn(channelId = "1", modId = "2", userId = "3", reason = "stop doing that!")
        val request = sent()
        assertEquals(mapOf("broadcaster_id" to "1", "moderator_id" to "2"), request.query())
        assertEquals("""{"data":{"user_id":"3","reason":"stop doing that!"}}""", request.json())
    }

    @Test
    fun theDelayForNonModsIsAskedForAsTheMod() = loggedIn {
        answer(
            "GET /helix/chat/settings",
            """{"data":[{"broadcaster_id":"1","slow_mode":false,"slow_mode_wait_time":null,"follower_mode":true,""" +
                """"follower_mode_duration":0,"subscriber_mode":false,"emote_mode":false,"unique_chat_mode":false,""" +
                """"non_moderator_chat_delay":true,"non_moderator_chat_delay_duration":4}]}""",
        )
        assertEquals(4, helix.nonModChatDelay(channelId = "1", modId = "2"))
        assertEquals(mapOf("broadcaster_id" to "1", "moderator_id" to "2"), sent().query())
    }

    @Test
    fun noDelayForNonModsIsZero() = loggedIn {
        answer(
            "GET /helix/chat/settings",
            """{"data":[{"broadcaster_id":"1","non_moderator_chat_delay":false,"non_moderator_chat_delay_duration":null}]}""",
        )
        assertEquals(0, helix.nonModChatDelay(channelId = "1", modId = "2"))
    }

    @Test
    fun shieldModeIsSwitchedWithItsState() = loggedIn {
        answer("PUT /helix/moderation/shield_mode", "{}")
        helix.setShieldMode(channelId = "1", modId = "2", on = false)
        assertEquals("""{"is_active":false}""", sent().json())
    }

    @Test
    fun aSuspiciousChatterIsMonitoredOrRestrictedAndLetGo() = loggedIn {
        answer("POST /helix/moderation/suspicious_users", "{}")
        answer("DELETE /helix/moderation/suspicious_users", "{}")
        helix.markSuspicious(channelId = "1", modId = "2", userId = "3", restricted = false)
        assertEquals("""{"user_id":"3","status":"ACTIVE_MONITORING"}""", sent().json())
        helix.markSuspicious(channelId = "1", modId = "2", userId = "3", restricted = true)
        assertEquals("""{"user_id":"3","status":"RESTRICTED"}""", sent().json())
        helix.unmarkSuspicious(channelId = "1", modId = "2", userId = "3")
        assertEquals(mapOf("broadcaster_id" to "1", "moderator_id" to "2", "user_id" to "3"), sent().query())
    }

    @Test
    fun anAnnouncementNamesItsColorOnlyWhenItHasOne() = loggedIn {
        answer("POST /helix/chat/announcements", "")
        helix.announce(channelId = "1", modId = "2", message = "Hello chat!", color = "purple")
        assertEquals("""{"message":"Hello chat!","color":"purple"}""", sent().json())
        helix.announce(channelId = "1", modId = "2", message = "Hello chat!")
        assertEquals("""{"message":"Hello chat!"}""", sent().json())
    }

    @Test
    fun aCommercialSaysWhenTheNextOneCanStart() = loggedIn {
        answer(
            "POST /helix/channels/commercial",
            """{"data":[{"length":60,"message":"Starting commercial break.","retry_after":480}]}""",
        )
        assertEquals(HelixCommercial(length = 60, retryAfter = 480), helix.startCommercial("1", 60))
        assertEquals("""{"broadcaster_id":"1","length":60}""", sent().json())
    }

    @Test
    fun aClipIsKnownByItsSlug() = loggedIn {
        answer(
            "POST /helix/clips",
            """{"data":[{"id":"FiveWordsForClipSlug","edit_url":"https://www.twitch.tv/twitchdev/clip/FiveWordsForClipSlug"}]}""",
        )
        assertEquals(HelixNewClip("FiveWordsForClipSlug"), helix.createClip("141981764"))
        assertEquals(mapOf("broadcaster_id" to "141981764"), sent().query())
    }

    @Test
    fun aMarkerSaysWhereInTheStreamItIs() = loggedIn {
        answer(
            "POST /helix/streams/markers",
            """{"data":[{"id":"123","created_at":"2018-08-20T20:10:03Z","description":"hello","position_seconds":244}]}""",
        )
        assertEquals(HelixMarker(positionSeconds = 244), helix.createMarker("123", "hello"))
        assertEquals("""{"user_id":"123","description":"hello"}""", sent().json())
        helix.createMarker("123", null)
        assertEquals("""{"user_id":"123"}""", sent().json())
    }

    /** The last page of VIPs still has a cursor; the empty page after it has none. */
    @Test
    fun everyPageOfModsAndVipsIsRead() = loggedIn {
        answers["GET /helix/moderation/moderators"] = { request ->
            if (request.url.queryParameter("after") == null) {
                """{"data":[{"user_id":"5","user_login":"quotrok","user_name":"quotrok"}],"pagination":{"cursor":"next"}}"""
            } else {
                """{"data":[{"user_id":"6","user_login":"mila","user_name":"Mila"}],"pagination":{}}"""
            }
        }
        assertEquals(listOf("quotrok", "Mila"), helix.moderators("1").map { it.userName })

        answers["GET /helix/channels/vips"] = { request ->
            if (request.url.queryParameter("after") == null) {
                """{"data":[{"user_id":"7","user_login":"northlight","user_name":"northlight"}],"pagination":{"cursor":"last"}}"""
            } else {
                """{"data":[],"pagination":{}}"""
            }
        }
        assertEquals(listOf("northlight"), helix.vips("1").map { it.userLogin })
    }

    @Test
    fun anAnswerWithoutDataIsNoClip() = loggedIn {
        answer("POST /helix/clips", """{"data":[]}""")
        assertNull(helix.createClip("1"))
    }
}
