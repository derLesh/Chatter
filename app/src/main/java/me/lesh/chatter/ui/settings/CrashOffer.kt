package me.lesh.chatter.ui.settings

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import me.lesh.chatter.crash.Crash
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.crash.DeviceInfo

/** The question after a start whether to report the last crash. Everything is read and written on [io]. */
internal class CrashOffer(
    private val scope: CoroutineScope,
    private val log: CrashLog,
    /** Done once the crashes Android recorded about earlier runs are in [log]. */
    earlierExitsRead: Deferred<Unit>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    val device: DeviceInfo = log.device

    private val _toOffer = MutableStateFlow<Crash?>(null)

    /** A crash since the last start that has not been offered for reporting yet, while the sheet asking is up. */
    val toOffer: StateFlow<Crash?> = _toOffer

    private val _offeredShown = MutableStateFlow<Crash?>(null)

    /** The crash the start asked about, while it is open after "Show it"; here so it outlasts turning the phone. */
    val offeredShown: StateFlow<Crash?> = _offeredShown

    init {
        scope.launch(io) {
            earlierExitsRead.await()
            _toOffer.value = log.unoffered()
        }
    }

    fun delete(at: Long) {
        scope.launch(io) { log.delete(at) }
    }

    /** Asked once per crash, whatever the answer. */
    fun offered() {
        val crash = _toOffer.value ?: return
        _toOffer.value = null
        scope.launch(io) { log.markOffered(crash.at) }
    }

    fun showOffered(crash: Crash?) {
        _offeredShown.value = crash
    }
}
