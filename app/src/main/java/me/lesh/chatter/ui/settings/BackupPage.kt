package me.lesh.chatter.ui.settings

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.settings.BackupCheck
import me.lesh.chatter.settings.SettingsBackup
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.SheetText
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Exporting the configuration to a file and importing it, in Chatter's own format. */
@Composable
internal fun BackupPage(vm: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Int?>(null) }
    val lastBackupAt by vm.lastBackupAt.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<SettingsBackup?>(null) }
    // Made and measured before the picker opens and written as it was: a file this phone could not
    // read back is no backup. Lost if Android rebuilds the screen meanwhile; then it is made and
    // measured again.
    var exported by remember { mutableStateOf<ByteArray?>(null) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        val checked = exported
        exported = null
        if (uri == null) return@rememberLauncherForActivityResult
        val bytes = checked ?: vm.exportBackup().toByteArray()
        if (bytes.size > BackupCheck.MAX_FILE_BYTES) {
            status = R.string.backup_too_large
        } else {
            scope.launch {
                status = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            ?: error("no output stream")
                    }.fold({ R.string.backup_exported }, { R.string.backup_save_failed })
                }
                if (status == R.string.backup_exported) vm.markBackupSaved()
            }
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                // Null if it could not be opened; empty if it is too large to be a backup.
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        context.contentResolver.openInputStream(uri)?.use { BackupCheck.readLimited(it) ?: "" }
                    }.getOrNull()
                }
                if (text == null) {
                    status = R.string.backup_failed
                    return@launch
                }
                // Nothing is written until the user has seen the changes.
                pending = vm.readBackup(text)
                if (pending == null) status = R.string.backup_invalid
            }
        }
    }

    pending?.let { backup ->
        val hosts = backup.settings?.imageHosts
        FormSheet(
            title = stringResource(R.string.backup_confirm_title),
            text = stringResource(R.string.backup_confirm_text),
            confirmLabel = stringResource(R.string.backup_restore),
            onConfirm = {
                scope.launch {
                    vm.applyBackup(backup)
                    status = R.string.backup_imported
                }
            },
            onDismiss = { pending = null },
        ) {
            item(key = "counts") {
                SheetText(
                    stringResource(
                        R.string.backup_confirm_counts,
                        backup.rules?.size ?: 0,
                        backup.nicknames?.size ?: 0,
                        backup.notes?.size ?: 0,
                        backup.channels?.logins?.size ?: 0,
                        backup.savedMessages?.size ?: 0,
                        backup.snippets?.size ?: 0,
                    ),
                )
            }
            // The image hosts are the one backup setting that reaches outside the phone, so they
            // are listed.
            if (hosts != null) {
                item(key = "hosts") {
                    SheetText(
                        if (hosts.isEmpty()) stringResource(R.string.backup_confirm_no_hosts)
                        else stringResource(R.string.backup_confirm_hosts, hosts.joinToString(", ")),
                    )
                }
            }
        }
    }

    BackupGroup(
        lastBackupAt = lastBackupAt,
        status = status,
        onSave = {
            val bytes = vm.exportBackup().toByteArray()
            if (bytes.size > BackupCheck.MAX_FILE_BYTES) {
                status = R.string.backup_too_large
            } else {
                exported = bytes
                export.launch(backupFileName())
            }
        },
        onOpen = { import.launch(arrayOf(BACKUP_MIME, "text/plain")) },
    )
}

/**
 * When the last backup was saved, then saving and restoring one. [lastBackupAt] is in epoch
 * milliseconds, 0 without a backup and null until read; [status] says how the last step went.
 */
@Composable
internal fun BackupGroup(lastBackupAt: Long?, status: Int?, onSave: () -> Unit, onOpen: () -> Unit) {
    val context = LocalContext.current
    SettingsGroup {
        item(R.string.backup_last) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.backup_last)) },
                supportingContent = {
                    Text(
                        when (lastBackupAt) {
                            null -> ""
                            0L -> stringResource(R.string.backup_last_none)
                            else -> DateUtils.formatDateTime(context, lastBackupAt, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
                        },
                    )
                },
                colors = transparentItem(),
            )
        }
        item(R.string.backup_export) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.backup_export)) },
                supportingContent = { Text(stringResource(R.string.backup_export_hint)) },
                trailingContent = { OutlinedButton(onClick = onSave) { Text(stringResource(R.string.backup_save)) } },
                colors = transparentItem(),
            )
        }
        item(R.string.backup_import) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.backup_import)) },
                supportingContent = { Text(stringResource(R.string.backup_import_hint)) },
                trailingContent = { OutlinedButton(onClick = onOpen) { Text(stringResource(R.string.open)) } },
                colors = transparentItem(),
            )
        }
        status?.let { res ->
            item {
                ListItem(
                    headlineContent = { Text(stringResource(res), color = MaterialTheme.colorScheme.primary) },
                    colors = transparentItem(),
                )
            }
        }
    }
}

private const val BACKUP_MIME = "application/json"

/** "chatter-2026-09-20.json", dated so several backups can coexist. */
private fun backupFileName(): String =
    "chatter-" + SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) + ".json"
