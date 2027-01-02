package me.lesh.chatter.emotes

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.auth.Decrypted
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.SevenTvApi
import me.lesh.chatter.net.SevenTvLoginStart
import me.lesh.chatter.testing.MemoryStore
import me.lesh.chatter.testing.answer
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real login, storage and edit paths, with 7TV's replies supplied by the test. */
@OptIn(ExperimentalCoroutinesApi::class)
class SevenTvLoginTest {
    private val store = MemoryStore()
    private val key = stringPreferencesKey("seventv_logins")
    private val active = MutableStateFlow<String?>("1")
    private val start = SevenTvLoginStart("", "")
    private val old = StoredSevenTvLogin("1", "ME", "enc:old")
    private val other = StoredSevenTvLogin("2", "OTHER", "enc:other")
    private val mutations = mutableListOf<String>()
    private val logout = CompletableDeferred<Unit>()
    private val ended = mutableListOf<String>()
    private var checks = 0
    private var reply = me("1")
    private var onCheck: () -> Unit = {}
    private var onSave: () -> Unit = {}

    private fun me(id: String) =
        """{"data":{"users":{"me":{"id":"ME","connections":[{"platform":"TWITCH","platformId":"$id"}]}}}}"""

    private val http = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val token = request.header("Authorization").orEmpty().substringAfter(' ')
        val body = Buffer().also { request.body?.writeTo(it) }.readUtf8()
        val answer = when {
            request.url.encodedPath.endsWith("/logout") -> {
                ended += token
                logout.complete(Unit)
                "{}"
            }
            request.url.encodedPath.endsWith("/finish") -> """{"token":"new"}"""
            "query Me " in body -> {
                checks++
                onCheck()
                reply
            }
            "mutation " in body -> {
                mutations += token
                """{"data":{}}"""
            }
            else -> """{"data":{"users":{"userByConnection":{"id":"OWNER","style":{"activeEmoteSetId":"SET"}}}}}"""
        }
        chain.answer(answer)
    }.build()

    private fun TestScope.editor() = SevenTvEditing(
        object : DataStore<Preferences> by store {
            override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
                store.updateData { before -> transform(before).also { onSave() } }
        },
        SevenTvApi(http), active, isActive = { active.value == it },
        channelId = { "1" }, loadedNames = { _, _ -> emptyList() }, scope = backgroundScope,
        encrypt = { "enc:$it" }, decrypt = { Decrypted.Plain(it.removePrefix("enc:")) },
    )

    private suspend fun save(vararg logins: StoredSevenTvLogin) {
        store.edit { it[key] = AppJson.encodeToString(logins.toList()) }
    }

    private suspend fun saved(): List<StoredSevenTvLogin> =
        store.data.first()[key]?.let { AppJson.decodeFromString(it) } ?: emptyList()

    private suspend fun SevenTvEditing.change() = activateSet("channel", "NEW", "1")

    @Test
    fun legacyLoginIsCheckedOnceEvenAcrossRestarts() = runTest {
        save(old)
        val editor = editor()
        runCurrent()
        assertEquals(EmoteEditOutcome.Done, editor.change())
        val restarted = editor()
        runCurrent()
        assertEquals(EmoteEditOutcome.Done, restarted.change())
        assertEquals(1, checks)
        assertEquals(listOf("old", "old"), mutations)
    }

    @Test
    fun wrongTwitchLoginLosesOnlyItsLocalEntry() = runTest {
        save(old, other)
        reply = me("2")
        val editor = editor()
        runCurrent()
        assertEquals(EmoteEditOutcome.NeedsLogin, editor.change())
        assertEquals(listOf(other), saved())
        assertTrue(mutations.isEmpty())
        assertTrue(ended.isEmpty())
    }

    @Test
    fun temporaryFailureBlocksEditingUntilVerificationSucceeds() = runTest {
        save(old)
        val editor = editor()
        runCurrent()
        reply = """{"data":null,"errors":[{"message":"busy","extensions":{"status":503}}]}"""
        assertEquals(EmoteEditOutcome.Failed, editor.change())
        assertEquals(listOf(old), saved())
        assertTrue(mutations.isEmpty())
        reply = me("1")
        assertEquals(EmoteEditOutcome.Done, editor.change())
        assertEquals(2, checks)
        assertEquals(listOf("old"), mutations)
    }

    @Test
    fun verificationCannotRemoveOrUseAReplacement() = runTest {
        val replacement = old.copy(token = "enc:replacement")
        for (id in listOf("1", "2")) {
            save(old)
            val editor = editor()
            runCurrent()
            reply = me(id)
            onCheck = { runBlocking { save(replacement) } }
            editor.change()
            assertEquals(listOf(replacement), saved())
            assertTrue(mutations.isEmpty())
            assertTrue(ended.isEmpty())
        }
    }

    @Test
    fun onlyExplicitRemovalEndsTheSessionEvenBeforeTheFirstRead() = runTest {
        save(old, other)
        active.value = null
        val editor = editor()
        editor.forget(setOf("2"))
        runCurrent()
        assertEquals(listOf(old), saved())
        logout.await()
        assertEquals(listOf("other"), ended)
        active.value = "1"
        runCurrent()
        assertTrue(editor.loggedIn.value)
    }

    @Test
    fun unreadableLoginsSurviveRemovalAndDoNotBreakLaterRemovals() = runTest {
        val editor = editor()
        store.edit { it[key] = "unreadable" }
        editor.forget(setOf("1"))
        assertEquals("unreadable", store.data.first()[key])
        assertTrue(ended.isEmpty())

        save(old, other)
        editor.forget(setOf("1"))
        assertEquals(listOf(other), saved())
        logout.await()
        assertEquals(listOf("old"), ended)
    }

    @Test
    fun removalWhileSigningInDiscardsTheNewSession() = runTest {
        save(other)
        val editor = editor()
        onCheck = {
            active.value = null
            runBlocking { editor.forget(setOf("1")) }
        }
        assertFalse(editor.finishLogin(start, "code", "1"))
        runCurrent()
        assertEquals(listOf(other), saved())
        logout.await()
        assertEquals(listOf("new"), ended)
    }

    @Test
    fun lateLoginCannotOverwriteANewerSession() = runTest {
        save(old)
        val replacement = old.copy(token = "enc:replacement", verified = true)
        val editor = editor()
        onCheck = { runBlocking { save(replacement) } }
        assertFalse(editor.finishLogin(start, "code", "1"))
        assertEquals(listOf(replacement), saved())
        logout.await()
        assertEquals(listOf("new"), ended)
    }

    @Test
    fun cancellationDuringCommitDoesNotEndTheStoredSessionOrRequireAnotherCheck() = runTest {
        val editor = editor()
        val login = launch {
            onSave = { coroutineContext.job.cancel() }
            editor.finishLogin(start, "code", "1")
        }
        login.join()
        onSave = {}
        runCurrent()
        assertTrue(login.isCancelled)
        assertEquals("enc:new", saved().single().token)
        assertTrue(ended.isEmpty())
        assertEquals(EmoteEditOutcome.Done, editor.change())
        assertEquals(1, checks)
        assertEquals(listOf("new"), mutations)
    }
}
