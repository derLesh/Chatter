package me.lesh.chatter.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.emotes.ChannelEmoteSet
import me.lesh.chatter.emotes.EmoteAccess
import me.lesh.chatter.emotes.EmoteButton
import me.lesh.chatter.emotes.EmoteEditOutcome
import me.lesh.chatter.emotes.EmoteSetChoice
import me.lesh.chatter.emotes.SevenTvEditor
import me.lesh.chatter.net.SevenTvLoginStart
import me.lesh.chatter.ui.pill.PillTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException

/** Changing 7TV emotes, and the 7TV login a change can need first, for the account it was started for. */
@OptIn(ExperimentalCoroutinesApi::class)
class SevenTvEditsTest {
    private val account = MutableStateFlow<String?>("lesh")

    /** Every change asked of 7TV, as "<what> <name> as <account>". */
    private val asked = mutableListOf<String>()
    private val told = mutableListOf<UiMessage>()

    private class FakeEditor : SevenTvEditor {
        var outcome = EmoteEditOutcome.Done
        var loginStarts = 0
        var loginStart: CompletableDeferred<SevenTvLoginStart>? = null
        var loginWorks = true
        var asked: MutableList<String> = mutableListOf()

        override val loggedIn: StateFlow<Boolean> = MutableStateFlow(false)
        override suspend fun button(channel: String, sourceRoomId: String?, emoteId: String) = EmoteButton.Hidden
        override suspend fun access(channel: String, emoteId: String, shownName: String, fresh: Boolean): EmoteAccess? = null
        override suspend fun sets(channel: String, emoteId: String, name: String): List<EmoteSetChoice>? = null

        override suspend fun activateSet(channel: String, setId: String, account: String?) =
            outcome.also { asked += "switch $setId as $account" }

        override suspend fun add(
            channel: String,
            sourceRoomId: String?,
            setId: String?,
            wasActive: Boolean,
            emoteId: String,
            name: String,
            account: String?,
        ) = outcome.also { asked += "add $name as $account" }

        override suspend fun rename(channel: String, setId: String, emoteId: String, name: String, newName: String, account: String?) =
            outcome.also { asked += "rename $name as $account" }

        override suspend fun remove(channel: String, setId: String, emoteId: String, name: String, account: String?) =
            outcome.also { asked += "remove $name as $account" }

        override suspend fun startLogin(): SevenTvLoginStart {
            loginStarts++
            return loginStart?.await() ?: SevenTvLoginStart("https://7tv.app/login", "verifier")
        }

        override suspend fun finishLogin(start: SevenTvLoginStart, code: String, account: String) = loginWorks

        override fun logout() = Unit
    }

    private val editor = FakeEditor().also { it.asked = asked }

    private fun TestScope.edits() =
        SevenTvEdits(editor, account, MutableStateFlow(0), backgroundScope) { told += it }

    private fun add(name: String, quiet: Boolean = false, set: EmoteSetChoice? = null) =
        PendingEmoteEdit.Add("chan", null, set, "id-$name", name, account.value, quiet)

    @Test
    fun aChangeThatNeedsTheLoginAsksForItAndIsMadeOnceItIsDone() = runTest {
        val edits = edits()
        editor.outcome = EmoteEditOutcome.NeedsLogin
        val edit = add("Pog")
        edits.edit(edit)
        assertEquals(edit, edits.askLogin.value)
        assertEquals(emptyList<UiMessage>(), told)

        edits.openLogin(edits.askLogin.value)
        runCurrent()
        assertNull("the question goes once the page opens", edits.askLogin.value)
        assertEquals("lesh", edits.loginPage.value?.account)

        editor.outcome = EmoteEditOutcome.Done
        edits.finishLogin(CALLBACK)
        runCurrent()
        assertNull(edits.loginPage.value)
        assertEquals(listOf("add Pog as lesh", "add Pog as lesh"), asked)
        assertEquals(listOf(UiMessage(R.string.seventv_added_to_channel, "Pog", tone = PillTone.Success)), told)
    }

    @Test
    fun switchingSetsOpensTheLoginWithoutAsking() = runTest {
        val edits = edits()
        editor.outcome = EmoteEditOutcome.NeedsLogin
        val switch = PendingEmoteEdit.SwitchSet("chan", ChannelEmoteSet("set", "Set", active = false), "lesh")
        edits.edit(switch)
        runCurrent()

        assertNull(edits.askLogin.value)
        assertEquals(switch, edits.loginPage.value?.then)
    }

    @Test
    fun aSetSwitchedAfterTheLoginIsPassedOn() = runTest {
        val edits = edits()
        val switched = mutableListOf<PendingEmoteEdit.SwitchSet>()
        backgroundScope.launch { edits.switchedSets.collect { switched += it } }
        editor.outcome = EmoteEditOutcome.NeedsLogin
        val switch = PendingEmoteEdit.SwitchSet("chan", ChannelEmoteSet("set", "Set", active = false), "lesh")
        edits.edit(switch)
        runCurrent()
        assertEquals(emptyList<PendingEmoteEdit.SwitchSet>(), switched)
        editor.outcome = EmoteEditOutcome.Done
        edits.edit(switch)
        runCurrent()
        assertEquals(listOf(switch), switched)
    }

    @Test
    fun aSecondTapWhileTheLoginStartsOpensNoSecondPage() = runTest {
        val edits = edits()
        editor.loginStart = CompletableDeferred()
        edits.openLogin()
        runCurrent()
        edits.openLogin()
        runCurrent()

        editor.loginStart?.complete(SevenTvLoginStart("https://7tv.app/login", "verifier"))
        runCurrent()
        edits.openLogin()
        runCurrent()
        assertEquals(1, editor.loginStarts)
    }

    @Test
    fun anotherAccountWhileTheLoginStartsGetsNoPage() = runTest {
        val edits = edits()
        editor.loginStart = CompletableDeferred()
        edits.openLogin()
        runCurrent()

        account.value = "other"
        editor.loginStart?.complete(SevenTvLoginStart("https://7tv.app/login", "verifier"))
        runCurrent()
        assertNull(edits.loginPage.value)
    }

    @Test
    fun aGuestCannotLogIn() = runTest {
        val edits = edits()
        account.value = null
        edits.openLogin()
        runCurrent()
        assertEquals(0, editor.loginStarts)
    }

    @Test
    fun theWaitingChangeIsOnlyMadeForTheAccountItWasTappedFor() = runTest {
        val edits = edits()
        edits.openLogin(add("Pog").copy(account = "other"))
        runCurrent()
        edits.finishLogin(CALLBACK)
        runCurrent()
        assertEquals(emptyList<String>(), asked)
    }

    @Test
    fun aLoginThatFailsSaysSo() = runTest {
        val edits = edits()
        edits.openLogin(add("Pog"))
        runCurrent()
        edits.finishLogin("https://7tv.app/login/callback?platform=twitch&error=access_denied")
        runCurrent()

        editor.loginStart = CompletableDeferred<SevenTvLoginStart>().also { it.completeExceptionally(IOException("offline")) }
        edits.openLogin()
        runCurrent()

        assertEquals(emptyList<String>(), asked)
        assertEquals(List(2) { UiMessage(R.string.seventv_login_failed) }, told)
    }

    @Test
    fun eachOutcomeHasItsMessage() = runTest {
        val edits = edits()
        edits.edit(add("Quiet", quiet = true))
        edits.edit(add("Other", set = EmoteSetChoice("set", "Set", active = false, hasEmote = false)))
        editor.outcome = EmoteEditOutcome.NameTaken
        edits.edit(PendingEmoteEdit.Rename("chan", "set", "id", "Old", "New", "lesh"))
        editor.outcome = EmoteEditOutcome.Failed
        edits.edit(PendingEmoteEdit.Remove("chan", "set", "id", "Gone", "lesh"))
        editor.outcome = EmoteEditOutcome.SetSwitched
        edits.edit(add("Late"))

        assertEquals(
            listOf(
                UiMessage(R.string.seventv_added_to_set, "Set", tone = PillTone.Success),
                UiMessage(R.string.seventv_name_taken, "New"),
                UiMessage(R.string.seventv_remove_failed, "Gone"),
                UiMessage(R.string.seventv_set_switched, tone = PillTone.Warning),
            ),
            told,
        )
    }

    private companion object {
        const val CALLBACK = "https://7tv.app/login/callback?platform=twitch&code=abc"
    }
}
