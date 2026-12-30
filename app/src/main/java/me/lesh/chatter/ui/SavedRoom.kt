package me.lesh.chatter.ui

/**
 * The room all unsent texts of a window share in what Android keeps while it is in the background.
 * Leaving the app with more than Android takes in one call, about 500,000 characters with everything
 * else in it, closes it: https://developer.android.com/reference/android/os/TransactionTooLargeException
 */
internal class SavedRoom(private var left: Int = CHARS) {
    /** Whether [json], a text as it is saved, still fits; it has its room then. */
    fun take(json: String): Boolean {
        if (json.length > left) return false
        left -= json.length
        return true
    }

    companion object {
        /** A copied log of 200,000 characters fits, and as much again stays free for the rest of the window. */
        const val CHARS = 240_000
    }
}
