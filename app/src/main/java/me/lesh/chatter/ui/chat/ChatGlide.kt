package me.lesh.chatter.ui.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Lets the chat glide up when a message arrives. The rows are laid out in their new places at once,
 * and the whole list is drawn further down, by less in every frame. So a frame costs neither
 * composing nor measuring, however many rows there are, and no row can move on its own.
 */
internal class ChatGlide(private val list: LazyListState, private val scope: CoroutineScope, private val frames: GlideFrames?) {
    private val way = GlideWay()

    /** [way] in whole pixels, as text between two of them is blurred. */
    private var shift by mutableIntStateOf(0)
    private var held by mutableStateOf(false)
    private var newestBefore: Any? = null

    /** How much taller than it looks the list was measured last. */
    var extraHeight = 0
        private set
    private var job: Job? = null

    /** The next layout has new messages below the one with the key [newestBefore]. */
    fun startFrom(newestBefore: Any?) {
        if (scope.coroutineContext[MotionDurationScale]?.scaleFactor != 0f) this.newestBefore = newestBefore
    }

    /** At once in its place, and no taller than it looks, for a jump that depends on the height. */
    fun end() {
        way.end()
        shift = 0
    }

    val modifier = Modifier
        .pointerInput(Unit) {
            // Stops under a finger, or a tap would miss the row it was meant for.
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                held = true
                try {
                    do { val event = awaitPointerEvent(PointerEventPass.Initial) } while (event.changes.any { it.pressed })
                } finally {
                    held = false
                }
            }
        }
        .clipToBounds()
        .layout { measurable, constraints ->
            val height = constraints.maxHeight
            // Taller by what it is drawn further down, for the rows still on their way out at the top.
            fun measure(): Placeable {
                extraHeight = way.left()
                return measurable.measure(constraints.copy(minHeight = height + extraHeight, maxHeight = height + extraHeight))
            }
            var rows = measure()
            val arrived = Snapshot.withoutReadObservation { takeArrivedHeight() }
            if (arrived > 0) {
                // Further than the chat is tall nobody can follow, as after a finger rested on it.
                if (way.left() + arrived <= height) way.lengthen(arrived) else way.end()
                shift = way.left()
                rows = measure()
                run()
            }
            layout(rows.width, height) {
                rows.placeWithLayer(0, height - rows.height) { translationY = shift.toFloat() }
            }
        }

    private fun takeArrivedHeight(): Int {
        val key = newestBefore ?: return 0
        newestBefore = null
        return list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset ?: 0
    }

    private fun run() {
        // In a busy chat one message follows the other, and the list never comes to rest.
        frames?.stop()
        if (way.left() > 0) frames?.start()
        if (job?.isActive == true) return
        var last = System.nanoTime()
        job = scope.launch {
            val slower = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
            while (way.left() > 0) {
                if (held) {
                    snapshotFlow { held }.first { !it }
                    last = System.nanoTime()
                    // The finger scrolled up: what is left becomes part of that, or the text being
                    // read would slide away now.
                    if (list.canScrollBackward) {
                        val left = way.left()
                        end()
                        list.dispatchRawDelta(left.toFloat())
                        break
                    }
                }
                withFrameNanos { now ->
                    way.pass((now - last).coerceAtLeast(0) / 1e9f / slower)
                    last = now
                    shift = way.left()
                }
            }
        }.apply { invokeOnCompletion { frames?.stop() } }
    }
}

/**
 * How far the chat still has to glide. It slows down towards the end, and a message that comes on
 * the way lengthens it without a jolt, as the speed stays. After a late frame it is where it would
 * have been anyway.
 */
internal class GlideWay {
    private var pixels = 0f
    private var speed = 0f

    fun left(): Int = pixels.roundToInt()

    fun lengthen(by: Int) {
        pixels += by
    }

    /** A spring that does not swing, worked out for any length of frame. */
    fun pass(seconds: Float) {
        val pull = speed + STIFFNESS * pixels
        val rest = exp(-STIFFNESS * seconds)
        pixels = (pixels + pull * seconds) * rest
        speed = (speed - STIFFNESS * pull * seconds) * rest
        if (pixels < 1f) end()
    }

    fun end() {
        pixels = 0f
        speed = 0f
    }

    private companion object {
        /** A row of text is in place after about 100 ms. */
        const val STIFFNESS = 55f
    }
}
