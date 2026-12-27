package me.lesh.chatter.ui.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlideWatchTest {
    private val watch = GlideWatch()

    private fun stutter(times: Int) = repeat(times) { watch.onGlide(frames = 6, late = 3) }
    private fun smooth(times: Int) = repeat(times) { watch.onGlide(frames = 6, late = 2) }

    @Test
    fun `glides that stutter one after another pause it`() {
        stutter(GlideWatch.STUTTERED_TOO_OFTEN - 1)
        assertFalse(watch.paused.value)
        stutter(1)
        assertTrue(watch.paused.value)
        assertFalse(watch.watching)
    }

    @Test
    fun `stutters with a smooth glide in between do not add up`() {
        repeat(5) {
            stutter(GlideWatch.STUTTERED_TOO_OFTEN - 1)
            smooth(1)
        }
        assertFalse(watch.paused.value)
    }

    @Test
    fun `it stops watching once gliding has been smooth for a while`() {
        smooth(GlideWatch.SMOOTH_ENOUGH)
        assertFalse(watch.watching)
        stutter(GlideWatch.STUTTERED_TOO_OFTEN)
        assertFalse(watch.paused.value)
    }

    @Test
    fun `a glide without a frame says nothing`() {
        repeat(GlideWatch.STUTTERED_TOO_OFTEN) { watch.onGlide(frames = 0, late = 0) }
        assertFalse(watch.paused.value)
    }

    @Test
    fun `turning the switch off and on tries again`() {
        stutter(GlideWatch.STUTTERED_TOO_OFTEN)
        watch.tryAgain()
        assertFalse(watch.paused.value)
        assertTrue(watch.watching)
        stutter(GlideWatch.STUTTERED_TOO_OFTEN)
        assertTrue(watch.paused.value)
    }
}
