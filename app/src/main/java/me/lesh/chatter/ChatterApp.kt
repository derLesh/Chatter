package me.lesh.chatter

import android.app.Application
import android.os.Process
import android.os.SystemClock
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.contentcapture.ContentCaptureManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.crash.DeviceInfo
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.debug.AppWatch
import me.lesh.chatter.util.isFirstStart
import me.lesh.chatter.util.shownVersion

class ChatterApp : Application(), SingletonImageLoader.Factory {
    lateinit var container: AppContainer
        private set

    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate() {
        super.onCreate()
        // Compose walks the whole chat for content capture after nearly every frame of a moving
        // chat: a sixth of the main thread and most of the garbage, measured in a busy channel.
        ContentCaptureManager.isEnabled = false
        AppLog.keepIn(filesDir.resolve("log/log.tsv"))
        // First, so crashes while building the rest are recorded too.
        val crashes = CrashLog(filesDir.resolve("crashes"), DeviceInfo.current(shownVersion, BuildConfig.VERSION_CODE))
        crashes.install()
        val started = SystemClock.elapsedRealtime()
        AppLog.i("App", "Started Chatter $shownVersion (${BuildConfig.VERSION_CODE}), process ${Process.myPid()}, ${AppWatch.memory()}")
        AppWatch.install(this)
        container = AppContainer(this, crashes, isFirstStart(this))
        container.start()
        AppLog.d("App", "Ready after ${SystemClock.elapsedRealtime() - started} ms")
    }

    /** Saves and log flushing run on workers; Android may still kill the process before they finish. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_BACKGROUND) {
            container.scope.launch(Dispatchers.IO) { AppLog.flushNow() }
            container.saveChangedData()
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = container.imageLoader
}
