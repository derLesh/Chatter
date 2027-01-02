package me.lesh.chatter.ui.chat

import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sign

/** How far a message is pulled aside before letting go answers it. */
private val REPLY_PULL = 56.dp
/** How much of the finger's way the message still follows after that, so its text stays in view. */
private const val PULL_BEYOND = 0.15f
/** A thumb scrolls in an arc. Only a pull clearly more sideways than up or down is a swipe. */
private const val SIDEWAYS = 1.5f

/** Material's "reply" arrow as a path: a painter would cost every row a composition of its own. */
private val REPLY_ARROW by lazy {
    PathParser().parsePathString("M10,9V5l-7,7 7,7v-4.1c5,0 8.5,1.6 11,5.1 -1,-5 -4,-10 -11,-11z").toPath()
}
private const val REPLY_ARROW_VIEWPORT = 24f
private val REPLY_ARROW_SIZE = 20.dp

/**
 * Lets a message be pulled to either side, and calls [onReply] when it is let go far enough. The
 * arrow beside it turns from [near] to [far] there. A new [onReply] in every composition would
 * update every row.
 */
internal fun Modifier.swipeToReply(haptics: Boolean, near: Color, far: Color, onReply: () -> Unit): Modifier =
    this then SwipeToReplyElement(haptics, near, far, onReply)

private data class SwipeToReplyElement(
    private val haptics: Boolean,
    private val near: Color,
    private val far: Color,
    private val onReply: () -> Unit,
) : ModifierNodeElement<SwipeToReplyNode>() {
    override fun create() = SwipeToReplyNode(haptics, near, far, onReply)

    override fun update(node: SwipeToReplyNode) {
        node.haptics = haptics
        node.near = near
        node.far = far
        node.onReply = onReply
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "swipeToReply"
    }
}

/** A node rather than a composable modifier, so a row nobody swipes costs no coroutine scope. */
private class SwipeToReplyNode(
    var haptics: Boolean,
    var near: Color,
    var far: Color,
    var onReply: () -> Unit,
) : DelegatingNode(), DrawModifierNode, CompositionLocalConsumerModifierNode {
    private var shift by mutableFloatStateOf(0f)
    private var back: Job? = null

    init {
        delegate(SuspendingPointerInputModifierNode { awaitSwipes() })
    }

    private suspend fun PointerInputScope.awaitSwipes() = awaitEachGesture {
        val finger = awaitFirstDown(requireUnconsumed = false).id
        var pull = awaitSidewaysPull(finger) ?: return@awaitEachGesture
        val replyPull = REPLY_PULL.toPx()
        var replies = false
        fun follow() {
            val before = replies
            replies = abs(pull) >= replyPull
            if (replies && !before && haptics) {
                currentValueOf(LocalHapticFeedback).performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
            }
            shift = shownPull(pull, replyPull)
        }
        back?.cancel()
        try {
            follow()
            val letGo = dragWhole(finger) { x ->
                pull += x
                follow()
            }
            if (letGo && replies) onReply()
        } finally {
            if (isAttached) back = coroutineScope.launch { animate(shift, 0f) { value, _ -> shift = value } }
        }
    }

    /** A row kept for reuse gets no more frames to go back in. */
    override fun onDetach() = goBackAtOnce()

    override fun onReset() = goBackAtOnce()

    private fun goBackAtOnce() {
        back?.cancel()
        shift = 0f
    }

    override fun ContentDrawScope.draw() {
        val shift = shift
        if (shift == 0f) {
            drawContent()
            return
        }
        val progress = min(1f, abs(shift) / REPLY_PULL.toPx())
        drawReplyArrow(shift, progress, if (progress == 1f) far else near)
        translate(left = shift) { this@draw.drawContent() }
    }
}

/**
 * How far to the side [finger] is once it moves sideways, or null if its first movement goes up or
 * down, or something else takes it. Compose's own functions for this ask again after a movement that
 * was turned down, and would take the finger from a list that already scrolls with it.
 */
private suspend fun AwaitPointerEventScope.awaitSidewaysPull(finger: PointerId): Float? {
    val slop = viewConfiguration.touchSlop
    var way = Offset.Zero
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == finger } ?: return null
        if (change.isConsumed || !change.pressed) return null
        way += change.positionChange()
        if (way.getDistance() >= slop) {
            if (abs(way.x) <= abs(way.y) * SIDEWAYS) return null
            change.consume()
            return sign(way.x) * (abs(way.x) - slop).coerceAtLeast(0f)
        }
        awaitPointerEvent(PointerEventPass.Final)
        if (change.isConsumed) return null
    }
}

/**
 * Calls [onDrag] with every step of [finger] to the side, and returns whether it was let go rather
 * than taken away. It also takes the events in which the finger goes up or down or, unlike Compose's
 * drag, does not move at all: from the first one left over, the list takes the finger and jumps by
 * its whole way since it came down.
 */
private suspend fun AwaitPointerEventScope.dragWhole(finger: PointerId, onDrag: (x: Float) -> Unit): Boolean {
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == finger } ?: return false
        if (change.isConsumed) return false
        if (!change.pressed) return true
        onDrag(change.positionChange().x)
        change.consume()
    }
}

/** Where a message pulled by [pull] is drawn: under the finger up to [replyPull], then lagging behind it. */
private fun shownPull(pull: Float, replyPull: Float): Float {
    val beyond = (abs(pull) - replyPull).coerceAtLeast(0f)
    return sign(pull) * (min(abs(pull), replyPull) + beyond * PULL_BEYOND)
}

/** In the middle of the gap the message leaves, which is on its left or right. */
private fun DrawScope.drawReplyArrow(shift: Float, progress: Float, color: Color) {
    val arrow = min(REPLY_ARROW_SIZE.toPx(), size.height) * progress
    val middle = if (shift > 0) shift / 2 else size.width + shift / 2
    translate(middle - arrow / 2, (size.height - arrow) / 2) {
        scale(arrow / REPLY_ARROW_VIEWPORT, pivot = Offset.Zero) { drawPath(REPLY_ARROW, color, alpha = progress) }
    }
}
