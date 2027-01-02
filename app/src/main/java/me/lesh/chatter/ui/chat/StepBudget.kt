package me.lesh.chatter.ui.chat

/**
 * How many different moving emotes [SharedEmotes] may step on the main thread. Counted in the time
 * the steps really take, so a slower phone or heavier emotes allow fewer.
 */
internal class StepBudget {
    /**
     * Main thread time an emote takes, in ms per second, as measured so far. Waking up for the steps
     * costs about as much as one more emote, hence the + 1 wherever this is used.
     */
    private var msPerEmote = FIRST_GUESS_MS
    private var spentNanos = 0L
    private var measuredSince = 0L

    /** The gap between starting and stopping keeps a chat near the limit from switching all the time. */
    fun fits(emotes: Int, stepping: Boolean): Boolean =
        (emotes + 1) * msPerEmote <= if (stepping) MAX_MS else MAX_MS * START_BELOW

    fun startMeasuring(nowMs: Long) {
        spentNanos = 0
        measuredSince = nowMs
    }

    /** Adds one step. True once a second if that second took too much. */
    fun isOverAfter(stepNanos: Long, nowMs: Long, steppedEmotes: () -> Int): Boolean {
        spentNanos += stepNanos
        val measuredMs = nowMs - measuredSince
        if (measuredMs < MEASURE_MS) return false
        val msPerSecond = spentNanos / 1_000f / measuredMs
        startMeasuring(nowMs)
        // Nothing was stepped for part of the time, so it says little about one emote.
        if (measuredMs > 2 * MEASURE_MS) return false
        val measured = msPerSecond / (steppedEmotes() + 1)
        // Up at once, or a chat too heavy would be started and stopped until this catches up.
        msPerEmote = if (measured > msPerEmote) measured else (msPerEmote + measured) / 2
        return msPerSecond > MAX_MS
    }

    companion object {
        /** In a second. With drawing the window and new messages, a third of the main thread. */
        const val MAX_MS = 220f
        const val START_BELOW = 0.8f
        const val MEASURE_MS = 1_000L

        /** As on a Pixel 6 Pro. */
        const val FIRST_GUESS_MS = 10f
    }
}
