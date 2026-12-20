package me.lesh.chatter.ui.settings

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import me.lesh.chatter.settings.CheckedBackup
import me.lesh.chatter.settings.RestoreState
import me.lesh.chatter.settings.SettingsBackup
import me.lesh.chatter.ui.MainViewModel

// Saving the configuration to a file and restoring it from one.

/** The whole configuration as a backup file. */
fun MainViewModel.exportBackup(): String = c.backup.export()

fun MainViewModel.markBackupSaved() = saveSetting { setLastBackupAt(System.currentTimeMillis()) }

/** The backup in [text], checked but not applied; null if it is not a Chatter backup. */
suspend fun MainViewModel.readBackup(text: String): CheckedBackup? = withContext(Dispatchers.Default) { c.backup.read(text) }

/** How far the last restore got; null before one and once its result was seen. */
val MainViewModel.restoring: StateFlow<RestoreState?> get() = c.backup.restoring

/** Restores a backup from [readBackup] after the user has seen what it changes. */
fun MainViewModel.restoreBackup(backup: SettingsBackup) = c.backup.restore(backup)

fun MainViewModel.dismissRestoreResult() = c.backup.dismissResult()
