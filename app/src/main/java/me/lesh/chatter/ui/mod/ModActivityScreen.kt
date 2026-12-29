package me.lesh.chatter.ui.mod

import android.content.res.Resources
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.chat.AppChatNotices
import me.lesh.chatter.chat.ModActivityEntry
import me.lesh.chatter.eventsub.EventSubPlan
import me.lesh.chatter.eventsub.ModAction
import me.lesh.chatter.ui.LocalTimeZone
import me.lesh.chatter.ui.fixedTopRow
import me.lesh.chatter.ui.phoneTimeFormat
import me.lesh.chatter.ui.screenViewModel
import java.util.Date

/** The mod activity page of [channel], over the chat. */
@Composable
fun ModActivityScreen(channel: String, onBack: () -> Unit) {
    val vm = screenViewModel(key = channel) { c ->
        ModActivityViewModel(
            channel = channel,
            channelInfo = c.channels.info,
            entries = c.chat.modActivity.entries,
            loginAllows = { EventSubPlan.readsModeration(c.auth.account?.scopes) },
        )
    }
    ModActivityPage(
        channelName = vm.channelName.collectAsStateWithLifecycle().value,
        entries = vm.entries.collectAsStateWithLifecycle().value,
        reportedByTwitch = vm.reportedByTwitch,
        onBack = onBack,
    )
}

/** Which of the actions the page shows. */
internal enum class ModActivityFilter(val label: Int) {
    All(R.string.mod_activity_all),
    Penalties(R.string.mod_activity_penalties),
    Deleted(R.string.mod_activity_deleted),
    Other(R.string.mod_activity_other),
    ;

    fun shows(action: ModAction): Boolean = this == All || this == of(action)

    companion object {
        fun of(action: ModAction): ModActivityFilter = when (action) {
            is ModAction.Ban, is ModAction.Timeout, is ModAction.Unban, is ModAction.Untimeout,
            is ModAction.Warn, is ModAction.UnbanRequest,
            -> Penalties
            is ModAction.Delete, ModAction.Clear -> Deleted
            is ModAction.Mode, is ModAction.Role, is ModAction.Raid, is ModAction.Unraid -> Other
        }
    }
}

/**
 * What mods did in [channelName] this session, newest first, narrowed by a row of filters. Without
 * [reportedByTwitch] the login is too old for Twitch to report it, and the page says how to fix that.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ModActivityPage(
    channelName: String,
    entries: List<ModActivityEntry>,
    reportedByTwitch: Boolean,
    onBack: () -> Unit,
) {
    // Saved by name, so the choice outlives turning the phone.
    var filterName by rememberSaveable { mutableStateOf(ModActivityFilter.All.name) }
    val filter = ModActivityFilter.valueOf(filterName)
    val shown = remember(entries, filter) { entries.filter { filter.shows(it.action) } }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.mod_activity_title))
                        Text(
                            channelName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (entries.isNotEmpty()) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                ) {
                    ModActivityFilter.entries.forEach {
                        FilterChip(
                            selected = it == filter,
                            onClick = { filterName = it.name },
                            label = { Text(stringResource(it.label)) },
                        )
                    }
                }
            }
            when {
                entries.isEmpty() -> EmptyActivity(
                    title = stringResource(R.string.mod_activity_empty),
                    hint = stringResource(if (reportedByTwitch) R.string.mod_activity_empty_hint else R.string.mod_activity_scopes, channelName),
                )
                shown.isEmpty() -> EmptyActivity(title = stringResource(R.string.mod_activity_filtered_empty), hint = null)
                else -> ActivityList(shown)
            }
        }
    }
}

@Composable
private fun ActivityList(entries: List<ModActivityEntry>) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val notices = remember(context) { AppChatNotices(context) }
    val zone = LocalTimeZone.current
    val clock = remember(context, zone) { phoneTimeFormat(context, zone) }
    LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
        fixedTopRow()
        items(entries, key = { it.id }) { entry ->
            ListItem(
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                leadingContent = { ActionIcon(entry.action) },
                headlineContent = { Text(describe(notices, resources, entry)) },
                supportingContent = detail(entry.action)?.let { { Text(it, maxLines = 3, overflow = TextOverflow.Ellipsis) } },
                trailingContent = {
                    Text(
                        clock.format(Date(entry.at)),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
            )
        }
    }
}

@Composable
private fun EmptyActivity(title: String, hint: String?) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                ImageVector.vectorResource(R.drawable.ic_gavel),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Text(title, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            hint?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ActionIcon(action: ModAction) {
    val icon = when (action) {
        is ModAction.Ban -> ImageVector.vectorResource(R.drawable.ic_gavel)
        is ModAction.Timeout -> ImageVector.vectorResource(R.drawable.ic_timer)
        is ModAction.Unban, is ModAction.Untimeout, is ModAction.UnbanRequest -> ImageVector.vectorResource(R.drawable.ic_lock_open)
        is ModAction.Warn -> Icons.Default.Warning
        is ModAction.Delete, ModAction.Clear -> Icons.Default.Delete
        is ModAction.Mode -> ImageVector.vectorResource(R.drawable.ic_shield)
        is ModAction.Role -> if (action.role == ModAction.RoleKind.Vip) Icons.Default.Star else Icons.Default.Person
        is ModAction.Raid, is ModAction.Unraid -> Icons.AutoMirrored.Filled.ArrowForward
    }
    Box(
        Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.secondaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
    }
}

/** The chat's own words for the action, with its reason left for [detail]. */
private fun describe(notices: AppChatNotices, resources: Resources, entry: ModActivityEntry): String =
    when (val action = entry.action) {
        is ModAction.Delete -> resources.getString(R.string.mod_delete, entry.moderator, action.target.name)
        is ModAction.Ban -> notices.describe(entry.moderator, action.copy(reason = null))
        is ModAction.Timeout -> notices.describe(entry.moderator, action.copy(reason = null))
        is ModAction.Warn -> notices.describe(entry.moderator, action.copy(reason = null))
        else -> notices.describe(entry.moderator, action)
    }.orEmpty()

/** The reason given, or what a deleted message said. */
@Composable
private fun detail(action: ModAction): String? = when (action) {
    is ModAction.Ban -> action.reason
    is ModAction.Timeout -> action.reason
    is ModAction.Warn -> action.reason
    is ModAction.Delete -> return action.text.ifBlank { null }
    else -> null
}?.let { stringResource(R.string.mod_activity_reason, it) }
