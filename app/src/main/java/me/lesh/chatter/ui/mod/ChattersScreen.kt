package me.lesh.chatter.ui.mod

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.ui.screenViewModel

/**
 * Who is in [channel]'s chat, asked of Twitch when it opens and on Load again. A tap on a name
 * goes to [onMention] and back to the chat, which the menu opened it from; null while the user
 * only reads.
 */
@Composable
fun ChattersScreen(channel: String, onMention: ((ChatterList.Entry) -> Unit)?, onBack: () -> Unit) {
    val vm = screenViewModel(key = channel) { c ->
        ChattersViewModel(channel, c.channels.info, loginAllows = { c.chat.listsChatters }) { c.chat.chattersIn(channel) }
    }
    val chatters by vm.chatters.collectAsStateWithLifecycle()
    ChattersPage(
        channelName = vm.channelName.collectAsStateWithLifecycle().value,
        list = chatters.list,
        loading = chatters.loading,
        failed = chatters.failed,
        allowed = vm.allowed,
        onRefresh = vm::refresh,
        onPick = onMention?.let { mention ->
            { chatter ->
                mention(chatter)
                onBack()
            }
        },
        onBack = onBack,
    )
}

/**
 * The chatters of [list] in [channelName], by name, narrowed by the search above them. A
 * [failed] load keeps the list it had and says so; without [allowed] the login is too old.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChattersPage(
    channelName: String,
    list: ChatterList?,
    loading: Boolean,
    failed: Boolean,
    allowed: Boolean,
    onRefresh: () -> Unit,
    onPick: ((ChatterList.Entry) -> Unit)?,
    onBack: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val sorted = remember(list) { list?.entries.orEmpty().sortedBy { it.name.lowercase() } }
    val shown = remember(sorted, query) {
        if (query.isBlank()) sorted else sorted.filter { it.name.contains(query.trim(), ignoreCase = true) || it.login.contains(query.trim(), ignoreCase = true) }
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.chatters_title))
                        Text(
                            list?.let { pluralStringResource(R.plurals.chatters_count, it.total, it.total, channelName) } ?: channelName,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    if (allowed) {
                        IconButton(onClick = onRefresh, enabled = !loading) {
                            Icon(Icons.Default.Refresh, stringResource(R.string.chatters_refresh))
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (!allowed) {
                Message(stringResource(R.string.chatters_scopes))
                return@Column
            }
            if (list == null) {
                if (loading) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                } else {
                    Message(stringResource(R.string.chatters_failed))
                }
                return@Column
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                placeholder = { Text(stringResource(R.string.chatters_search)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
            val note = when {
                failed -> stringResource(R.string.chatters_failed)
                list.total > list.entries.size && query.isBlank() ->
                    pluralStringResource(R.plurals.chatters_more, list.total - list.entries.size, list.total - list.entries.size)
                onPick != null -> stringResource(R.string.chatters_hint)
                else -> null
            }
            if (note != null) Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
            when {
                sorted.isEmpty() -> Message(stringResource(R.string.chatters_none))
                shown.isEmpty() -> Message(stringResource(R.string.chatters_no_match))
                else -> LazyColumn(contentPadding = PaddingValues(vertical = 8.dp), modifier = Modifier.fillMaxSize()) {
                    items(shown, key = { it.login }) { chatter ->
                        ListItem(
                            colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                            headlineContent = { Text(chatter.name) },
                            // Only where it differs, as for names in other scripts.
                            supportingContent = chatter.login.takeIf { !it.equals(chatter.name, ignoreCase = true) }?.let { { Text(it) } },
                            modifier = if (onPick == null) Modifier else Modifier.clickable { onPick(chatter) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun Message(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                ImageVector.vectorResource(R.drawable.ic_group),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}
