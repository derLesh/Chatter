package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.crash.Crash
import me.lesh.chatter.crash.CrashLog
import me.lesh.chatter.ui.screenViewModel

/** The crashes kept on the phone. Everything is read and written on [io]. */
internal class CrashesViewModel(
    private val log: CrashLog,
    private val lastingScope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val _crashes = MutableStateFlow<List<Crash>?>(null)

    /** The kept crashes, newest first; null until [load] has read them. */
    val crashes: StateFlow<List<Crash>?> = _crashes

    /** The last recorded crash; null if there is none. */
    suspend fun last(): Crash? = withContext(io) { log.latest() }

    fun load() {
        lastingScope.launch(io) { _crashes.value = log.all() }
    }

    fun delete(at: Long) {
        lastingScope.launch(io) {
            log.delete(at)
            _crashes.value = log.all()
        }
    }

    fun clear() {
        lastingScope.launch(io) {
            log.clear()
            _crashes.value = emptyList()
        }
    }
}

@Composable
internal fun crashesViewModel(): CrashesViewModel = screenViewModel { c -> CrashesViewModel(c.crashLog, c.scope) }
