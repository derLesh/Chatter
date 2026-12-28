package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import me.lesh.chatter.stats.Stats
import me.lesh.chatter.storage.StorageReport
import me.lesh.chatter.ui.screenViewModel

/** What Chatter takes up on the phone, and the data it used. */
internal class StorageViewModel(
    liveStats: Flow<Stats>,
    statsSoFar: Stats,
    /** Whether data is being saved right now, for Android's Data Saver or the setting here. */
    val saveData: StateFlow<Boolean>,
    val measure: suspend () -> StorageReport,
    val clearCache: suspend () -> Unit,
) : ViewModel() {
    val stats: StateFlow<Stats> = liveStats.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), statsSoFar)
}

@Composable
internal fun storageViewModel(): StorageViewModel = screenViewModel { c ->
    StorageViewModel(
        liveStats = c.stats.live(),
        statsSoFar = c.stats.stats.value,
        saveData = c.dataSaving.active,
        measure = c.storage::measure,
        clearCache = c.storage::clearCache,
    )
}
