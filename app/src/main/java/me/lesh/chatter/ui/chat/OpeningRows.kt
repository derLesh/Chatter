package me.lesh.chatter.ui.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first

/**
 * Builds a chat that slides in from its newest row up, a few rows in each frame until the screen is
 * full. A whole screen of rows takes the time of several frames, and in one of them the page would
 * stand still just as the finger starts to pull it in.
 *
 * Only the oldest rows are missing meanwhile, and rows count from the newest, so none of them moves
 * or changes its number.
 */
internal class OpeningRows(all: Boolean) {
    private var limit by mutableIntStateOf(if (all) ALL else FIRST)

    /** How many of [count] rows the list may show. */
    fun of(count: Int): Int = minOf(count, limit)

    /** For whatever goes to an older row. */
    fun buildAll() {
        limit = ALL
    }

    /** Whether the list had its chance to show [row], with [laidOut] rows in its last layout. */
    fun offered(row: Int, laidOut: Int): Boolean = limit == ALL || row < laidOut

    /**
     * Adds rows to the [laidOut] ones until the screen is full, and all of them at once as soon as
     * [allNeeded]: the chat came to rest, or a finger is on it.
     */
    suspend fun fill(count: () -> Int, laidOut: () -> Int, screenFull: () -> Boolean, allNeeded: () -> Boolean) {
        // A page built ahead is not laid out again until it comes into view, and an empty one waits for messages.
        fun canGrow() = count().let { it > 0 && it + STEP > limit && laidOut() >= of(it) }
        var frame = Long.MAX_VALUE
        while (limit != ALL) {
            val last = frame
            frame = withFrameNanos { it }
            if (!allNeeded() && !canGrow()) snapshotFlow { allNeeded() || canGrow() }.first { it }
            // Twice the rows at half the frame rate, or the page would stay half empty twice as long.
            if (allNeeded() || screenFull()) buildAll() else limit += if (frame - last > SLOW_FRAME_NANOS) 2 * STEP else STEP
        }
    }

    private companion object {
        const val ALL = Int.MAX_VALUE
        const val FIRST = 4
        const val STEP = 3
        /** Between the 8.3 ms of 120 Hz and the 16.7 ms of 60 Hz. */
        const val SLOW_FRAME_NANOS = 12_000_000L
    }
}
