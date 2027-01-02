package me.lesh.chatter.ui.chat

import android.view.accessibility.AccessibilityManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.onStart

const val DIM_AFTER_TOUCH_MS = 60_000L

/**
 * How much black lies over a dimmed chat. This much leaves a third of the light, and the text a
 * contrast of at least 4.5 to 1 in both themes; half would already take it below that.
 */
private const val DIMMED_BLACK = 0.4f

private const val DIMMING_MS = 1_500
private const val BRIGHTENING_MS = 150

/**
 * Whether the chat is dimmed: [DIM_AFTER_TOUCH_MS] after the last of the [touches], until the next one. Never
 * while [inUse], and the time starts again after that.
 */
fun dimWhileUntouched(touches: Flow<Unit>, inUse: Flow<Boolean>): Flow<Boolean> = channelFlow {
    inUse.distinctUntilChanged().collectLatest { used ->
        send(false)
        if (used) return@collectLatest
        touches.onStart { emit(Unit) }.collectLatest {
            send(false)
            delay(DIM_AFTER_TOUCH_MS)
            send(true)
        }
    }
}.distinctUntilChanged()

/**
 * Darkens the chat below it by [dimWhileUntouched]. A layer rather than the window's brightness: it
 * can never come out brighter than before, and leaves automatic brightness alone. It takes no
 * touches, so the one that brightens the chat also does what it hits, as on a screen Android dimmed.
 *
 * [writing] is read as state. Sheets, menus and images are windows of their own, which this layer
 * would not cover; while one is open, the chat's window has no focus and stays bright.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DimUntilTouched(touches: Flow<Unit>, writing: () -> Boolean) {
    val window = LocalWindowInfo.current
    // The layer would leave the keyboard bright beside a dark chat.
    val keyboardUp by rememberUpdatedState(WindowInsets.isImeVisible)
    val touchExploration by rememberTouchExploration()
    val currentWriting by rememberUpdatedState(writing)
    var dimmed by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, touches) {
        // Resumed, not started: a link's tab over the chat only pauses it.
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val inUse = snapshotFlow { !window.isWindowFocused || keyboardUp || touchExploration || currentWriting() }
            try {
                dimWhileUntouched(touches, inUse).collect { dimmed = it }
            } finally {
                dimmed = false
            }
        }
    }
    val black by animateFloatAsState(
        targetValue = if (dimmed) DIMMED_BLACK else 0f,
        animationSpec = tween(if (dimmed) DIMMING_MS else BRIGHTENING_MS),
        label = "dimmed",
    )
    Spacer(Modifier.fillMaxSize().drawBehind { if (black > 0f) drawRect(Color.Black, alpha = black) })
}

/** Whether TalkBack or the like reads the screen out: its gestures never arrive as touches. */
@Composable
private fun rememberTouchExploration(): State<Boolean> {
    val manager = LocalContext.current.getSystemService(AccessibilityManager::class.java)
    return produceState(manager.isTouchExplorationEnabled, manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { value = it }
        manager.addTouchExplorationStateChangeListener(listener)
        awaitDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
}
