package me.lesh.chatter.ui.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput

/** Lets a hold on any part of a message call [onHold]; see [holdAnywhere]. */
internal class HoldAnywhere(val onHold: () -> Unit) {
    var exemptFinger: PointerId? = null
}

/**
 * Has a hold on any part of a message count as one on the message. A link, an emote or a card takes
 * the whole touch but only knows a tap, and would do that once the finger lifts, however long it
 * rested. Goes inside the message's own clickable, which gets every touch that no part of it took.
 */
internal fun Modifier.holdAnywhere(holds: HoldAnywhere?, haptics: HapticFeedback?): Modifier = if (holds == null) this else pointerInput(holds, haptics) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        // Not taken by a part, it is the clickable's, and answering it here too would open the card twice.
        if (!down.isConsumed || down.id == holds.exemptFinger) return@awaitEachGesture
        val ended = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
            waitForUpOrCancellation(PointerEventPass.Initial)
            true
        } ?: false
        if (ended) return@awaitEachGesture
        holds.onHold()
        haptics?.performHapticFeedback(HapticFeedbackType.LongPress)
        // Before the part sees them, which drops its tap, and the list and a swipe stay out as well.
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            event.changes.forEach { it.consume() }
        } while (event.changes.any { it.pressed })
    }
}

/** For a part with a hold of its own, and for buttons that are not part of the message. */
internal fun Modifier.exemptFrom(holds: HoldAnywhere?): Modifier = if (holds == null) this else pointerInput(holds) {
    awaitEachGesture {
        holds.exemptFinger = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).id
    }
}
