package me.lesh.chatter.ui.chat

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Frames per second animated emotes ask the display for via `preferredFrameRate`. Only a wish: how
 * often they really change is up to [EmotePace].
 */
object EmoteFrameRate {
    const val ACTIVE = 30f
    const val IDLE = 10f
}

/** How [SharedEmotes] moves animated emotes, by how long ago the chat was touched. */
enum class EmotePace(val stepMs: Long) {
    /**
     * The RenderThread animates each emote by itself, which keeps the main thread free for a
     * scroll. A dozen different ones change at a dozen moments, and each draws the whole window.
     */
    Own(0),

    /**
     * Changes that come within 20 ms are shown together, which draws the window far less often and
     * is too short to see.
     */
    Rest(20),

    /** Still clearly moving, e.g. on a phone next to the stream. */
    Idle(100),
}

/** Long enough for a fling to end, as scrolling is smoother at [EmotePace.Own]. */
internal const val REST_AFTER_MS = 3_000L
internal const val IDLE_AFTER_MS = 3 * 60_000L

/**
 * When the chat was last touched. Not state: a touch must not recompose, only wake
 * [rememberEmoteFrameRate] and [screenOnWhileChatMoves].
 */
class ChatActivity(private val clock: () -> Long = SystemClock::uptimeMillis) {
    private var last = clock()
    val quietMs: Long get() = clock() - last
    private val touched = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    /** Every touch from now on; earlier ones are not replayed. */
    val touches: Flow<Unit> = touched

    fun note() {
        last = clock()
        touched.tryEmit(Unit)
    }

    // Touches from before the chat went quiet do not end it, so only new ones count.
    internal suspend fun awaitTouch() = touches.first()
}

/** The pace for [activity] from now on. Never [EmotePace.Idle] unless [slowWhenIdle]. */
internal fun emotePaces(activity: ChatActivity, slowWhenIdle: Boolean): Flow<EmotePace> = flow {
    while (true) {
        val quiet = activity.quietMs
        when {
            quiet < REST_AFTER_MS -> {
                emit(EmotePace.Own)
                delay(REST_AFTER_MS - quiet)
            }
            slowWhenIdle && quiet >= IDLE_AFTER_MS -> {
                emit(EmotePace.Idle)
                activity.awaitTouch()
            }
            else -> {
                emit(EmotePace.Rest)
                if (slowWhenIdle) withTimeoutOrNull(IDLE_AFTER_MS - quiet) { activity.awaitTouch() } else activity.awaitTouch()
            }
        }
    }
}.distinctUntilChanged()

/**
 * The bubble and whispers draw the same emotes, and this chat at rest says nothing about them.
 * [stopStepping] alone would not do: the next emote that comes or goes starts it again by the pace.
 */
internal suspend fun Flow<EmotePace>.setUntilLeft(setPace: (EmotePace) -> Unit, stopStepping: () -> Unit) {
    try {
        collect { setPace(it) }
    } finally {
        stopStepping()
        setPace(EmotePace.Own)
    }
}

/**
 * Sets the [EmotePace] of the shared emotes while this screen is in front, and returns the
 * [EmoteFrameRate] to ask for. Coming to rest and the touch after it leave that rate as it is: it
 * is part of the chat's style, and a new one builds every row again.
 */
@Composable
fun rememberEmoteFrameRate(activity: ChatActivity, slowWhenIdle: Boolean): Float {
    var idle by remember { mutableStateOf(false) }
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(activity, slowWhenIdle, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
            emotePaces(activity, slowWhenIdle)
                .onEach { idle = it == EmotePace.Idle }
                .setUntilLeft(SharedEmotes::setPace, SharedEmotes::stopStepping)
        }
    }
    return if (idle) EmoteFrameRate.IDLE else EmoteFrameRate.ACTIVE
}

/**
 * Notes every touch inside without consuming it, and that a finger or mouse wheel keeps moving. So
 * do the keys of a connected keyboard, which scroll the chat too.
 */
fun Modifier.noteTouches(activity: ChatActivity): Modifier = onFocusChanged {
    // The first key only brings the focus in and never arrives as one.
    if (it.hasFocus) activity.note()
}.onPreviewKeyEvent {
    activity.note()
    false
}.pointerInput(activity) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            when (event.type) {
                PointerEventType.Press, PointerEventType.Release -> activity.note()
                PointerEventType.Move, PointerEventType.Scroll -> {
                    // Up to 120 a second, and each note wakes whoever waits for one.
                    val hovers = event.type == PointerEventType.Move && event.changes.none { it.pressed }
                    if (!hovers && activity.quietMs >= MOVE_NOTED_EVERY_MS) activity.note()
                }
            }
        }
    }
}

private const val MOVE_NOTED_EVERY_MS = 500L
