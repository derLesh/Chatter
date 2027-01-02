package me.lesh.chatter.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.testing.MainDispatcher
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import java.io.IOException

/** What the user keeps on a person, and what they are told when it did not work. */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonActionsTest {
    @get:Rule
    val main = MainDispatcher()

    private val viewer = HelixUser("7", "viewer", "Viewer")
    private var twitchAnswers = true
    private var blockTaken = true
    private var room = true
    private var activeAccount: HelixApi? = HelixApi(OkHttpClient()) { null }
    private val blockedAs = mutableListOf<HelixApi>()
    private var whileLookingUp = {}
    private val blocks = mutableListOf<String>()
    private val told = mutableListOf<Int>()
    private val offers = mutableListOf<TakenBlock>()

    private fun TestScope.actions() = PersonActions(
        scope = backgroundScope,
        usersByLogin = { logins ->
            whileLookingUp()
            if (twitchAnswers) listOf(viewer).filter { it.login in logins } else throw IOException("offline")
        },
        asActiveAccount = { activeAccount },
        changeBlock = { user, blocked, api ->
            blocks += "${user.userId} $blocked"
            blockedAs += api
            blockTaken
        },
        keepNickname = { _, _ -> room },
        keepNote = { _, _ -> room },
        tell = { told += it.text },
        offerUndo = { offers += it },
    )

    @Test
    fun aTypedNameIsLookedUpBeforeItIsBlocked() = runTest {
        actions().blockByLogin(" @Viewer ")
        runCurrent()
        assertEquals(listOf("7 true"), blocks)
        assertEquals(emptyList<Int>(), told)
    }

    @Test
    fun aTypedNameIsBlockedAsTheAccountThatTypedIt() = runTest {
        val typedAs = activeAccount
        whileLookingUp = { activeAccount = HelixApi(OkHttpClient()) { null } }
        actions().blockByLogin("viewer")
        runCurrent()
        assertEquals(listOf(typedAs), blockedAs)
    }

    @Test
    fun saysWhenNobodyIsLoggedInToBlock() = runTest {
        activeAccount = null
        actions().setBlocked(viewer, blocked = true)
        runCurrent()
        assertEquals(emptyList<String>(), blocks)
        assertEquals(listOf(R.string.error_block_failed), told)
    }

    @Test
    fun aNameTwitchDoesNotKnowIsNotBlocked() = runTest {
        actions().blockByLogin("nobody")
        runCurrent()
        assertEquals(emptyList<String>(), blocks)
        assertEquals(listOf(R.string.error_user_unknown), told)
    }

    @Test
    fun saysWhenTwitchRefusesABlock() = runTest {
        blockTaken = false
        actions().setBlocked(viewer, blocked = false)
        runCurrent()
        assertEquals(listOf("7 false"), blocks)
        assertEquals(listOf(R.string.error_block_failed), told)
    }

    @Test
    fun offersToUndoABlockOnlyOnceTwitchTookIt() = runTest {
        val actions = actions()
        blockTaken = false
        actions.setBlocked(viewer, blocked = true)
        runCurrent()
        assertEquals(0, offers.size)

        blockTaken = true
        actions.setBlocked(viewer, blocked = true)
        runCurrent()
        assertEquals("viewer", offers.single().user.userLogin)
        assertEquals(false, offers.single().reporting)
    }

    @Test
    fun offersNothingForAnUnblock() = runTest {
        actions().setBlocked(viewer, blocked = false)
        runCurrent()
        assertEquals(listOf("7 false"), blocks)
        assertEquals(0, offers.size)
    }

    @Test
    fun aBlockWithAReportIsOfferedForTheWayBack() = runTest {
        actions().blockByLogin("viewer", reporting = true)
        runCurrent()
        assertEquals(true, offers.single().reporting)
    }

    @Test
    fun undoUnblocksAsTheAccountThatBlockedAndOffersNothingAgain() = runTest {
        val blockedFrom = activeAccount
        val actions = actions()
        actions.setBlocked(viewer, blocked = true)
        runCurrent()
        activeAccount = HelixApi(OkHttpClient()) { null }
        actions.undo(offers.single())
        runCurrent()
        assertEquals(listOf("7 true", "7 false"), blocks)
        assertEquals(listOf(blockedFrom, blockedFrom), blockedAs)
        assertEquals(1, offers.size)
    }

    @Test
    fun saysWhenTwitchRefusesTheUndo() = runTest {
        val actions = actions()
        actions.setBlocked(viewer, blocked = true)
        runCurrent()
        blockTaken = false
        actions.undo(offers.single())
        runCurrent()
        assertEquals(listOf(R.string.error_block_failed), told)
    }

    @Test
    fun saysWhenAListIsFull() = runTest {
        val actions = actions()
        actions.setNickname("viewer", "Vi")
        actions.setNote("viewer", "nice")
        runCurrent()
        assertEquals(emptyList<Int>(), told)
        room = false
        actions.setNickname("viewer", "Vi")
        actions.setNote("viewer", "nice")
        runCurrent()
        assertEquals(listOf(R.string.list_full, R.string.list_full), told)
    }

    @Test
    fun anUnknownNameIsToldFromNoAnswer() = runTest {
        val actions = actions()
        assertEquals(Result.success(null), actions.find("nobody"))
        twitchAnswers = false
        assertEquals(true, actions.find("viewer").isFailure)
        assertEquals(null, actions.profileOf("viewer"))
    }

    @Test
    fun aLookUpThatFailedIsNotAnUnknownName() = runTest {
        twitchAnswers = false
        actions().blockByLogin("viewer")
        runCurrent()
        assertEquals(emptyList<String>(), blocks)
        assertEquals(listOf(R.string.error_block_failed), told)
    }
}
