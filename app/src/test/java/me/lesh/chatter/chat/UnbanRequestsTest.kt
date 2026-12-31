package me.lesh.chatter.chat

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.eventsub.EventSubPlan
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixList
import me.lesh.chatter.net.HelixUnbanRequest
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.testing.FakeKeystore
import me.lesh.chatter.testing.FakeTwitchLogin
import me.lesh.chatter.testing.MemoryStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnbanRequestsTest {
    private val http = OkHttpClient()
    private val auth = AuthRepository(
        MemoryStore(),
        http,
        encrypt = { it },
        decrypt = { Decrypted.Plain(it) },
        clearWebSession = {},
    )
    private val requests = UnbanRequests(HelixApi(http) { null }, auth, Rooms())

    private fun asked(id: String, at: Long) =
        EventSubEvent.UnbanRequested("1337", id, "42", "viewer", "Viewer", "I am sorry", at)

    @Test
    fun newRequestsComeLastAndOnlyOnce() {
        requests.onRequested("channel", asked("r1", 1_000L))
        requests.onRequested("channel", asked("r2", 2_000L))
        requests.onRequested("channel", asked("r1", 1_000L))

        assertEquals(listOf("r1", "r2"), requests.pending.value.getValue("channel").map { it.id })
    }

    @Test
    fun anAnsweredRequestLeaves() {
        requests.onRequested("channel", asked("r1", 1_000L))
        requests.onRequested("channel", asked("r2", 2_000L))

        requests.onResolved("channel", "r1")
        assertEquals(listOf("r2"), requests.pending.value.getValue("channel").map { it.id })

        requests.keepOnly(emptySet())
        assertTrue(requests.pending.value.isEmpty())
    }

    @Test
    fun helixListsWhoAskedAndWhat() {
        val json = """
            {"data":[{"id":"r1","broadcaster_id":"1337","broadcaster_login":"channel","broadcaster_name":"Channel",
              "moderator_id":"","moderator_login":"","moderator_name":"","user_id":"42","user_login":"viewer",
              "user_name":"Viewer","text":"I am sorry","status":"pending","created_at":"2026-11-03T19:59:00Z",
              "resolved_at":null,"resolution_text":null}],"pagination":{}}
        """
        val request = AppJson.decodeFromString<HelixList<HelixUnbanRequest>>(json).data.single()
        assertEquals(HelixUnbanRequest("r1", "42", "viewer", "Viewer", "I am sorry", "2026-11-03T19:59:00Z"), request)
    }

    /** A channel's one request, loaded from a Twitch that takes every answer to it and returns [answered]. */
    private inner class Answered(answered: String) {
        private val open = """{"id":"r1","user_id":"42","user_login":"viewer","user_name":"Viewer","text":"please","status":"pending"}"""
        private val login = FakeTwitchLogin(setOf(EventSubPlan.UNBAN_REQUESTS_SCOPE)) { request ->
            when {
                request.url.encodedPath != "/helix/moderation/unban_requests" -> null
                request.method == "PATCH" -> answered
                else -> """{"data":[$open],"pagination":{}}"""
            }
        }
        private val rooms = Rooms().apply {
            onRoomState("channel", mapOf("room-id" to "1337"))
            onUserState("channel", mapOf("badges" to "moderator/1"))
        }
        private val requests: UnbanRequests

        init {
            runBlocking { login.logIn("9") }
            requests = UnbanRequests(login.helix, login.auth, rooms)
            load()
        }

        val shown get() = requests.pending.value.getValue("channel").map { it.id }

        fun load() = assertTrue(runBlocking { requests.load("channel") })

        fun resolve(approve: Boolean) = runBlocking {
            requests.resolve("channel", requests.pending.value.getValue("channel").single(), approve, answer = null, asAccount = "9")
        }
    }

    @Test
    fun anUnbanThatDidNotWorkIsNotCalledDone() {
        val channel = Answered("""{"data":[{"id":"r1","status":"pending"}]}""")
        assertFalse(channel.resolve(approve = true))
        assertEquals(listOf("r1"), channel.shown)
    }

    @Test
    fun anUnbanThatDidNotWorkCanBeTriedAgain() {
        val channel = Answered("""{"data":[{"id":"r1","status":"pending"}]}""")
        channel.resolve(approve = true)
        // As when the page is opened again.
        channel.load()
        assertEquals(listOf("r1"), channel.shown)
    }

    @Test
    fun onlyAClearPendingMeansTheUnbanDidNotWork() {
        val answers = listOf(
            """{"data":[{"id":"r1","status":"approved"}]}""",
            """{"data":[{"id":"r1","status":"something new"}]}""",
            """{"data":[{"id":"r1","status":null}]}""",
            """{"data":[{"id":"r1","status":7}]}""",
            """{"data":[{"id":"r1"}]}""",
            """{"data":[]}""",
            """{"data":null}""",
            "{}",
            "",
            "no JSON",
        )
        answers.forEach { answer ->
            val channel = Answered(answer)
            assertTrue(answer, channel.resolve(approve = true))
            channel.load()
            assertEquals(answer, emptyList<String>(), channel.shown)
        }
    }

    @Test
    fun aDenialIsDoneWhateverStatusTwitchAnswers() {
        val channel = Answered("""{"data":[{"id":"r1","status":"pending"}]}""")
        assertTrue(channel.resolve(approve = false))
        channel.load()
        assertEquals(emptyList<String>(), channel.shown)
    }

    /** A login whose unban responses can be held while another account takes over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private inner class Switches {
        val answered = CompletableDeferred<Unit>()
        val open = CompletableDeferred<Unit>()
        var path = ""
        var status = 200

        private val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val token = request.header("Authorization").orEmpty().substringAfter(' ')
            val body = when (request.url.encodedPath) {
                "/oauth2/validate" -> {
                    val id = token.substringAfter("token-")
                    """{"login":"user$id","user_id":"$id","scopes":["${EventSubPlan.UNBAN_REQUESTS_SCOPE}"]}"""
                }
                "/helix/users" -> """{"data":[]}"""
                "/helix/channels/followed" -> """{"total":0}"""
                path -> {
                    answered.complete(Unit)
                    runBlocking { open.await() }
                    if (status == 200) {
                        """{"data":[{"id":"old","user_id":"42","user_login":"viewer","user_name":"Viewer","text":"please","created_at":"2026-11-03T19:59:00Z"}],"pagination":{}}"""
                    } else ""
                }
                else -> """{"data":[]}"""
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("")
                .code(if (request.url.encodedPath == path) status else 200)
                .body(body.toResponseBody("application/json".toMediaType())).build()
        }.build()

        val auth = AuthRepository(MemoryStore(), client, encrypt = { it }, decrypt = { Decrypted.Plain(it) }, clearWebSession = {})
        val rooms = Rooms().apply {
            onRoomState("channel", mapOf("room-id" to "1337"))
            onUserState("channel", mapOf("badges" to "moderator/1"))
        }
        val requests = UnbanRequests(HelixApi(client) { auth.freshToken() }, auth, rooms).also { auth.helix = HelixApi(client) { auth.freshToken() } }

        init {
            FakeKeystore.install()
            runBlocking {
                auth.addToken("token-old").getOrThrow()
                auth.addToken("token-new").getOrThrow()
                auth.switchTo("old")
            }
        }

        fun switch() = runBlocking { auth.switchTo("new") }
    }

    @Test
    fun aLateLoadCannotRestoreRowsAfterAnAccountSwitch() = runTest {
        val fixture = Switches().apply { path = "/helix/moderation/unban_requests" }
        val loading = async { fixture.requests.load("channel") }
        fixture.answered.await()
        fixture.requests.onRequested("channel", asked("current", 2_000L))
        fixture.switch()
        fixture.requests.clear()
        fixture.open.complete(Unit)

        assertFalse(loading.await())
        assertTrue(fixture.requests.pending.value.isEmpty())
    }

    @Test
    fun aLateFailureCannotRestoreAnAnsweredRowAfterAnAccountSwitch() = runTest {
        val fixture = Switches().apply {
            path = "/helix/moderation/unban_requests"
            status = 500
        }
        fixture.requests.onRequested("channel", asked("old", 1_000L))
        val row = fixture.requests.pending.value.getValue("channel").single()
        val resolving = async { fixture.requests.resolve("channel", row, approve = true, answer = null, asAccount = "old") }
        fixture.answered.await()
        fixture.switch()
        fixture.requests.clear()
        fixture.open.complete(Unit)

        assertFalse(resolving.await())
        assertTrue(fixture.requests.pending.value.isEmpty())
    }

    @Test
    fun anAnswerIsNeverSentAsTheNextAccount() = runTest {
        val fixture = Switches().apply { path = "/helix/moderation/unban_requests" }
        fixture.open.complete(Unit)
        fixture.requests.onRequested("channel", asked("r1", 1_000L))
        val row = fixture.requests.pending.value.getValue("channel").single()
        fixture.switch()

        assertFalse(fixture.requests.resolve("channel", row, approve = true, answer = null, asAccount = "old"))
        assertFalse("nothing may reach Twitch", fixture.answered.isCompleted)
        assertEquals(listOf("r1"), fixture.requests.pending.value.getValue("channel").map { it.id })
    }

    @Test
    fun aLoadedListKeepsWhatHappenedWhileItWasOnItsWay() = runTest {
        val fixture = Switches().apply { path = "/helix/moderation/unban_requests" }
        val loading = async { fixture.requests.load("channel") }
        fixture.answered.await()
        fixture.requests.onResolved("channel", "old")
        fixture.requests.onRequested("channel", asked("new", 2_000L))
        fixture.open.complete(Unit)

        assertTrue(loading.await())
        assertEquals(listOf("new"), fixture.requests.pending.value.getValue("channel").map { it.id })
    }

    @Test
    fun aRequestAnotherModAnsweredStaysAwayWhenTwitchRefusesTheAnswer() = runTest {
        val fixture = Switches().apply {
            path = "/helix/moderation/unban_requests"
            status = 400
        }
        fixture.requests.onRequested("channel", asked("old", 1_000L))
        val row = fixture.requests.pending.value.getValue("channel").single()
        val resolving = async { fixture.requests.resolve("channel", row, approve = true, answer = null, asAccount = "old") }
        fixture.answered.await()
        fixture.requests.onResolved("channel", "old")
        fixture.open.complete(Unit)

        assertTrue(resolving.await())
        assertEquals(emptyList<UnbanRequest>(), fixture.requests.pending.value["channel"])
    }

    /** A mod's list whose pages [page] answers, by number. */
    private inner class Pages(page: (number: Int) -> String) {
        var asked = 0
        private val twitch = FakeTwitchLogin(setOf(EventSubPlan.UNBAN_REQUESTS_SCOPE)) { request ->
            if (request.url.encodedPath == "/helix/moderation/unban_requests") page(++asked) else """{"data":[]}"""
        }
        private val rooms = Rooms().apply {
            onRoomState("channel", mapOf("room-id" to "1337"))
            onUserState("channel", mapOf("badges" to "moderator/1"))
        }
        val requests = UnbanRequests(twitch.helix, twitch.auth, rooms)

        init {
            runBlocking { twitch.logIn("9") }
        }

        fun shown() = requests.pending.value["channel"].orEmpty().map { it.id }
    }

    private fun page(vararg ids: String, next: String? = null) = ids.joinToString(
        prefix = """{"data":[""",
        postfix = """],"pagination":{${next?.let { """"cursor":"$it"""" }.orEmpty()}}}""",
    ) { """{"id":"$it","user_id":"42","user_login":"viewer","user_name":"Viewer","text":"please","created_at":"2026-11-03T19:59:00Z"}""" }

    @Test
    fun aListThatEndsReplacesTheOneBefore() = runBlocking {
        val twitch = Pages { page("r1") }
        twitch.requests.onRequested("channel", asked("answeredelsewhere", 1_000L))
        assertTrue(twitch.requests.load("channel"))
        assertEquals(listOf("r1"), twitch.shown())
    }

    /** discuss.dev.twitch.com/t/56815: new cursors and empty pages for ever, until the account's 800 points a minute are used up. */
    @Test
    fun requestsShowAlthoughTwitchKeepsSendingCursors() = runBlocking {
        val twitch = Pages { number ->
            when {
                number > 800 -> throw HttpException(429, "")
                number == 1 -> page("r1", next = "2")
                else -> page(next = "${number + 1}")
            }
        }
        assertTrue(twitch.requests.load("channel"))
        assertEquals(listOf("r1"), twitch.shown())
        assertTrue("asked ${twitch.asked} times", twitch.asked < 50)
    }

    /** A stuck cursor hides entries, see [me.lesh.chatter.net.EndlessListException]: what is missing is not answered. */
    @Test
    fun aRequestHiddenByAnEndlessListStays() = runBlocking {
        val twitch = Pages { number -> if (number == 1) page("r1", next = "2") else page(next = "${number + 1}") }
        twitch.requests.onRequested("channel", asked("known", 1_000L))
        twitch.requests.load("channel")
        assertEquals(listOf("known", "r1"), twitch.shown())
    }

    /** False has the list asked for again, see [ChatRepository]. */
    @Test
    fun requestsBeforeAFailedPageShowNextToThoseAlreadyKnown() = runBlocking {
        val twitch = Pages { number -> if (number == 1) page("r1", next = "2") else throw HttpException(429, "") }
        twitch.requests.onRequested("channel", asked("known", 1_000L))
        assertFalse(twitch.requests.load("channel"))
        assertEquals(listOf("known", "r1"), twitch.shown())
    }
}
