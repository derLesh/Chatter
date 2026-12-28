package me.lesh.chatter.storage

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import me.lesh.chatter.debug.AppLog
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * What could not be written to the phone, e.g. with its storage full. [KeepingStore] and
 * [WholeTextFile] hold the changes in memory meanwhile and report here; everything is written with
 * the next change to the same file, or by [retry].
 */
class UnsavedChanges {
    private val waiting = ConcurrentHashMap<String, suspend () -> Unit>()

    private val _failures = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    /** A change the user should hear about was not saved. */
    val failures: SharedFlow<Unit> = _failures

    /**
     * Logged once per outage: some files are tried again every 30 seconds. [logName] stands in for
     * a [file] whose name says who the user is.
     */
    internal fun failed(file: String, error: IOException, tellUser: Boolean, logName: String = file, retry: suspend () -> Unit) {
        if (waiting.put(file, retry) == null) AppLog.e(TAG, "Could not save $logName, kept in memory for now", error)
        if (tellUser) _failures.tryEmit(Unit)
    }

    internal fun saved(file: String, logName: String = file) {
        if (waiting.remove(file) != null) AppLog.i(TAG, "Saved $logName again")
    }

    /** Tries to write everything that waits; what fails again keeps waiting, without telling the user. */
    suspend fun retry() = waiting.values.toList().forEach { it() }

    private companion object {
        const val TAG = "Storage"
    }
}
