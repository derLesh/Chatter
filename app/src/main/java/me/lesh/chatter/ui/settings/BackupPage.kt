package me.lesh.chatter.ui.settings

import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.settings.BackupCheck
import me.lesh.chatter.settings.BackupPart
import me.lesh.chatter.settings.CheckedBackup
import me.lesh.chatter.settings.RestoreState
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.SheetText
import me.lesh.chatter.util.replaceContent
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Exporting the configuration to a file and importing it, in Chatter's own format. */
@Composable
internal fun BackupPage(vm: BackupViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<Int?>(null) }
    val lastBackupAt by vm.lastBackupAt.collectAsStateWithLifecycle()
    var pending by retain { mutableStateOf<CheckedBackup?>(null) }
    val restoring by vm.restoring.collectAsStateWithLifecycle()
    // Kept while the restore runs, so whoever leaves meanwhile finds its result here.
    DisposableEffect(Unit) { onDispose { vm.dismissRestoreResult() } }
    // Made and measured before the picker opens and written as it was: a file this phone could not
    // read back is no backup. Lost if Android rebuilds the screen meanwhile; then it is made and
    // measured again.
    var exported by remember { mutableStateOf<ByteArray?>(null) }
    // A second tap while the file is being made would open a second picker.
    var exporting by remember { mutableStateOf(false) }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BACKUP_MIME)) { uri ->
        val checked = exported
        exported = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            // The picker has made the file already: whoever leaves now would keep an empty one.
            status = withContext(NonCancellable + Dispatchers.IO) {
                val bytes = checked ?: vm.export()
                if (bytes.size > BackupCheck.MAX_FILE_BYTES) return@withContext R.string.backup_too_large
                runCatching { context.contentResolver.replaceContent(uri, bytes) }
                    .onSuccess { vm.markSaved() }
                    .fold({ R.string.backup_exported }, { R.string.backup_save_failed })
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
                pending = vm.read(text)
                if (pending == null) status = R.string.backup_invalid
            }
        }
    }

    pending?.let { checked ->
        val backup = checked.backup
        val hosts = backup.settings?.imageHosts
        FormSheet(
            title = stringResource(R.string.backup_confirm_title),
            text = stringResource(R.string.backup_confirm_text),
            confirmLabel = stringResource(R.string.backup_restore),
            onConfirm = {
                status = null
                vm.restore(backup)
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
            if (checked.leftOut.isNotEmpty()) {
                item(key = "left-out") { SheetText(leftOutText(checked.leftOut), color = MaterialTheme.colorScheme.error) }
            }
            if (checked.tooLong > 0) {
                item(key = "too-long") {
                    SheetText(
                        pluralStringResource(R.plurals.backup_confirm_too_long, checked.tooLong, checked.tooLong),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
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
        status = status?.let { stringResource(it) } ?: restoring?.let { restoreText(it) },
        restoring = restoring == RestoreState.Running,
        onSave = {
            if (!exporting) {
                exporting = true
                vm.dismissRestoreResult()
                scope.launch {
                    try {
                        val bytes = vm.export()
                        if (bytes.size > BackupCheck.MAX_FILE_BYTES) {
                            status = R.string.backup_too_large
                        } else {
                            exported = bytes
                            export.launch(backupFileName())
                        }
                    } finally {
                        exporting = false
                    }
                }
            }
        },
        onOpen = {
            vm.dismissRestoreResult()
            import.launch(arrayOf(BACKUP_MIME, "text/plain"))
        },
    )
}

/** "Some of this file can't be restored and is left out: Rules: 3 · Notes: 1". */
@Composable
private fun leftOutText(leftOut: Map<BackupPart, Int>): String {
    val counts = leftOut.map { (part, count) -> stringResource(R.string.backup_part_count, stringResource(part.label), count) }
    return stringResource(R.string.backup_confirm_left_out, counts.joinToString(" · "))
}

@Composable
private fun restoreText(state: RestoreState): String = when (state) {
    RestoreState.Running -> stringResource(R.string.backup_restoring)
    is RestoreState.Done ->
        if (state.notWritten.isEmpty()) stringResource(R.string.backup_imported)
        else stringResource(R.string.backup_partly_imported, state.notWritten.map { stringResource(it.label) }.joinToString(", "))
}

private val BackupPart.label: Int
    get() = when (this) {
        BackupPart.Settings -> R.string.settings
        BackupPart.MentionKeywords -> R.string.settings_keywords
        BackupPart.MuteKeywords -> R.string.settings_mute_keywords
        BackupPart.ImageHosts -> R.string.settings_image_hosts
        BackupPart.Rules -> R.string.settings_rules
        BackupPart.Nicknames -> R.string.backup_nicknames
        BackupPart.Notes -> R.string.backup_notes
        BackupPart.Channels -> R.string.channels
        BackupPart.SavedMessages -> R.string.saved_messages
        BackupPart.Snippets -> R.string.saved_snippets
        BackupPart.HiddenEmotes -> R.string.settings_hidden_emotes
        BackupPart.HiddenBadges -> R.string.backup_hidden_badges
        BackupPart.RecentEmotes -> R.string.backup_recent_emotes
    }

/**
 * When the last backup was saved, then saving and restoring one. [lastBackupAt] is in epoch
 * milliseconds, 0 without a backup and null until read; [status] says how the last step went.
 * While one is [restoring], a second file or a backup of the half-restored data has to wait.
 */
@Composable
internal fun BackupGroup(lastBackupAt: Long?, status: String?, onSave: () -> Unit, onOpen: () -> Unit, restoring: Boolean = false) {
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
                trailingContent = { OutlinedButton(onClick = onSave, enabled = !restoring) { Text(stringResource(R.string.backup_save)) } },
                colors = transparentItem(),
            )
        }
        item(R.string.backup_import) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.backup_import)) },
                supportingContent = { Text(stringResource(R.string.backup_import_hint)) },
                trailingContent = { OutlinedButton(onClick = onOpen, enabled = !restoring) { Text(stringResource(R.string.open)) } },
                colors = transparentItem(),
            )
        }
        status?.let { text ->
            item {
                ListItem(
                    headlineContent = { Text(text, color = MaterialTheme.colorScheme.primary) },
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
