package me.lesh.chatter.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.channels.BlockList
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How long the offer to undo a block stands. */
@OptIn(ExperimentalCoroutinesApi::class)
class BlockOfferTest {
    private val viewer = HelixBlockedUser("7", "viewer", "Viewer")
    private val troll = HelixBlockedUser("8", "troll", "Troll")
    private val blockList = MutableStateFlow(BlockList("1", listOf(viewer)))

    private fun offer(user: HelixBlockedUser = viewer) =
        BlockOffer(TakenBlock(user, HelixApi(OkHttpClient()) { null }, reporting = false), blockList)

    private fun TestScope.pillOf(offer: BlockOffer, inReach: Flow<Boolean> = flowOf(true)) =
        async { offer.whileOffered<Unit>(inReach) { awaitCancellation() } }.also { runCurrent() }

    @Test
    fun standsWhileThePersonIsBlocked() = runTest {
        val pill = pillOf(offer())
        blockList.value = BlockList("1", listOf(troll, viewer))
        runCurrent()
        assertTrue(pill.isActive)
        pill.cancel()
    }

    @Test
    fun isWithdrawnOnceThePersonIsUnblockedElsewhere() = runTest {
        val pill = pillOf(offer())
        blockList.value = BlockList("1", listOf(troll))
        runCurrent()
        assertNull(pill.await())
    }

    @Test
    fun isWithdrawnForAnotherAccountThatBlocksThePersonToo() = runTest {
        val pill = pillOf(offer())
        blockList.value = BlockList("2", listOf(viewer))
        runCurrent()
        assertNull(pill.await())
    }

    /** Twitch can answer after a switch; the list is the next account's then. */
    @Test
    fun aBlockOfAnAccountNoLongerActiveIsNotOffered() = runTest {
        blockList.value = BlockList("2", listOf(troll))
        assertTrue(pillOf(offer()).isCompleted)
    }

    @Test
    fun startsOverOnceItIsInReachAgain() = runTest {
        val inReach = MutableStateFlow(true)
        var shown = 0
        val pill = async {
            offer().whileOffered(inReach) {
                shown++
                if (shown == 1) awaitCancellation() else "tapped"
            }
        }
        runCurrent()
        inReach.value = false
        runCurrent()
        assertEquals(1, shown)
        inReach.value = true
        runCurrent()
        assertEquals("tapped", pill.await())
    }

    @Test
    fun isWithdrawnAlsoWhileOutOfReach() = runTest {
        val pill = pillOf(offer(), inReach = flowOf(false))
        blockList.value = BlockList("1")
        runCurrent()
        assertNull(pill.await())
    }

    @Test
    fun namesSomeoneWithoutADisplayNameByTheirLogin() {
        assertEquals("Viewer", offer().name)
        assertEquals("viewer", offer(viewer.copy(displayName = "")).name)
    }
}
