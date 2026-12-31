package me.lesh.chatter.ui

import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.MainActivity
import me.lesh.chatter.ui.theme.ChatterTheme

private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

/** Shows [content] alone in Chatter's window while [test] runs. */
internal fun showing(content: @Composable () -> Unit, test: () -> Unit) = inWindow { activity ->
    instrumentation.runOnMainSync { activity.setContent { ChatterTheme { content() } } }
    SystemClock.sleep(SHOWN_MS)
    test()
}

internal fun inWindow(test: (MainActivity) -> Unit) {
    val activity = openWindow()
    try {
        test(activity)
    } finally {
        activity.closeWindow()
    }
}

/**
 * Chatter's window, to be closed with [closeWindow]. Not an ActivityScenario: closing one takes 45
 * seconds here, as the activity it opens for that crashes without the test library, which only the
 * app's APK has.
 */
internal fun openWindow(): MainActivity {
    readAsGuest()
    return instrumentation.startActivitySync(
        Intent(instrumentation.targetContext, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
    ) as MainActivity
}

internal fun MainActivity.closeWindow() {
    instrumentation.runOnMainSync { finish() }
    // The benchmark runner brings back its own activity before the next test, and waits 45 seconds
    // for nothing while this one is still closing.
    waitFor { isDestroyed }
}

/** The login screen moves all the time, and a test waits for the screen to come to rest. */
internal fun readAsGuest() = runBlocking {
    val container = ApplicationProvider.getApplicationContext<ChatterApp>().container
    container.settings.setOnboardingSeen(true)
    container.auth.continueAsGuest()
}

/** Whether [condition] was met in time. */
internal fun waitFor(timeoutMs: Long = 10_000, condition: () -> Boolean): Boolean {
    val until = SystemClock.uptimeMillis() + timeoutMs
    while (SystemClock.uptimeMillis() < until) {
        if (condition()) return true
        SystemClock.sleep(50)
    }
    return false
}

internal fun <T> onMain(read: () -> T): T {
    var result: Result<T>? = null
    instrumentation.runOnMainSync { result = runCatching(read) }
    return result!!.getOrThrow()
}

private const val SHOWN_MS = 1_500L
