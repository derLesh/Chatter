package me.lesh.chatter.ui.channels

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.ui.Form
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.rememberFormDraft
import me.lesh.chatter.ui.theme.LiveRed

/**
 * Finds a channel by name as it is typed, with the ones the user moderates first; a tap on a result
 * or Add takes it.
 */
@Composable
fun AddChannelSheet(
    search: suspend (String) -> ChannelSearch,
    loadModerated: suspend () -> List<HelixChannelSearch>,
    imageLoader: ImageLoader,
    /** Without what was found for a name that was typed. */
    onAdd: (login: String, found: HelixChannelSearch?) -> Unit,
    onDismiss: () -> Unit,
) {
    val draft = rememberFormDraft(Form.AddChannel)
    var query by draft.field("name", "")
    var results by remember { mutableStateOf<List<HelixChannelSearch>>(emptyList()) }
    // The query the results belong to; until they arrive, "nothing found" would be a lie.
    var resultsFor by remember { mutableStateOf<String?>(null) }
    var whyNone by remember { mutableIntStateOf(R.string.add_channel_none_found) }
    var moderated by remember { mutableStateOf<List<HelixChannelSearch>>(emptyList()) }
    val suggestions = remember(query, moderated, results, resultsFor) { channelSuggestions(query, moderated, results, resultsFor) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { moderated = loadModerated() }
    LaunchedEffect(query) {
        delay(300) // debounce typing
        val answer = search(query)
        results = (answer as? ChannelSearch.Found)?.channels.orEmpty()
        whyNone = when (answer) {
            is ChannelSearch.Found -> R.string.add_channel_none_found
            ChannelSearch.NeedsLogin -> R.string.add_channel_search_login
            ChannelSearch.Failed -> R.string.add_channel_search_failed
        }
        resultsFor = query
    }

    FormSheet(
        title = stringResource(R.string.add_channel),
        confirmLabel = stringResource(R.string.add),
        onConfirm = { onAdd(query, null) },
        onDismiss = onDismiss,
        draft = draft,
        confirmEnabled = query.isNotBlank(),
        focusOnOpen = focus,
    ) { finish ->
        item(key = "field") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text(stringResource(R.string.channel_name)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (query.isNotBlank()) finish { onAdd(query, null) } }),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).focusRequester(focus),
            )
        }
        if (suggestions.isEmpty() && query.isNotBlank() && resultsFor == query) {
            item(key = "none") {
                Text(
                    stringResource(whyNone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
        items(suggestions, key = { "result:${it.channel.id}" }) { suggestion ->
            val r = suggestion.channel
            ChannelResultRow(r, stringResource(R.string.add_channel_named, r.displayName), imageLoader, onPick = { finish { onAdd(r.login, r) } }) {
                if (suggestion.moderated) {
                    Text(
                        stringResource(R.string.add_channel_moderated),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(end = 8.dp),
                    )
                }
                if (r.isLive) Text(stringResource(R.string.live), color = LiveRed, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

/** A channel Twitch's search found, with what [trailing] adds behind its name. */
@Composable
internal fun ChannelResultRow(
    channel: HelixChannelSearch,
    clickLabel: String,
    imageLoader: ImageLoader,
    onPick: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = clickLabel, onClick = onPick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        AsyncImage(
            model = channel.thumbnailUrl,
            contentDescription = null,
            imageLoader = imageLoader,
            modifier = Modifier.size(40.dp).clip(CircleShape),
        )
        Spacer(Modifier.width(12.dp))
        Text(
            channel.displayName,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        trailing()
    }
}
