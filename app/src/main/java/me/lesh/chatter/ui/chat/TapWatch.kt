package me.lesh.chatter.ui.chat

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced

/**
 * Tells something deep inside, such as the input's menu, where a gesture starts anywhere in a
 * [TapWatchHost], without taking the touch: the chat below still scrolls and its messages still
 * open. Compose gives a touch to the topmost thing under it only, so a layer over the chat would
 * keep it from the chat.
 */
class TapWatch internal constructor() {
    /** Called with where a gesture's first finger goes down, in the window. One at a time: only one input is open per window. */
    internal var onDown: ((Offset) -> Unit)? = null
}

val LocalTapWatch = staticCompositionLocalOf<TapWatch?> { null }

/**
 * Watches [content] for [LocalTapWatch]. A window of its own, such as a bottom sheet, needs its own
 * host: the touches there never reach the activity's.
 */
@Composable
fun TapWatchHost(content: @Composable () -> Unit) {
    val watch = remember { TapWatch() }
    val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Box(
        Modifier
            .onPlaced { placed[0] = it }
            // Always attached: taken off while a finger is down, it would cancel the chat's gesture
            // that closed the menu.
            .pointerInput(watch) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val onDown = watch.onDown ?: return@awaitEachGesture
                    placed[0]?.takeIf { it.isAttached }?.let { onDown(it.localToWindow(down.position)) }
                }
            },
        propagateMinConstraints = true,
    ) {
        CompositionLocalProvider(LocalTapWatch provides watch, content)
    }
}
