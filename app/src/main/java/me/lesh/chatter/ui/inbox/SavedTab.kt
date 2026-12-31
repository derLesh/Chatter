package me.lesh.chatter.ui.inbox

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.ui.Form
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.chat.ChatStyle
import me.lesh.chatter.ui.chat.MessageRow
import me.lesh.chatter.ui.chat.over
import me.lesh.chatter.ui.chat.withoutAttachments
import me.lesh.chatter.ui.rememberFormDraft

/** What a saved message's menu can do with it. */
internal class SavedMessageActions(
    val onCopy: (SavedMessage) -> Unit,
    val onOpen: (SavedMessage) -> Unit,
    val onKeepAsSnippet: (SavedMessage) -> Unit,
    val onRemove: (SavedMessage) -> Unit,
    /** False for a message whose channel is not open, which has no chat to scroll. */
    val canOpen: (SavedMessage) -> Boolean,
)

/**
 * The user's snippets, then the messages they saved, newest first. Both sections are always there,
 * each with a line on what it holds and, while empty, on how something gets there: a first look
 * should tell what the tab is for. A message is drawn as the chat draws it once [drawn] has it, by
 * id, and as plain text until then.
 */
@Composable
internal fun SavedList(
    snippets: List<Snippet>,
    messages: List<SavedMessage>,
    drawn: Map<String, ChatItem>,
    style: ChatStyle,
    info: Map<String, ChannelInfo>,
    imageLoader: ImageLoader,
    onNewSnippet: () -> Unit,
    onEditSnippet: (Snippet) -> Unit,
    actions: SavedMessageActions,
    list: LazyListState = rememberLazyListState(),
) {
    LazyColumn(
        state = list,
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        heading("snippets", R.string.saved_snippets, R.string.saved_snippets_hint) {
            val newSnippet = stringResource(R.string.snippet_new)
            TextButton(onClick = onNewSnippet, modifier = Modifier.semantics { contentDescription = newSnippet }) {
                Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.saved_snippet_add), modifier = Modifier.padding(start = 6.dp))
            }
        }
        if (snippets.isEmpty()) {
            none("snippets-none", R.string.saved_snippets_none)
        } else {
            tiles(snippets, key = { "s-" + it.id }) { snippet ->
                val edit = stringResource(R.string.saved_snippet_edit_action)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(onClickLabel = edit) { onEditSnippet(snippet) }
                        .padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
                ) {
                    Text(
                        snippet.text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TileIcon(Icons.Default.Edit)
                }
            }
        }
        heading("messages", R.string.saved_messages, R.string.saved_messages_hint)
        if (messages.isEmpty()) {
            none("messages-none", R.string.saved_messages_none)
        } else {
            tiles(messages, key = { "m-" + it.id }) { message ->
                SavedMessageTile(message, drawn[message.id], style, info, imageLoader, actions)
            }
        }
    }
}

/** A section's title with a line under it on what it holds, and [action] beside the title. */
private fun LazyListScope.heading(key: String, title: Int, hint: Int, action: (@Composable () -> Unit)? = null) {
    item(key = key, contentType = "heading") {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, top = 20.dp, bottom = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 40.dp)) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                action?.invoke()
            }
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(end = 16.dp),
            )
        }
    }
}

/** Where a section's tiles would be, while it has none: how one gets there. */
private fun LazyListScope.none(key: String, text: Int) {
    item(key = key, contentType = "none") {
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(OUTER_CORNER))
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 16.dp, vertical = 16.dp),
        )
    }
}

/** What a tap on the tile does, shown at its end; the tile itself takes the tap. */
@Composable
private fun TileIcon(icon: ImageVector) {
    Icon(
        icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp).size(20.dp),
    )
}

/** Tiles in one block, like the inbox's days: strong outer corners and slight ones between. */
@OptIn(ExperimentalFoundationApi::class)
private fun <T> LazyListScope.tiles(entries: List<T>, key: (T) -> String, row: @Composable (T) -> Unit) {
    itemsIndexed(entries, key = { _, entry -> key(entry) }, contentType = { _, _ -> "tile" }) { i, entry ->
        val top = if (i == 0) OUTER_CORNER else INNER_CORNER
        val bottom = if (i == entries.lastIndex) OUTER_CORNER else INNER_CORNER
        Box(
            Modifier
                .animateItem()
                .padding(bottom = if (i == entries.lastIndex) 0.dp else 2.dp)
                .clip(RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)),
        ) { row(entry) }
    }
}

/** Where and when it was said over the message; a tap opens what can be done with it, as the dots say. */
@Composable
private fun SavedMessageTile(
    message: SavedMessage,
    item: ChatItem?,
    style: ChatStyle,
    info: Map<String, ChannelInfo>,
    imageLoader: ImageLoader,
    actions: SavedMessageActions,
) {
    var menuOpen by remember { mutableStateOf(false) }
    val tile = MaterialTheme.colorScheme.surfaceContainer
    // The line above says when, with the day; the clock time in front would only repeat it. No
    // pictures or post cards: a restored backup could make opening the tab fetch any link.
    val tileStyle = remember(style, tile) { style.over(tile).withoutAttachments().copy(timestamps = TimestampFormat.Off) }
    val more = stringResource(R.string.saved_message_options_action)
    Box {
        Column(
            Modifier
                .fillMaxWidth()
                .background(tile)
                .clickable(onClickLabel = more) { menuOpen = true }
                .padding(vertical = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp, end = 12.dp)) {
                Text(
                    stringResource(R.string.saved_in_channel, info[message.channel]?.displayName ?: message.channel, shortWhen(message.timestamp)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                TileIcon(Icons.Default.MoreVert)
            }
            Box(Modifier.padding(horizontal = 4.dp)) {
                if (item != null) MessageRow(item, tileStyle, imageLoader, onGesture = null)
                else Text(
                    "${message.displayName}: ${message.text}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                )
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            val close = { action: (SavedMessage) -> Unit -> menuOpen = false; action(message) }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_copy)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_content_copy), contentDescription = null) },
                onClick = { close(actions.onCopy) },
            )
            if (actions.canOpen(message)) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.saved_open_in_chat)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_open_in_new), contentDescription = null) },
                    onClick = { close(actions.onOpen) },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.saved_keep_as_snippet)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_edit_note), contentDescription = null) },
                onClick = { close(actions.onKeepAsSnippet) },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.saved_remove)) },
                leadingIcon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
                onClick = { close(actions.onRemove) },
            )
        }
    }
}

/** Writes a new snippet, or changes [snippet] or deletes it. */
@Composable
internal fun SnippetSheet(
    snippet: Snippet?,
    onSave: (String) -> Unit,
    onDelete: () -> Unit,
    onDismiss: () -> Unit,
) {
    val initial = snippet?.text.orEmpty()
    val draft = rememberFormDraft(Form.Snippet, snippet?.id.orEmpty())
    var text by draft.field("text", TextFieldValue(initial, TextRange(initial.length)), TextFieldValue.Saver)
    val focus = remember { FocusRequester() }
    FormSheet(
        title = stringResource(if (snippet == null) R.string.snippet_new else R.string.snippet_edit),
        confirmLabel = stringResource(R.string.save),
        onConfirm = { onSave(text.text) },
        onDismiss = onDismiss,
        draft = draft,
        confirmEnabled = text.text.isNotBlank(),
        focusOnOpen = focus,
        titleAction = if (snippet == null) null else (
            { finish ->
                IconButton(onClick = { finish(onDelete) }) {
                    Icon(Icons.Outlined.Delete, contentDescription = stringResource(R.string.snippet_delete), tint = MaterialTheme.colorScheme.error)
                }
            }
            ),
    ) {
        item(key = "snippet") {
            OutlinedTextField(
                value = text,
                onValueChange = { value ->
                    text = if (SendLimits.length(value.text) <= SendLimits.MAX_LENGTH) value else {
                        val cut = SendLimits.cut(value.text)
                        TextFieldValue(cut, TextRange(cut.length))
                    }
                },
                minLines = 3,
                maxLines = 8,
                placeholder = { Text(stringResource(R.string.snippet_placeholder)) },
                supportingText = { Text(stringResource(R.string.snippet_hint)) },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp).focusRequester(focus),
            )
        }
    }
}
