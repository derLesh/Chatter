package me.lesh.chatter.ui

import android.content.Intent
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import me.lesh.chatter.MainActivity
import me.lesh.chatter.ui.theme.ChatterTheme

private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

/** Shows [content] alone in Chatter's window while [test] runs. */
internal fun showing(content: @Composable () -> Unit, test: () -> Unit) {
    // Not an ActivityScenario: closing one takes 45 seconds here; see MovingChatTouchTest.
    val activity = instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as MainActivity
    try {
        instrumentation.runOnMainSync { activity.setContent { ChatterTheme { content() } } }
        SystemClock.sleep(SHOWN_MS)
        test()
    } finally {
        instrumentation.runOnMainSync { activity.finish() }
        val closedBy = SystemClock.uptimeMillis() + CLOSED_MS
        while (!activity.isDestroyed && SystemClock.uptimeMillis() < closedBy) SystemClock.sleep(50)
    }
}

/**
 * Where a screen reader stops, sheets included. Read from the semantics Compose hands to Android, so
 * TalkBack need not be installed.
 */
internal fun screenReaderStops(): List<SemanticsNode> = nodes(merged = true)

/** Every text by itself, also one that is part of a stop. */
internal fun texts(): List<SemanticsNode> = nodes(merged = false).filter { SemanticsProperties.Text in it.config }

private fun nodes(merged: Boolean): List<SemanticsNode> {
    var found = emptyList<SemanticsNode>()
    instrumentation.runOnMainSync {
        found = WindowInspector.getGlobalWindowViews().flatMap { it.composeRoots() }
            .flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = merged) }
    }
    return found
}

internal fun buttons() = screenReaderStops().filter { SemanticsActions.OnClick in it.config }

/** What the screen reader says there. */
internal val SemanticsNode.said: String
    get() = (config.getOrNull(SemanticsProperties.ContentDescription) ?: config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text })
        .joinToString()

internal fun SemanticsNode.click() {
    instrumentation.runOnMainSync { config[SemanticsActions.OnClick].action!!() }
    SystemClock.sleep(SETTLED_MS)
}

private fun View.composeRoots(): List<RootForTest> = when (this) {
    is RootForTest -> listOf(this)
    is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).composeRoots() }
    else -> emptyList()
}

private const val SHOWN_MS = 1_500L
private const val SETTLED_MS = 500L
private const val CLOSED_MS = 10_000L
