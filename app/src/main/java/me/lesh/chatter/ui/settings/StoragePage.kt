package me.lesh.chatter.ui.settings

import android.text.format.Formatter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.Stats
import me.lesh.chatter.stats.Traffic
import me.lesh.chatter.storage.StorageReport
import java.text.NumberFormat

/** What Chatter keeps on the phone and what it downloads; the cache can be cleared here. */
@Composable
internal fun StoragePage(settings: Settings, vm: SettingsViewModel, storage: StorageViewModel) {
    val scope = rememberCoroutineScope()
    val stats by storage.stats.collectAsStateWithLifecycle()
    var report by remember { mutableStateOf<StorageReport?>(null) }
    var clearing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { report = storage.measure() }

    val saving by storage.saveData.collectAsStateWithLifecycle()
    MobileDataGroup(settings.mobileData, saving, vm::setMobileData)
    StorageGroup(report, settings.recentUploadsKept, clearing) {
        clearing = true
        scope.launch {
            storage.clearCache()
            report = storage.measure()
            clearing = false
        }
    }
    DataUsedGroup(
        today = remember(stats) { stats.trafficOver(1) },
        week = remember(stats) { stats.trafficOver(Stats.KEEP_DAYS) },
    )
}

/** The space Chatter takes, in total and by part. [report] is null while measuring. */
@Composable
internal fun StorageGroup(report: StorageReport?, recentUploadsKept: Int, clearing: Boolean, onClear: () -> Unit) {
    val total = report?.total
    SettingsGroup(R.string.storage_group) {
        item { TotalRow(total, stringResource(R.string.storage_total)) }
        item(R.string.storage_clear_cache) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.storage_clear_cache)) },
                supportingContent = { Text(stringResource(R.string.storage_clear_cache_hint)) },
                trailingContent = {
                    OutlinedButton(enabled = !clearing, onClick = onClear) { Text(stringResource(R.string.storage_clear)) }
                },
                colors = transparentItem(),
            )
        }
        item { SizeRow(R.string.storage_images, stringResource(R.string.storage_images_hint), report?.images, total) }
        item { SizeRow(R.string.storage_emote_lists, stringResource(R.string.storage_emote_lists_hint), report?.emoteLists, total) }
        item { SizeRow(R.string.storage_bot_commands, stringResource(R.string.storage_bot_commands_hint), report?.botCommands, total) }
        item { SizeRow(R.string.storage_seventv_names, stringResource(R.string.storage_seventv_names_hint), report?.sevenTvNames, total) }
        item { SizeRow(R.string.storage_saved, stringResource(R.string.storage_saved_hint), report?.otherSaved, total) }
        item { SizeRow(R.string.storage_logs, stringResource(R.string.storage_logs_hint), report?.logs, total) }
        item { SizeRow(R.string.storage_saved_messages, stringResource(R.string.storage_saved_messages_hint), report?.savedMessages, total) }
        item { SizeRow(R.string.storage_whispers, stringResource(R.string.storage_whispers_hint), report?.whispers, total) }
        item {
            SizeRow(
                R.string.settings_recent_uploads,
                pluralStringResource(R.plurals.storage_recent_uploads_hint, recentUploadsKept, NumberFormat.getIntegerInstance().format(recentUploadsKept)),
                report?.recentUploads,
                total,
            )
        }
        item { SizeRow(R.string.storage_app, stringResource(R.string.storage_app_hint), report?.app, total) }
    }
}

/** What Chatter downloaded and sent, in total and by whether it was open. */
@Composable
internal fun DataUsedGroup(today: Traffic, week: Traffic) {
    val total = week.open + week.background
    SettingsGroup(R.string.settings_stats_group_data) {
        item { TotalRow(total, stringResource(R.string.data_last_week)) }
        item { SizeRow(R.string.settings_stats_data_open, stringResource(R.string.data_today, fileSize(today.open)), week.open, total) }
        item {
            SizeRow(
                R.string.settings_stats_data_background,
                stringResource(R.string.data_today, fileSize(today.background)),
                week.background,
                total,
            )
        }
    }
}

@Composable
private fun fileSize(bytes: Long?): String =
    if (bytes == null) "–" else Formatter.formatShortFileSize(LocalContext.current, bytes)

/** The sum of the rows below it; [bytes] is null while measuring, or where Android did not say. */
@Composable
private fun TotalRow(bytes: Long?, label: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp).semantics(mergeDescendants = true) {}) {
        Text(fileSize(bytes), style = MaterialTheme.typography.headlineMedium)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** One part of [total] with its share as a bar; null as in [TotalRow]. */
@Composable
private fun SizeRow(title: Int, hint: String, bytes: Long?, total: Long?) {
    Column {
        ListItem(
            headlineContent = { Text(stringResource(title)) },
            supportingContent = { Text(hint) },
            trailingContent = { Text(fileSize(bytes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium) },
            colors = transparentItem(),
        )
        ShareBar(
            share = if (bytes == null || total == null || total <= 0) 0f else bytes.toFloat() / total,
            modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
        )
    }
}

/** Only for the eye: the sizes next to it say the same. Anything above nothing shows as a dot. */
@Composable
private fun ShareBar(share: Float, modifier: Modifier) {
    val shown by animateFloatAsState(share.coerceIn(0f, 1f), MaterialTheme.motionScheme.slowEffectsSpec(), label = "share")
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    val bar = MaterialTheme.colorScheme.primary
    Canvas(modifier.fillMaxWidth().height(4.dp)) {
        val round = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = round)
        if (shown > 0f) {
            val width = (size.width * shown).coerceAtLeast(size.height)
            val left = if (layoutDirection == LayoutDirection.Rtl) size.width - width else 0f
            drawRoundRect(bar, Offset(left, 0f), Size(width, size.height), round)
        }
    }
}

internal val MOBILE_DATA = listOf(
    MobileData.Normal to R.string.mobile_data_normal,
    MobileData.SaveData to R.string.mobile_data_save,
)

/**
 * Behaviour on mobile data. The row says when Data Saver is on, since the phone saves data then
 * regardless of the choice here.
 */
@Composable
internal fun MobileDataGroup(selected: MobileData, saving: Boolean, onPick: (MobileData) -> Unit) {
    SettingsGroup(R.string.settings_group_mobile_data) {
        item(R.string.settings_mobile_data) {
            ChoiceItem(
                title = R.string.settings_mobile_data,
                value = selected,
                options = MOBILE_DATA.map { it.first },
                label = { choice ->
                    val name = stringResource(MOBILE_DATA.first { it.first == choice }.second)
                    // With Save data chosen, that is why data is saved, whatever Android's Data Saver says.
                    if (saving && choice == MobileData.Normal && selected == MobileData.Normal) stringResource(R.string.mobile_data_saver_on, name) else name
                },
                onPick = onPick,
                hint = R.string.settings_mobile_data_hint,
            )
        }
    }
}
