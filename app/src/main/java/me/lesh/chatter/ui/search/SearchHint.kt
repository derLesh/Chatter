package me.lesh.chatter.ui.search

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.stringResource
import me.lesh.chatter.R
import me.lesh.chatter.ui.chat.ChatHint

/**
 * Over the chat while the user looks at a message a search found: the search's typed words, or
 * just "Search" without any, and a cross. A tap goes back to the search, the cross ends it. Hidden
 * while [words] is null.
 */
@Composable
internal fun SearchHint(words: String?, onReturn: () -> Unit, onEnd: () -> Unit, modifier: Modifier = Modifier) {
    val title = stringResource(R.string.chat_search_title)
    ChatHint(
        text = words?.ifBlank { title },
        icon = rememberVectorPainter(Icons.Default.Search),
        tapLabel = stringResource(R.string.chat_search_back),
        closeLabel = stringResource(R.string.chat_search_end),
        onTap = onReturn,
        onClose = onEnd,
        modifier = modifier,
    )
}
