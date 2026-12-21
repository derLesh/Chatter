package me.lesh.chatter.auth

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.storage.KeepingStore
import me.lesh.chatter.storage.UnsavedChanges
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.util.runCatchingCancellable
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** What becomes of an account, and of what is stored for it, when its login ends. */
class AuthRepositoryTest {
    private class RecordingStore : DataStore<Preferences> by MemoryStore() {
        private val store = MemoryStore()
        val writes = mutableListOf<Preferences>()
        var failNext = false

        override val data = store.data

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences {
            val changed = transform(store.data.first())
            writes += changed
            if (failNext) {
                failNext = false
                throw IOException("full")
            }
            return store.updateData { changed }
        }
    }

    private val store = RecordingStore()

    /** Twitch's answer per token; null when it cannot be reached. Unknown tokens are refused. */
    private val validate = mutableMapOf<String, Int?>()
    private var refreshAnswer = 400
    private var revokeAnswer = 200
    private val revoked = mutableListOf<String>()

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        if (request.url.encodedPath == "/oauth2/revoke") {
            val body = request.body as FormBody
            revoked += (0 until body.size).first { body.name(it) == "token" }.let(body::value)
        }
        val (code, body) = when (request.url.encodedPath) {
            "/oauth2/validate" -> {
                val code = if (token in validate) validate[token] ?: throw IOException("offline") else 401
                val name = token.substringBefore('-')
                code to """{"login":"$name","user_id":"id-$name","client_id":"","scopes":[],"expires_in":0}"""
            }
            "/oauth2/token" -> refreshAnswer to """{"access_token":"lesh-renewed","expires_in":14400}"""
            "/oauth2/revoke" -> revokeAnswer to ""
            "/helix/users" -> {
                val users = request.url.queryParameterValues("login").joinToString(",") {
                    """{"id":"id-$it","login":"$it","display_name":"$it","profile_image_url":"https://example.org/$it.png"}"""
                }
                200 to """{"data":[$users]}"""
            }
            else -> 200 to """{"data":[]}"""
        }
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(code).message("")
            .body(body.toResponseBody("application/json".toMediaType())).build()
    }.build()

    private fun repository() = AuthRepository(
        store,
        http,
        encrypt = { "enc:$it" },
        decrypt = { if (it.startsWith("enc:")) Decrypted.Plain(it.removePrefix("enc:")) else Decrypted.Lost },
        clearWebSession = {},
    ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }

    /** Logged in to the accounts named before the dash of each token, the last one active. */
    private suspend fun loggedIn(vararg tokens: String): AuthRepository = repository().also { auth ->
        auth.restore()
        tokens.forEach {
            validate[it] = 200
            assertTrue(auth.addToken(it).isSuccess)
        }
    }

    /** What the next start of the app finds. */
    private suspend fun restarted() = repository().also { it.restore() }

    private val noCleanup = object : AccountBound {
        override fun leave() = Unit
        override fun enter(userId: String?, loads: kotlinx.coroutines.CoroutineScope) = Unit
        override fun loadFor(userId: String, loads: kotlinx.coroutines.CoroutineScope) = Unit
        override fun loggedOut() = Unit
        override suspend fun forget(userIds: Set<String>) = true
        override suspend fun adoptOwnerless(userIds: List<String>) = Unit
    }

    private fun productionRepository(file: MemoryStore): AuthRepository {
        val keeping = KeepingStore("auth", file, UnsavedChanges())
        return AuthRepository(
            keeping,
            http,
            encrypt = { "enc:$it" },
            decrypt = { if (it.startsWith("enc:")) Decrypted.Plain(it.removePrefix("enc:")) else Decrypted.Lost },
            clearWebSession = {},
            writeSaved = keeping::updateSaved,
        ).also { auth -> auth.helix = HelixApi(http) { auth.freshToken() } }
    }

    @Test
    fun tokenRefreshDoesNotWaitForRepositoryDeletion() = runBlocking {
        refreshAnswer = 200
        store.edit {
            it[ACCOUNTS] = AccountStore.encode(
                listOf(
                    StoredAccount("other", "id-other", "enc:other-1", refreshToken = "enc:r", expiresAt = 0),
                    StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = 0),
                ),
            )
            it[ACTIVE] = "id-other"
        }
        val auth = restarted()
        auth.remove("id-lesh")
        val deleting = CompletableDeferred<Unit>()
        val openDeletion = CompletableDeferred<Unit>()
        val bound = object : AccountBound by noCleanup {
            override suspend fun forget(userIds: Set<String>): Boolean {
                deleting.complete(Unit)
                openDeletion.await()
                return true
            }
        }
        val deletion = launch { auth.deleteRemoved(setOf("id-lesh"), bound) }
        withTimeout(5_000) { deleting.await() }

        withTimeout(5_000) { auth.refresh() }

        assertEquals("lesh-renewed", auth.token)
        openDeletion.complete(Unit)
        withTimeout(5_000) { deletion.join() }
    }

    @Test
    fun aLoginTwitchEndedKeepsTheAccountsData() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = 401

        assertFalse(auth.refresh())
        assertEquals(AuthState.LoggedOut, auth.state.value)
        assertEquals(listOf("lesh"), auth.ended.value.map { it.login })
        assertTrue("the login screen says why it is back", auth.sessionExpired.value)

        val next = restarted()
        assertEquals(listOf("id-lesh"), next.knownUserIds.value)
        assertEquals(emptySet<String>(), next.removed.value)
        assertTrue(next.sessionExpired.value)
    }

    @Test
    fun anEndedLoginHandsOverToTheOtherAccount() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        val told = mutableListOf<Pair<String, String?>>()
        val listening = launch(start = CoroutineStart.UNDISPATCHED) {
            auth.loginEnded.collect { told += it.login to auth.account?.login }
        }
        validate["lesh-1"] = 401

        assertFalse(auth.refresh())
        assertEquals("leshbot", auth.account?.login)
        assertEquals(listOf("id-leshbot", "id-lesh"), auth.knownUserIds.value)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertFalse("the login screen does not show", auth.sessionExpired.value)
        yield()
        assertEquals(listOf<Pair<String, String?>>("lesh" to "leshbot"), told)
        listening.cancel()
    }

    /** Ended in the background, the user is told when the app is opened, also after a restart. */
    @Test
    fun anEndedLoginIsToldOnce() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        validate["lesh-1"] = 401
        auth.refresh()
        assertEquals(listOf(false), restarted().ended.value.map { it.seen })

        auth.markEndedSeen("id-lesh")
        assertEquals(listOf(true), restarted().ended.value.map { it.seen })
    }

    @Test
    fun loggingInAgainBringsTheAccountBack() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = 401
        auth.refresh()

        validate["lesh-2"] = 200
        assertTrue(auth.addToken("lesh-2").isSuccess)
        assertEquals("id-lesh", auth.account?.userId)
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)
        assertEquals(emptySet<String>(), auth.removed.value)
    }

    /** The login page closes as soon as the account is there, and its coroutines end with it. */
    @Test
    fun aLoginLoadsTheProfileEvenIfItsPageIsGone() = runBlocking {
        val auth = repository().also { it.restore() }
        validate["lesh-1"] = 200
        val page = launch { auth.addToken("lesh-1") }
        auth.state.first { it is AuthState.LoggedIn }
        page.cancelAndJoin()
        assertEquals("https://example.org/lesh.png", auth.account?.avatarUrl)
    }

    /** Chat can refuse a login that still works. */
    @Test
    fun aLoginTwitchStillAcceptsStays() = runBlocking {
        val auth = loggedIn("lesh-1")
        assertTrue(auth.refresh())
        assertEquals("lesh-1", auth.token)
    }

    @Test
    fun noAnswerIsNoRefusal() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = null
        assertTrue(auth.refresh())
        validate["lesh-1"] = 503
        assertTrue(auth.refresh())
        assertEquals("lesh-1", auth.token)
    }

    @Test
    fun aRefusedRefreshTokenEndsTheLoginOnlyWithTheTokenItself() = runBlocking {
        store.edit {
            it[ACCOUNTS] = AccountStore.encode(
                listOf(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = Long.MAX_VALUE)),
            )
        }
        validate["lesh-1"] = 200
        val auth = restarted()
        assertTrue(auth.refresh())
        assertEquals("lesh-1", auth.token)

        refreshAnswer = 200
        assertTrue(auth.refresh())
        assertEquals("lesh-renewed", auth.token)

        refreshAnswer = 400
        assertFalse(auth.refresh())
        assertEquals(listOf("id-lesh"), auth.ended.value.map { it.userId })
    }

    @Test
    fun loggingOutHandsTheAccountsDataOverForDeletion() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        auth.logout()
        assertEquals("leshbot", auth.account?.login)
        assertEquals(listOf("id-leshbot"), auth.knownUserIds.value)
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)

        // Ended in between, the app still has to delete it.
        val next = restarted()
        assertEquals(setOf("id-lesh"), next.removed.value)
        next.deleteRemoved(setOf("id-lesh"), noCleanup)
        assertEquals(emptySet<String>(), restarted().removed.value)
    }

    @Test
    fun anEndedLoginCanBeRemoved() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-1"] = 401
        auth.refresh()

        auth.remove("id-lesh")
        assertEquals(emptyList<EndedLogin>(), auth.ended.value)
        assertEquals(setOf("id-lesh"), auth.removed.value)
        assertEquals(emptyList<String>(), auth.knownUserIds.value)
        assertFalse(auth.sessionExpired.value)
    }

    @Test
    fun anUnreadableAccountListDeletesNothing() = runBlocking {
        store.edit { it[ACCOUNTS] = "[{\"login\":\"lesh\"" }
        val auth = restarted()
        assertEquals(AuthState.LoggedOut, auth.state.value)
        assertEquals(emptySet<String>(), auth.removed.value)

        // Not even with the login that follows.
        validate["leshbot-1"] = 200
        auth.addToken("leshbot-1")
        assertEquals(emptySet<String>(), auth.removed.value)
    }

    /** A lost key cannot be told from a login that ended: the user has to log in again. */
    @Test
    fun anAccountWhoseTokenIsLostCountsAsEnded() = runBlocking {
        store.edit { it[ACCOUNTS] = AccountStore.encode(listOf(StoredAccount("lesh", "id-lesh", "written with a lost key"))) }
        assertEquals(listOf("id-lesh"), restarted().ended.value.map { it.userId })
        assertEquals("stored, not found anew", listOf("id-lesh"), restarted().ended.value.map { it.userId })
    }

    @Test
    fun removalAndItsRevokeSurviveRestartTogether() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        revokeAnswer = 503

        auth.remove("id-lesh")

        assertEquals(listOf("lesh-1"), revoked)
        val next = restarted()
        assertEquals(listOf("id-leshbot"), next.knownUserIds.value)
        assertEquals(setOf("id-lesh"), next.removed.value)
        assertEquals(listOf("enc:lesh-1"), AccountStore.decodeQueue(store.data.first()[REVOKE]))
    }

    @Test
    fun aFailedRemovalKeepsTheAccountAndDoesNotRevoke() = runBlocking {
        val auth = loggedIn("leshbot-1", "lesh-1")
        store.failNext = true

        assertTrue(runCatchingCancellable { auth.remove("id-lesh") }.exceptionOrNull() is IOException)

        assertEquals("lesh", auth.account?.login)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertEquals(emptyList<String>(), revoked)
        val next = restarted()
        assertEquals("id-lesh", next.account?.userId)
        assertEquals(emptySet<String>(), next.removed.value)
        assertEquals(null, store.data.first()[REVOKE])
    }

    @Test
    fun replacementAndItsOldTokenRevokeSurviveRestartTogether() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-2"] = 200
        revokeAnswer = 503

        assertTrue(auth.addToken("lesh-2").isSuccess)

        assertEquals(listOf("lesh-1"), revoked)
        val next = restarted()
        assertEquals("lesh-2", next.token)
        assertEquals(listOf("enc:lesh-1"), AccountStore.decodeQueue(store.data.first()[REVOKE]))
    }

    @Test
    fun aFailedReplacementKeepsTheOldTokenAndDoesNotRevoke() = runBlocking {
        val auth = loggedIn("lesh-1")
        validate["lesh-2"] = 200
        store.failNext = true

        assertTrue(auth.addToken("lesh-2").isFailure)

        assertEquals("lesh-1", auth.token)
        assertEquals(emptyList<String>(), revoked)
        val next = restarted()
        assertEquals("lesh-1", next.token)
        assertEquals(null, store.data.first()[REVOKE])
    }

    @Test
    fun aFailedKeepingStoreRemovalDoesNotPublishOrRevoke() = runBlocking {
        val file = MemoryStore()
        val auth = productionRepository(file)
        auth.restore()
        validate["lesh-1"] = 200
        assertTrue(auth.addToken("lesh-1").isSuccess)
        file.full = true

        assertTrue(runCatchingCancellable { auth.remove("id-lesh") }.exceptionOrNull() is IOException)

        assertEquals("lesh-1", auth.token)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertEquals(emptyList<String>(), revoked)
        assertEquals("lesh", file.data.first()[ACCOUNTS]?.let { AccountStore.decode(it).single().login })
        assertEquals(null, file.data.first()[REVOKE])
    }

    @Test
    fun loggingInAgainCancelsItsPendingDeletion() = runBlocking {
        val auth = loggedIn("lesh-1")
        auth.remove("id-lesh")
        assertEquals(setOf("id-lesh"), auth.removed.value)

        validate["lesh-2"] = 200
        assertTrue(auth.addToken("lesh-2").isSuccess)

        assertEquals("lesh-2", auth.token)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertEquals(emptySet<String>(), restarted().removed.value)
    }

    @Test
    fun aLateDeletionAnswerDoesNotClearANewerLogin() = runBlocking {
        val auth = loggedIn("lesh-1")
        auth.remove("id-lesh")
        validate["lesh-2"] = 200
        assertTrue(auth.addToken("lesh-2").isSuccess)

        auth.deleteRemoved(setOf("id-lesh"), noCleanup)

        assertEquals("lesh-2", auth.token)
        assertEquals(emptySet<String>(), auth.removed.value)
        assertEquals("lesh-2", restarted().token)
    }

    @Test
    fun aRenewedTokenIsNotRevoked() = runBlocking {
        refreshAnswer = 200
        store.edit {
            it[ACCOUNTS] = AccountStore.encode(
                listOf(StoredAccount("lesh", "id-lesh", "enc:lesh-1", refreshToken = "enc:r", expiresAt = 0)),
            )
        }

        val auth = restarted()

        assertEquals("lesh-renewed", auth.token)
        assertEquals(emptyList<String>(), revoked)
        assertEquals(null, store.data.first()[REVOKE])
    }

    private companion object {
        val ACCOUNTS = stringPreferencesKey("accounts")
        val ACTIVE = stringPreferencesKey("active_account")
        val REVOKE = stringPreferencesKey("revoke")
    }
}
