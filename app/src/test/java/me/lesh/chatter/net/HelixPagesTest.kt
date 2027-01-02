package me.lesh.chatter.net

import kotlinx.coroutines.runBlocking
import me.lesh.chatter.testing.FakeTwitchLogin
import okhttp3.HttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/** Lists Twitch hands out in pages, also those whose cursors never end or whose later pages fail. */
class HelixPagesTest {
    private var asked = 0
    private var answer: (after: String?, url: HttpUrl) -> String = { _, _ -> page() }

    private val twitch = FakeTwitchLogin { request ->
        if (!request.url.encodedPath.startsWith("/helix/") || request.url.encodedPath == "/helix/users") null
        else {
            if (++asked > POINTS_A_MINUTE) throw HttpException(429, "")
            answer(request.url.queryParameter("after"), request.url)
        }
    }
    private val helix = twitch.helix

    private fun page(vararg entries: String, next: String? = null) =
        """{"data":[${entries.joinToString()}],"pagination":{${next?.let { """"cursor":"$it"""" }.orEmpty()}}}"""

    private fun person(id: Int) = """{"user_id":"$id","user_login":"viewer$id","user_name":"Viewer$id"}"""

    private fun stream(login: String, viewers: Int) = """{"id":"1$login","user_login":"$login","viewer_count":$viewers}"""

    private fun loggedIn(block: suspend () -> Unit) = runBlocking {
        twitch.logIn("9")
        asked = 0
        block()
    }

    private fun fails(ask: suspend () -> Unit) {
        assertThrows(IOException::class.java) { runBlocking { ask() } }
    }

    @Test
    fun emptyPagesBetweenOthersDoNotEndAList() = loggedIn {
        answer = { after, _ ->
            when (val number = after?.toInt() ?: 1) {
                1 -> page(person(1), next = "2")
                12 -> page(person(2))
                else -> page(next = "${number + 1}")
            }
        }
        assertEquals(listOf("viewer1", "viewer2"), helix.moderators("9").map { it.userLogin })
        assertEquals(12, asked)
    }

    @Test
    fun aListOfThousandsIsReadToItsEnd() = loggedIn {
        answer = { after, _ ->
            val number = after?.toInt() ?: 0
            page(
                *Array(100) { """{"broadcaster_id":"$number-$it","broadcaster_login":"c${number}_$it"}""" },
                next = "${number + 1}".takeIf { number < 99 },
            )
        }
        assertEquals(10_000, helix.followedChannels("9").size)
    }

    @Test
    fun followedStreamsThatStartOverAreEachThereOnce() = loggedIn {
        // The cursors are always new, and so are the viewers.
        answer = { after, _ ->
            val number = after?.toInt() ?: 0
            page(stream(if (number % 2 == 0) "first" else "second", viewers = number), next = "${number + 1}")
        }
        assertEquals(listOf("first", "second"), helix.followedStreams("9").map { it.userLogin })
    }

    @Test
    fun aCursorThatStaysTheSameEndsTheStreams() = loggedIn {
        answer = { _, _ -> page(stream("first", viewers = 1), next = "IA") }
        assertEquals(listOf("first"), helix.followedStreams("9").map { it.userLogin })
        assertEquals(2, asked)
    }

    /** Missing streams would count as offline, and then as just gone live. */
    @Test
    fun followedStreamsWithAFailedPageAreNoAnswer() = loggedIn {
        answer = { after, _ -> if (after == null) page(stream("first", viewers = 1), next = "2") else throw HttpException(429, "") }
        fails { helix.followedStreams("9") }
    }

    /** Twitch kept back most of a list whose cursor stayed the same: discuss.dev.twitch.com/t/28912 */
    @Test
    fun listsThatHaveToBeWholeFailWhenTwitchNeverEndsThem() = loggedIn {
        val lists = listOf<Pair<String, suspend () -> Unit>>(
            "blocked" to { helix.blockedUsers("9") },
            "followed" to { helix.followedChannels("9") },
            "emotes" to { helix.userEmotes("9") },
            "mods" to { helix.moderators("9") },
            "vips" to { helix.vips("9") },
        )
        for ((name, ask) in lists) {
            asked = 0
            answer = { _, _ -> page(next = "same") }
            fails(ask)
            assertEquals(name, 2, asked)
        }
    }

    @Test
    fun moderatedChannelsToAddAreOfferedAlthoughALaterPageFails() = loggedIn {
        answer = { after, _ ->
            if (after == null) page("""{"broadcaster_id":"1","broadcaster_login":"first"}""", next = "2") else throw HttpException(500, "")
        }
        assertEquals(listOf("first"), helix.moderatedChannels("9").map { it.broadcasterLogin })
    }

    @Test
    fun chattersWhoLeftMeanwhileDoNotTakeTheListAlong() = loggedIn {
        answer = { after, _ ->
            if (after == null) """{"data":[${person(1)}],"pagination":{"cursor":"2"},"total":2}"""
            else throw HttpException(400, """{"message":"The cursor specified in the after query parameter is past the end of the list."}""")
        }
        val chatters = helix.chatters("1337", "9")
        assertEquals(listOf("viewer1"), chatters.users.map { it.userLogin })
        assertEquals(2, chatters.total)
    }

    @Test
    fun chattersEndAtTheLimitAndCountEveryone() = loggedIn {
        answer = { after, _ ->
            val number = after?.toInt() ?: 1
            """{"data":[${person(number)}],"pagination":{"cursor":"${number + 1}"},"total":8}"""
        }
        val chatters = helix.chatters("1337", "9", limit = 3)
        assertEquals(listOf("1", "2", "3"), chatters.users.map { it.userId })
        assertEquals(8, chatters.total)
    }

    @Test
    fun aListWhoseFirstPageFailsFails() = loggedIn {
        answer = { _, _ -> throw HttpException(429, "") }
        fails { helix.chatters("1337", "9") }
        fails { helix.moderatedChannels("9") }
        fails { helix.pendingUnbanRequests("1337", "9") }
    }

    private companion object {
        const val POINTS_A_MINUTE = 800
    }
}
