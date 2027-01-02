package me.lesh.chatter.ui.channels

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatRole

/** Twitch's colors for the roles it gives a badge; null for a plain viewer. */
internal val ChatRole.color: Color?
    get() = when (this) {
        ChatRole.Broadcaster -> Color(0xFFE91916)
        ChatRole.Moderator -> Color(0xFF00AD03)
        ChatRole.Vip -> Color(0xFFE005B9)
        ChatRole.Viewer -> null
    }

/** The role's name; null for a plain viewer. */
internal val ChatRole.label: Int?
    get() = when (this) {
        ChatRole.Broadcaster -> R.string.role_broadcaster
        ChatRole.Moderator -> R.string.role_moderator
        ChatRole.Vip -> R.string.role_vip
        ChatRole.Viewer -> null
    }

/** An entry of a page's menu that opens something to read about its chat. */
class ReadingEntry(@StringRes val label: Int, @DrawableRes val icon: Int, val onClick: () -> Unit)

/**
 * What a page's menu offers someone who only reads: with the input its menu is gone, which has
 * these otherwise. Unban requests stay away, as they are there to be answered.
 */
internal fun readingEntries(
    moderates: Boolean,
    listsChatters: Boolean,
    onSearch: () -> Unit,
    onModActivity: () -> Unit,
    onChatters: () -> Unit,
): List<ReadingEntry> = listOfNotNull(
    ReadingEntry(R.string.chat_search_title, R.drawable.ic_search, onSearch),
    ReadingEntry(R.string.mod_activity_title, R.drawable.ic_gavel, onModActivity).takeIf { moderates },
    ReadingEntry(R.string.chatters_title, R.drawable.ic_group, onChatters).takeIf { moderates && listsChatters },
)

/** Next to a page's name: it has an unsent draft. */
@Composable
internal fun DraftMark() {
    Icon(
        Icons.Default.Edit,
        contentDescription = stringResource(R.string.draft_waiting),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(14.dp),
    )
}

/**
 * The inbox button with its unread count. The count lies over the button rather than in it: an
 * [IconButton] clips its content to its round shape, which cut off any count of two digits.
 */
@Composable
internal fun InboxButton(unread: Int, onClick: () -> Unit) {
    Box(contentAlignment = Alignment.Center) {
        IconButton(onClick = onClick) {
            Icon(Icons.Default.MailOutline, contentDescription = stringResource(R.string.inbox_title))
        }
        // An empty stand-in of the icon's size, so the count sits where it would on the icon itself.
        if (unread > 0) BadgedBox(badge = { Badge { Text(formatCount(unread)) } }) { Spacer(Modifier.size(24.dp)) }
    }
}

internal fun formatCount(n: Int): String = if (n > 999) "999+" else n.toString()

fun formatViewers(n: Int): String = when {
    // From here on the thousands would round up to "1000.0K".
    n >= 999_950 -> String.format(java.util.Locale.getDefault(), "%.1fM", n / 1_000_000f)
    n >= 1_000 -> String.format(java.util.Locale.getDefault(), "%.1fK", n / 1_000f)
    else -> n.toString()
}
