package me.lesh.chatter.ui.chat

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OpeningRowsTest {
    private val frames = BroadcastFrameClock()
    private val scope = CoroutineScope(Dispatchers.Unconfined + frames)
    private var count by mutableIntStateOf(0)
    private var laidOut by mutableIntStateOf(0)
    private var allNeeded by mutableStateOf(false)
    private val rowsOnScreen = 20
    private var frameNanos = 8_300_000L
    private var time = 0L
    private val rows = OpeningRows(all = false)

    @After
    fun stop() = scope.cancel()

    private fun open(messages: Int) {
        count = messages
        layOut()
        scope.launch { rows.fill({ count }, { laidOut }, { laidOut > rowsOnScreen }, { allNeeded }) }
    }

    private fun layOut() {
        laidOut = rows.of(count)
        Snapshot.sendApplyNotifications()
    }

    /** What the list shows after each of the next [times] frames. */
    private fun framesOf(times: Int): List<Int> = List(times) {
        time += frameNanos
        frames.sendFrame(time)
        layOut()
        laidOut
    }

    @Test
    fun `fills the screen from the newest message up and then has them all`() {
        open(500)
        assertEquals(4, laidOut)
        val shown = framesOf(10)
        assertEquals(shown.sorted(), shown)
        assertTrue("$shown", shown.first() < rowsOnScreen)
        assertEquals(500, shown.last())
    }

    @Test
    fun `a page that opens empty fills up just as slowly once its messages come`() {
        open(0)
        framesOf(1)
        assertFalse(frames.hasAwaiters)
        count = 500
        layOut()
        assertEquals(4, laidOut)
        assertTrue(framesOf(1).single() < rowsOnScreen)
        assertEquals(500, framesOf(10).last())
    }

    @Test
    fun `half the frame rate takes no longer to fill the screen`() {
        frameNanos = 16_700_000
        open(500)
        assertEquals(500, framesOf(5).last())
    }

    @Test
    fun `a short chat asks for no more frames and fills up slowly with its history`() {
        open(3)
        framesOf(3)
        assertFalse(frames.hasAwaiters)
        count = 5
        layOut()
        assertEquals(5, laidOut)
        count = 500
        layOut()
        assertTrue("$laidOut", laidOut < rowsOnScreen)
        assertEquals(500, framesOf(10).last())
    }

    @Test
    fun `a page not laid out yet asks for no frames`() {
        open(500)
        repeat(2) {
            frames.sendFrame(it.toLong())
            Snapshot.sendApplyNotifications()
        }
        assertFalse(frames.hasAwaiters)
        layOut()
        assertTrue(frames.hasAwaiters)
    }

    @Test
    fun `a chat that is touched or comes to rest has every row in the next frame`() {
        open(500)
        framesOf(1)
        allNeeded = true
        assertEquals(500, framesOf(1).single())
    }

    @Test
    fun `an empty page that came to rest shows its messages at once`() {
        open(0)
        framesOf(1)
        allNeeded = true
        Snapshot.sendApplyNotifications()
        count = 500
        layOut()
        assertEquals(500, laidOut)
    }

    @Test
    fun `a jump and a place further up have every row at once`() {
        open(500)
        rows.buildAll()
        assertEquals(500, rows.of(500))
        assertEquals(500, OpeningRows(all = true).of(500))
    }

    @Test
    fun `a row counts as offered once the list was laid out with it`() {
        assertFalse(rows.offered(row = 4, laidOut = 4))
        assertTrue(rows.offered(row = 3, laidOut = 4))
        rows.buildAll()
        assertTrue(rows.offered(row = 400, laidOut = 4))
    }
}
