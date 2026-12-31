package me.lesh.chatter.ui.settings

import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.res.stringResource
import coil3.ImageLoader
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.ui.Form
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.channels.ChannelResultRow
import me.lesh.chatter.ui.channels.ChannelSearch
import me.lesh.chatter.ui.nameField
import me.lesh.chatter.ui.noneFound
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
        nameField(R.string.block_user_name, query, { query = it }, focus) { if (query.isNotBlank()) finish { onBlock(query) } }
        if (results.isEmpty() && query.isNotBlank() && resultsFor == query) {
            noneFound(whyNone)
        }
        items(results, key = { "result:${it.id}" }) { r ->
            ChannelResultRow(r, stringResource(R.string.block_user_named, r.displayName), imageLoader, onPick = { finish { onBlock(r.login) } })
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
