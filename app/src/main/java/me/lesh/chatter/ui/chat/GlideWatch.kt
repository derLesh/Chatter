package me.lesh.chatter.ui.chat

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.debug.AppLog

/**
 * Pauses the glide on a phone where it stutters, judged from how it draws there rather than from
 * the phone's hardware. Kept in memory only, so the next start of the app tries again.
 */
class GlideWatch {
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused

    private var stutteredInARow = 0
    private var smooth = 0

    /** Nothing is measured any more once the glide is paused or has proved itself. */
    val watching: Boolean get() = !_paused.value && smooth < SMOOTH_ENOUGH

    /** A glide is over: [late] of its [frames] missed their deadline. */
    fun onGlide(frames: Int, late: Int) {
        if (frames == 0 || !watching) return
        if (late * 2 >= frames) {
            stutteredInARow++
        } else {
            // One smooth glide is enough to start over: a start or a sheet makes a few in a row late.
            stutteredInARow = 0
            smooth++
        }
        if (stutteredInARow == STUTTERED_TOO_OFTEN) {
            _paused.value = true
            AppLog.i("GlideWatch", "Glide paused: it stuttered $STUTTERED_TOO_OFTEN times in a row")
        }
    }

    fun tryAgain() {
        stutteredInARow = 0
        smooth = 0
        _paused.value = false
    }

    internal companion object {
        const val STUTTERED_TOO_OFTEN = 10
        const val SMOOTH_ENOUGH = 50
    }
}
