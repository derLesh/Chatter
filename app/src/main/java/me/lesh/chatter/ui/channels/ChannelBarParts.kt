package me.lesh.chatter.ui.channels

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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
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

/** How long a stream runs since [since], in whole minutes; null in its first minute. */
internal fun minutesLive(since: Long, now: Long): Int? = ((now - since) / 60_000).toInt().takeIf { it > 0 }

/** "for 2 h 14 min", moving on while it is on screen; null in the stream's first minute. */
@Composable
internal fun liveFor(since: Long): String? {
    val lifecycle = LocalLifecycleOwner.current
    var now by remember(since) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(since, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(60_000 - (now - since).mod(60_000L))
            }
        }
    }
    val minutes = minutesLive(since, now) ?: return null
    return if (minutes < 60) stringResource(R.string.live_for_minutes, minutes)
    else stringResource(R.string.live_for_hours, minutes / 60, minutes % 60)
}

fun formatViewers(n: Int): String = when {
    // From here on the thousands would round up to "1000.0K".
    n >= 999_950 -> String.format(java.util.Locale.getDefault(), "%.1fM", n / 1_000_000f)
    n >= 1_000 -> String.format(java.util.Locale.getDefault(), "%.1fK", n / 1_000f)
    else -> n.toString()
}
