package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import me.lesh.chatter.settings.BackupManager
import me.lesh.chatter.settings.CheckedBackup
import me.lesh.chatter.settings.RestoreState
import me.lesh.chatter.settings.SettingsBackup
import me.lesh.chatter.settings.SettingsRepository
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.screenViewModel

/** Saving the configuration to a file and restoring it from one. */
internal class BackupViewModel(
    private val backups: BackupManager,
    private val settings: SettingsRepository,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    /** In epoch milliseconds, 0 if there was none; null until read. */
    val lastBackupAt: StateFlow<Long?> = settings.lastBackupAt
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** How far the last restore got; null before one and once its result was seen. */
    val restoring: StateFlow<RestoreState?> = backups.restoring

    /** The whole configuration as a backup file. */
    suspend fun export(): ByteArray = withContext(Dispatchers.Default) { backups.export() }

    fun markSaved() {
        lastingScope.launchOnMain { settings.setLastBackupAt(System.currentTimeMillis()) }
    }

    /** The backup in [text], checked but not applied; null if it is not a Chatter backup. */
    suspend fun read(text: String): CheckedBackup? = withContext(Dispatchers.Default) { backups.read(text) }

    /** Restores a backup from [read] after the user has seen what it changes. */
    fun restore(backup: SettingsBackup) = backups.restore(backup)

    fun dismissRestoreResult() = backups.dismissResult()
}

@Composable
internal fun backupViewModel(): BackupViewModel = screenViewModel { c -> BackupViewModel(c.backup, c.settings, c.scope) }
