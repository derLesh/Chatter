package me.lesh.chatter.ui.chat

import android.os.Handler
import android.os.Looper
import android.view.FrameMetrics
import android.view.Window

/** Counts the frames of a glide and the late ones among them, from what Android notes for each frame it draws anyway. */
internal class GlideFrames(private val window: Window, private val watch: GlideWatch) {
    private val main = Handler(Looper.getMainLooper())
    private var frames = 0
    private var late = 0
    private var startedAt = 0L
    private var listening = false

    private val listener = Window.OnFrameMetricsAvailableListener { _, frame, _ ->
        // The frame that lays out the new message comes with or without a glide.
        if (frame.getMetric(FrameMetrics.VSYNC_TIMESTAMP) > startedAt) {
            frames++
            if (frame.getMetric(FrameMetrics.TOTAL_DURATION) > frame.getMetric(FrameMetrics.DEADLINE)) late++
        }
    }

    fun start() {
        if (listening || !watch.watching) return
        frames = 0
        late = 0
        startedAt = System.nanoTime()
        listening = true
        window.addOnFrameMetricsAvailableListener(listener, main)
    }

    fun stop() {
        if (!listening) return
        listening = false
        window.removeOnFrameMetricsAvailableListener(listener)
        watch.onGlide(frames, late)
    }
}
