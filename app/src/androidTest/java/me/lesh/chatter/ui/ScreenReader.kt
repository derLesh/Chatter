package me.lesh.chatter.ui

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry

private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

/**
 * Where a screen reader stops, sheets included. Read from the semantics Compose hands to Android, so
 * TalkBack need not be installed.
 */
internal fun screenReaderStops(): List<SemanticsNode> = nodes(merged = true)

/** Every text by itself, also one that is part of a stop. */
internal fun texts(): List<SemanticsNode> = nodes(merged = false).filter { SemanticsProperties.Text in it.config }

/** The nodes of all windows, as sheets have one of their own. */
internal fun nodes(merged: Boolean): List<SemanticsNode> = onMain { WindowInspector.getGlobalWindowViews().flatMap { it.semanticsNodes(merged) } }

/** Only on the main thread, so that it can be read while drawing. */
internal fun View.semanticsNodes(merged: Boolean = false): List<SemanticsNode> =
    composeRoots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = merged) }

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

private const val SETTLED_MS = 500L
