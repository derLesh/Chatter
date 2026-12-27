package me.lesh.chatter.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatGlideTest {
    private val way = GlideWay()

    @Test
    fun `a row is in place after about 100 ms, without swinging past it`() {
        way.lengthen(ROW)
        val left = List(8) { way.pass(FRAME); way.left() }
        assertEquals(left.sortedDescending(), left)
        assertTrue("$left", left[2] > 0)
        assertEquals(0, left.last())
    }

    @Test
    fun `late frames do not make it take longer`() {
        way.lengthen(ROW)
        val slow = GlideWay().apply { lengthen(ROW) }
        repeat(4) { way.pass(FRAME) }
        slow.pass(4 * FRAME)
        assertEquals(way.left().toFloat(), slow.left().toFloat(), 1f)
    }

    @Test
    fun `a message on the way lengthens it by its own height only`() {
        way.lengthen(ROW)
        repeat(3) { way.pass(FRAME) }
        val before = way.left()
        way.lengthen(ROW)
        assertEquals(before + ROW, way.left())
        val left = List(12) { way.pass(FRAME); way.left() }
        assertEquals(left.sortedDescending(), left)
        assertEquals(0, left.last())
    }

    private companion object {
        const val FRAME = 1 / 60f
        const val ROW = 53
    }
}
