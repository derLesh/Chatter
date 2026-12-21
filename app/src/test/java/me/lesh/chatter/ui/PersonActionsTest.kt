package me.lesh.chatter.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.testing.MainDispatcher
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
    private val blocks = mutableListOf<String>()
    private val told = mutableListOf<Int>()

    private fun TestScope.actions() = PersonActions(
        scope = backgroundScope,
        usersByLogin = { logins -> if (twitchAnswers) listOf(viewer).filter { it.login in logins } else throw IOException("offline") },
        changeBlock = { user, blocked -> blocks += "${user.userId} $blocked"; blockTaken },
        keepNickname = { _, _ -> room },
        keepNote = { _, _ -> room },
        tell = { told += it.text },
    )

    @Test
    fun aTypedNameIsLookedUpBeforeItIsBlocked() = runTest {
        actions().blockByLogin(" @Viewer ")
        runCurrent()
        assertEquals(listOf("7 true"), blocks)
        assertEquals(emptyList<Int>(), told)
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
}
