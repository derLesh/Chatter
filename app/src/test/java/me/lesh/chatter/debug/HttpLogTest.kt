package me.lesh.chatter.debug

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Test

/** Where a request went and what for, as the log says it. */
class HttpLogTest {
    private val somebody = privately(AppLog.channel("somebody"))

    private fun entry(line: String): AppLog.Entry {
        AppLog.clear()
        AppLog.d("Test", line)
        return AppLog.entries().single()
    }

    private fun privately(line: String) = entry(line).private

    private fun shown(url: String, note: LogNote? = null) =
        privately(HttpLog.what(Request.Builder().url(url).tag(LogNote::class.java, note).build()))

    @Test
    fun twitchKeepsTheEndpointButNotTheQuery() {
        assertEquals("GET api.twitch.tv/helix/search/channels", shown("https://api.twitch.tv/helix/search/channels?query=somebody"))
    }

    @Test
    fun aRequestAboutAChannelSaysWhichByItsStandIn() {
        AppLog.rememberChannel("12345", "somebody")
        assertEquals(
            "GET api.twitch.tv/helix/chat/pins for $somebody",
            shown("https://api.twitch.tv/helix/chat/pins?broadcaster_id=12345&moderator_id=67890"),
        )
        assertEquals("GET 7tv.io/v3/users/twitch for $somebody", shown("https://7tv.io/v3/users/twitch/12345"))
        assertEquals("GET api.frankerfacez.com/v1/room/id for $somebody", shown("https://api.frankerfacez.com/v1/room/id/12345"))
        assertEquals(
            "GET recent-messages.robotty.de/api/v2/recent-messages for $somebody",
            shown("https://recent-messages.robotty.de/api/v2/recent-messages/somebody?limit=100"),
        )
    }

    @Test
    fun aChannelNotJoinedIsLeftOut() {
        assertEquals("GET api.twitch.tv/helix/chat/emotes", shown("https://api.twitch.tv/helix/chat/emotes?broadcaster_id=99999"))
        assertEquals("GET 7tv.io/v3/users/twitch", shown("https://7tv.io/v3/users/twitch/99999"))
    }

    @Test
    fun aSiteOfTheUsersOwnIsNotNamed() {
        assertEquals("GET own site, a picture", shown("https://up.somebody.example/upload", LogNote("a picture", ownSite = true)))
    }

    @Test
    fun usersAreCountedNotNamed() {
        assertEquals("GET api.twitch.tv/helix/users for 1 user", shown("https://api.twitch.tv/helix/users?login=somebody"))
        assertEquals("GET api.twitch.tv/helix/users for 2 users", shown("https://api.twitch.tv/helix/users?id=1&id=2"))
        assertEquals(
            "GET api.twitch.tv/helix/streams for 3 users",
            shown("https://api.twitch.tv/helix/streams?first=100&user_login=a&user_login=b&user_login=c"),
        )
    }

    @Test
    fun aNoteSaysWhatTheLinkDoesNot() {
        AppLog.rememberChannel("12345", "somebody")
        val subscriptions = "https://api.twitch.tv/helix/eventsub/subscriptions"
        assertEquals(
            "GET api.twitch.tv/helix/eventsub/subscriptions, channel.moderate for $somebody",
            shown(subscriptions, LogNote("channel.moderate", channelId = "12345")),
        )
        assertEquals(
            "GET api.twitch.tv/helix/eventsub/subscriptions, user.whisper.message",
            shown(subscriptions, LogNote("user.whisper.message")),
        )
    }

    @Test
    fun theFullLogHasTheWholeLinkAndTheChannelsName() {
        AppLog.rememberChannel("12345", "somebody")
        val url = "https://api.twitch.tv/helix/chat/pins?broadcaster_id=12345"
        assertEquals("GET $url for #somebody", entry(HttpLog.what(Request.Builder().url(url).build())).full)
    }

    /** A delete key would let whoever reads the log delete the picture. */
    @Test
    fun theFullLinkLeavesOutKeys() {
        assertEquals("https://kappalol.com/api/delete?key=%E2%80%A6", HttpLog.full("https://kappalol.com/api/delete?key=s3cr3t".toHttpUrl()))
        assertEquals("https://7tv.io/v3/users?id=1", HttpLog.full("https://7tv.io/v3/users?id=1".toHttpUrl()))
        assertEquals("https://api.imgur.com/3/image/%E2%80%A6", HttpLog.full("https://api.imgur.com/3/image/d3l3t3h4sh".toHttpUrl()))
        assertEquals("https://api.imgur.com/3/image", HttpLog.full("https://api.imgur.com/3/image".toHttpUrl()))
    }

    @Test
    fun otherServicesShowOnlyTheirHost() {
        assertEquals("GET 7tv.io", shown("https://7tv.io/v3/users/01ABCDEF"))
        assertEquals("GET www.youtube.com", shown("https://www.youtube.com/@somebody"))
    }
}
