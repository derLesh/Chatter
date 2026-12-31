package me.lesh.chatter.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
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
import me.lesh.chatter.ui.channels.ChannelSearch
import me.lesh.chatter.ui.rememberFormDraft

/**
 * Blocks someone who is not on screen. Twitch has no user search, so the channel search stands in;
 * a full name typed works for everyone else.
 */
@Composable
fun BlockUserSheet(
    search: suspend (String) -> ChannelSearch,
    alreadyBlocked: Set<String>,
    imageLoader: ImageLoader,
    onBlock: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val draft = rememberFormDraft(Form.BlockUser)
    var query by draft.field("name", "")
    var results by remember { mutableStateOf<List<HelixChannelSearch>>(emptyList()) }
    // The query the results belong to; until they arrive, "nothing found" would be a lie.
    var resultsFor by remember { mutableStateOf<String?>(null) }
    var whyNone by remember { mutableIntStateOf(R.string.block_user_none_found) }
    val focus = remember { FocusRequester() }

    LaunchedEffect(query) {
        delay(300) // debounce typing
        val answer = search(query)
        results = (answer as? ChannelSearch.Found)?.channels.orEmpty().filterNot { it.login.lowercase() in alreadyBlocked }
        whyNone = when (answer) {
            is ChannelSearch.Found -> R.string.block_user_none_found
            ChannelSearch.NeedsLogin -> R.string.block_user_login
            ChannelSearch.Failed -> R.string.block_user_search_failed
        }
        resultsFor = query
    }

    FormSheet(
        title = stringResource(R.string.block_user_title),
        confirmLabel = stringResource(R.string.action_block),
        onConfirm = { onBlock(query) },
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
                label = { Text(stringResource(R.string.block_user_name)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (query.isNotBlank()) finish { onBlock(query) } }),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).focusRequester(focus),
            )
        }
        if (results.isEmpty() && query.isNotBlank() && resultsFor == query) {
            item(key = "none") {
                Text(
                    stringResource(whyNone),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
        items(results, key = { "result:${it.id}" }) { r ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClickLabel = stringResource(R.string.block_user_named, r.displayName)) {
                        finish { onBlock(r.login) }
                    }
                    .padding(horizontal = 4.dp, vertical = 8.dp),
            ) {
                AsyncImage(
                    model = r.thumbnailUrl,
                    contentDescription = null,
                    imageLoader = imageLoader,
                    modifier = Modifier.size(40.dp).clip(CircleShape),
                )
                Spacer(Modifier.width(12.dp))
                Text(
                    r.displayName,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

/** Unblocking is easy to hit by accident, so it asks first. */
@Composable
fun ConfirmUnblockSheet(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    FormSheet(
        title = stringResource(R.string.unblock_confirm_title),
        text = stringResource(R.string.unblock_confirm_text, name),
        confirmLabel = stringResource(R.string.action_unblock),
        onConfirm = onConfirm,
        onDismiss = onDismiss,
    )
}
