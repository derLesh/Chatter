package me.lesh.chatter.ui.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Animatable
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.core.graphics.createBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil3.ImageLoader
import coil3.asDrawable
import coil3.request.ErrorResult
import coil3.request.ImageRequest
import coil3.request.SuccessResult
import coil3.size.Precision
import coil3.size.ScaleDrawable
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.emote
import me.lesh.chatter.emotes.emoteFile
import java.util.IdentityHashMap
import java.util.WeakHashMap

/**
 * One drawable per emote, shared by every place it is shown at the same time.
 *
 * Coil does not memory-cache animated images, so each AsyncImage decoded the emote again and ran
 * its own animation clock. A busy chat shows the same few emotes many times; with each copy
 * changing frames at its own moment almost every vsync had a new frame, redrawing the whole window.
 * Shared copies change frames together and are decoded once.
 *
 * Main thread only, like drawables.
 *
 * While the chat is touched the RenderThread animates an emote at its file's pace, which the app
 * cannot change. At rest ([setPace]) the app steps the animations itself: each is drawn in software
 * into a small bitmap at its own pace (drawn less often it would play slower, not skip), and one
 * shared tick puts the changes on screen as a single window frame.
 */
object SharedEmotes {
    /**
     * Memory for recently shown emotes kept off screen, so scrolling back does not decode them
     * again. Enough for the distinct emotes of a busy channel's scrollback: with 4 MB, scrolling
     * up decoded them again and again.
     */
    private const val KEEP_BYTES = 24 * 1024 * 1024

    /**
     * Largest an emote is decoded, in pixels; larger ones are scaled down with their shape kept.
     * Twice the size of the widest emotes seen, and many times what a line shows.
     */
    private const val MAX_WIDTH = 1024
    private const val MAX_HEIGHT = 256

    private class Shown(val drawable: Drawable) {
        val listeners = ArrayList<() -> Unit>(2)

        /**
         * Tells every place to redraw, once per animation frame. By index instead of over a copy:
         * a listener only bumps a counter, so the list cannot change meanwhile.
         */
        fun invalidate() {
            for (i in listeners.indices) listeners[i]()
        }

        /** While stepped: the current frame, drawn in software. */
        var frame: Bitmap? = null

        /** While stepped: the frame has moved on since the screen last showed it. */
        var changed = false

        /** While stepped: the last draw asked for the next frame. */
        var scheduled = false

        /** While stepped: draws the next frame when the animation says it is due. */
        val advance = Runnable {
            frame?.let {
                val before = Debug.threadCpuTimeNanos()
                drawFrame(this, it)
                changed = true
                if (!stepHandler.hasCallbacks(tick)) stepHandler.postDelayed(tick, tickMs)
                val isOver = budget.isOverAfter(Debug.threadCpuTimeNanos() - before, SystemClock.uptimeMillis()) {
                    byDrawable.values.count { it.frame != null }
                }
                // Better one jump back than a main thread too busy for a touch.
                if (isOver && pace != EmotePace.Idle) stopStepping()
            }
        }

        val animated = drawable.isAnimatedImage()
    }

    /** Coil wraps animated images in a [ScaleDrawable]. */
    private fun Drawable.isAnimatedImage(): Boolean =
        this is AnimatedImageDrawable || (this as? ScaleDrawable)?.child is AnimatedImageDrawable

    /**
     * Per loader: the static loader (animations off) must not get an animated drawable from the
     * other.
     */
    private class Store {
        val shown = HashMap<String, Shown>()

        /** One load per emote, shared by every place waiting for it. */
        val loading = HashMap<String, Deferred<Drawable>>()
        val recent = object : LruCache<String, Drawable>(KEEP_BYTES) {
            override fun sizeOf(key: String, value: Drawable) = value.pixels() * 4
        }
    }

    private fun Drawable.pixels() = intrinsicWidth.coerceAtLeast(1) * intrinsicHeight.coerceAtLeast(1)

    private val stores = WeakHashMap<ImageLoader, Store>()
    private val byDrawable = IdentityHashMap<Drawable, Shown>()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Async: other messages wait while a window frame is pending, up to 33 ms at 30 Hz, and an
     * emote with shorter frames than that would play slower.
     */
    private val stepHandler = Handler.createAsync(Looper.getMainLooper())

    private var pace = EmotePace.Own
    private val budget = StepBudget()

    /** Whether an emote drawn for the first time is stepped. */
    private var stepsNew = false

    /** Longest a stepped animation's change waits for others, to be shown with them. */
    private var tickMs = EmotePace.Rest.stepMs
    private val tick = Runnable { present() }

    /**
     * [EmotePace.Own] holds for emotes drawn from now on. Those stepped already stay so until they
     * leave the screen: the RenderThread still has two frames from before it stopped animating them
     * and would show those first, so they would jump back at every touch. Only more than the budget
     * allows, as [EmotePace.Idle] leaves behind, are handed back at once.
     */
    fun setPace(pace: EmotePace) {
        this.pace = pace
        tickMs = if (pace == EmotePace.Own) EmotePace.Rest.stepMs else pace.stepMs
        val stepped = byDrawable.values.count { it.frame != null }
        if (pace != EmotePace.Idle && !budget.fits(stepped, stepping = true)) stopStepping()
        stepIfItFits()
    }

    /** Again for every moving emote that comes or goes, as their number decides. */
    private fun stepIfItFits() {
        val steppedBefore = stepsNew
        stepsNew = when (pace) {
            EmotePace.Own -> false
            EmotePace.Rest -> budget.fits(byDrawable.values.count { it.animated }, stepping = stepsNew)
            // Nobody waits for the main thread then, and this is the only way to slow them down.
            EmotePace.Idle -> true
        }
        if (!stepsNew || steppedBefore) return
        budget.startMeasuring(SystemClock.uptimeMillis())
        // Drawn once more, into their bitmaps.
        byDrawable.values.forEach { if (it.animated && it.frame == null) it.invalidate() }
    }

    /** Leaves all emotes to the RenderThread at once. They jump back a few frames, see [setPace]. */
    fun stopStepping() {
        stepsNew = false
        stepHandler.removeCallbacks(tick)
        byDrawable.forEach { (drawable, shown) ->
            if (shown.frame == null) return@forEach
            stepHandler.removeCallbacks(shown.advance, drawable)
            // Dropped, not recycled: a frame may still be on its way to the screen.
            shown.frame = null
            shown.changed = false
            shown.invalidate()
        }
    }

    /**
     * The bitmap to draw for [drawable] while stepping, or null to draw the drawable itself. Draws
     * the first frame on first call.
     */
    fun steppedFrame(drawable: Drawable): Bitmap? {
        val shown = byDrawable[drawable] ?: return null
        shown.frame?.let { return it }
        if (!stepsNew || !shown.animated) return null
        // Loads are bounded, but a frame is a bitmap of its own; one this large is left to the
        // RenderThread.
        if (drawable.pixels() > MAX_WIDTH * MAX_HEIGHT) return null
        val width = drawable.intrinsicWidth.coerceAtLeast(1)
        val height = drawable.intrinsicHeight.coerceAtLeast(1)
        val frame = createBitmap(width, height)
        shown.frame = frame
        drawFrame(shown, frame)
        return frame
    }

    /**
     * One software draw: shows the frame that is due and asks for the next one via [fanOut]. On a
     * software canvas the drawable advances one frame per draw, only when it is due, so it must be
     * drawn at its own pace or it plays slower.
     */
    private fun drawFrame(shown: Shown, frame: Bitmap) {
        shown.scheduled = false
        frame.eraseColor(Color.TRANSPARENT)
        shown.drawable.draw(Canvas(frame))
        // Drawn less than a millisecond before its frame is due, the drawable computes 0 ms,
        // schedules nothing and would stop. A running one is asked again.
        if (!shown.scheduled && (shown.drawable as? Animatable)?.isRunning == true) {
            stepHandler.postAtTime(shown.advance, shown.drawable, SystemClock.uptimeMillis() + RETRY_MS)
        }
    }

    /** Retry delay for a draw that came too early. */
    private const val RETRY_MS = 4L

    /**
     * What the drawable loses by rounding the time now and the time left down to milliseconds.
     * Without it nearly every draw came too early and was done twice.
     */
    private const val ROUNDED_OFF_MS = 2L

    /**
     * Shows what the stepped animations advanced to, in one window frame. Decoding small emotes at
     * their own pace is cheap; drawing the window for each of their frames is what the lower rate
     * saves.
     */
    private fun present() {
        byDrawable.values.forEach { shown ->
            if (shown.changed) {
                shown.changed = false
                shown.invalidate()
            }
        }
    }

    private fun store(loader: ImageLoader) = stores.getOrPut(loader) { Store() }

    // A drawable has a single callback, so invalidations are forwarded to every place drawing it.
    private val fanOut = object : Drawable.Callback {
        override fun invalidateDrawable(who: Drawable) {
            byDrawable[who]?.invalidate()
        }

        override fun scheduleDrawable(who: Drawable, what: Runnable, `when`: Long) {
            // A stepped animation's next frame goes into its bitmap when due; [present] shows them
            // all at the lower rate.
            val shown = byDrawable[who]
            if (shown?.frame != null) {
                shown.scheduled = true
                stepHandler.postAtTime(shown.advance, who, `when` + ROUNDED_OFF_MS)
            } else mainHandler.postAtTime(what, who, `when`)
        }

        override fun unscheduleDrawable(who: Drawable, what: Runnable) {
            mainHandler.removeCallbacks(what, who)
            byDrawable[who]?.let { stepHandler.removeCallbacks(it.advance, who) }
        }
    }

    fun cached(loader: ImageLoader, url: String): Drawable? {
        val store = store(loader)
        return store.shown[url]?.drawable ?: store.recent.get(url)
    }

    /** Those on screen stay with their messages, and a load going on is kept when it is done. */
    fun clear() = stores.values.forEach { it.recent.evictAll() }

    /**
     * Loads outside the caller's scope: a row scrolled away mid-load would otherwise cancel the
     * load for every other place waiting on it, and the finished emote is wanted in the cache
     * anyway. Not Main.immediate: a load finished on the spot would leave [Store.loading] before
     * it is entered and stay there.
     */
    private val loads = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** Addresses as they load: a new message with an emote ends the wait of older ones that miss it. */
    private val arrivals = MutableSharedFlow<String>(extraBufferCapacity = 64)

    /** Asks again until it has loaded, see [PictureWaits]; null if there is no such emote. */
    suspend fun load(context: Context, loader: ImageLoader, url: String, still: String?, lifecycle: Lifecycle): Drawable? =
        PictureWaits().untilLoaded(lifecycle, sooner = arrivals.filter { it == url }) { loadOnce(context, loader, url, still) }

    private suspend fun loadOnce(context: Context, loader: ImageLoader, url: String, still: String?): Drawable {
        cached(loader, url)?.let { return it }
        val store = store(loader)
        val load = store.loading.getOrPut(url) {
            val app = context.applicationContext
            loads.async {
                try {
                    decode(app, loader, url, still).also {
                        store.recent.put(url, it)
                        arrivals.tryEmit(url)
                    }
                } finally {
                    store.loading.remove(url)
                }
            }
        }
        return load.await()
    }

    private suspend fun decode(context: Context, loader: ImageLoader, url: String, still: String?): Drawable {
        val request = ImageRequest.Builder(context)
            .emoteFile(url, still)
            .size(MAX_WIDTH, MAX_HEIGHT)
            // Only ever scaled down; exact would blow every emote up to the limit.
            .precision(Precision.INEXACT)
            .build()
        val result = when (val result = loader.execute(request)) {
            is SuccessResult -> result
            is ErrorResult -> throw result.throwable
        }
        val drawable = result.image.asDrawable(context.resources)
        drawable.setBounds(0, 0, drawable.intrinsicWidth.coerceAtLeast(1), drawable.intrinsicHeight.coerceAtLeast(1))
        return drawable
    }

    fun show(loader: ImageLoader, url: String, drawable: Drawable, listener: () -> Unit) {
        val store = store(loader)
        val shown = store.shown.getOrPut(url) { Shown(drawable) }
        // A drawable dropped from the cache while on screen can be loaded again; that copy animates
        // on its own.
        if (shown.drawable !== drawable) return
        shown.listeners += listener
        if (shown.listeners.size == 1) {
            byDrawable[drawable] = shown
            drawable.callback = fanOut
            drawable.setVisible(true, true)
            // Only the first occurrence starts it; a later one must not restart the animation.
            (drawable as? Animatable)?.start()
            if (shown.animated) stepIfItFits()
        }
    }

    fun hide(loader: ImageLoader, url: String, drawable: Drawable, listener: () -> Unit) {
        val store = store(loader)
        val shown = store.shown[url]?.takeIf { it.drawable === drawable } ?: return
        shown.listeners -= listener
        if (shown.listeners.isEmpty()) {
            store.shown.remove(url)
            byDrawable.remove(drawable)
            stepHandler.removeCallbacks(shown.advance, drawable)
            shown.frame = null
            store.recent.put(url, drawable)
            // AnimatedImageDrawable keeps animating on the RenderThread when nothing draws it.
            (drawable as? Animatable)?.stop()
            drawable.setVisible(false, false)
            drawable.callback = null
            if (shown.animated) stepIfItFits()
        }
    }
}

/** [emote] for an AsyncImage; [address] picks another size than [Emote.url]. */
@Composable
internal fun emoteRequest(emote: Emote, address: String = emote.url): ImageRequest {
    val context = LocalContext.current
    return remember(context, emote, address) { ImageRequest.Builder(context).emote(emote, address).build() }
}

/**
 * An emote from [SharedEmotes], fitted and centered in [modifier]'s size. [onLoaded] receives the
 * image size once loaded. A loader for still emotes takes [still] over [url]; see [Emote.stillOf].
 */
@Composable
fun SharedEmoteImage(
    url: String,
    still: String?,
    contentDescription: String?,
    loader: ImageLoader,
    modifier: Modifier = Modifier,
    onLoaded: ((width: Int, height: Int) -> Unit)? = null,
) {
    val context = LocalContext.current
    var drawable by remember(url, loader) { mutableStateOf(SharedEmotes.cached(loader, url)) }
    val loaded = drawable
    // Only then: nearly every emote of a chat is there already, and each effect is a coroutine.
    if (loaded == null) {
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        LaunchedEffect(url, loader) { drawable = SharedEmotes.load(context, loader, url, still, lifecycle) }
    }
    // Read while drawing, so an invalidation redraws without recomposing.
    var invalidations by remember { mutableIntStateOf(0) }
    if (loaded != null) {
        DisposableEffect(loaded) {
            onLoaded?.invoke(loaded.intrinsicWidth, loaded.intrinsicHeight)
            val listener: () -> Unit = { invalidations++ }
            SharedEmotes.show(loader, url, loaded, listener)
            onDispose { SharedEmotes.hide(loader, url, loaded, listener) }
        }
    }
    Spacer(
        modifier
            .then(if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier)
            .drawBehind {
                invalidations
                loaded?.let { drawable -> drawFitted(drawable, SharedEmotes.steppedFrame(drawable)) }
            },
    )
}

/**
 * Scaled on the canvas instead of via bounds: the drawable is shared, and bounds set for one place
 * would move the others. [frame] is the current frame while stepping (see
 * [SharedEmotes.setPace]), drawn instead.
 */
private fun DrawScope.drawFitted(drawable: Drawable, frame: Bitmap?) {
    val width = drawable.bounds.width().toFloat()
    val height = drawable.bounds.height().toFloat()
    if (width <= 0f || height <= 0f) return
    val scale = minOf(size.width / width, size.height / height)
    withTransform({
        translate((size.width - width * scale) / 2f, (size.height - height * scale) / 2f)
        scale(scale, scale, pivot = Offset.Zero)
    }) {
        drawIntoCanvas {
            if (frame != null) it.nativeCanvas.drawBitmap(frame, null, drawable.bounds, framePaint)
            else drawable.draw(it.nativeCanvas)
        }
    }
}

/** Filtered like the drawable would be. */
private val framePaint = Paint(Paint.FILTER_BITMAP_FLAG)
