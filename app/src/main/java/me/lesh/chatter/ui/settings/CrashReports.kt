package me.lesh.chatter.ui.settings

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.crash.Crash
import me.lesh.chatter.crash.CrashLog

/**
 * The crashes kept on the phone, for the crash page and the question after a start whether to
 * report the last one. Everything is read and written on [io].
 */
internal class CrashReports(
    private val scope: CoroutineScope,
    private val log: CrashLog,
    /** Done once the crashes Android recorded about earlier runs are in [log]. */
    earlierExitsRead: Deferred<Unit>,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val _crashes = MutableStateFlow<List<Crash>?>(null)

    /** The kept crashes, newest first; null until [load] has read them. */
    val crashes: StateFlow<List<Crash>?> = _crashes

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

    /** The last recorded crash; null if there is none. */
    suspend fun last(): Crash? = withContext(io) { log.latest() }

    fun load() {
        scope.launch(io) { _crashes.value = log.all() }
    }

    fun delete(at: Long) {
        scope.launch(io) {
            log.delete(at)
            _crashes.value = log.all()
        }
    }

    fun clear() {
        scope.launch(io) {
            log.clear()
            _crashes.value = emptyList()
        }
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
