package me.lesh.chatter.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.BanEvasion
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Penalty
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.chat.Suspicion
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * The user card's moderate tab, with the message it is about, as a mod sees it: a monitored chatter
 * Twitch takes for a ban evader, one whose status is not known, and chatters seen timed out or banned.
 */

private val tapped = ChatItem(
    id = "1",
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = "northlight",
    displayName = "Northlight",
    color = 0xFFFF7F50.toInt(),
    body = MessageBody.of(listOf(Segment.Text("FOLLOW MY CHANNEL!!! follow follow follow, everyone come over"))),
    suspicion = Suspicion(LowTrust.Monitored, BanEvasion.Likely),
)

private val tappedLong = tapped.copy(
    id = "2",
    suspicion = null,
    body = MessageBody.of(
        listOf(
            Segment.Text(
                "you are all so bad at this game, the streamer too, no idea why anyone watches here, " +
                    "go somewhere else, you learn nothing here and it does not get better",
            ),
        ),
    ),
)

@Composable
private fun Moderate(dark: Boolean, item: ChatItem = tapped, penalty: Penalty? = null) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        val imageLoader = remember { ImageLoader(context) }
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            val style = rememberChatStyle(Settings(), nicknames = emptyMap())
            ModeratePage(
                message = { QuotedMessage(item, style, imageLoader) },
                canDelete = true,
                onDelete = {},
                onTimeout = {},
                onCustomTimeout = {},
                onBan = {},
                onBanWithReason = {},
                penalty = penalty,
                lowTrust = item.suspicion?.status,
                onLowTrust = {},
            )
        }
    }
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun ModeratePageLight() = Moderate(dark = false)

@PreviewTest
@Preview(widthDp = 400, locale = "de")
@Composable
fun ModeratePageDarkGerman() = Moderate(dark = true)

/** A small phone with larger text: the longest German labels and the + must still fit. */
@PreviewTest
@Preview(widthDp = 360, fontScale = 1.3f, locale = "de")
@Composable
fun ModeratePageSmallLargeText() = Moderate(dark = false, item = tappedLong)

/** The narrowest window with the largest text: a label that cannot fit takes two lines, keeping its unit. */
@PreviewTest
@Preview(widthDp = 320, fontScale = 2f, locale = "de")
@Composable
fun ModeratePageNarrowLargestText() = Moderate(dark = false)

/** Half a second over 8:12, so the countdown reads 8:13 if rendering starts within that half second. */
private fun timedOut() = System.currentTimeMillis().let { Penalty.TimedOut(from = it, until = it + 492_500) }

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun ModeratePageTimedOut() = Moderate(dark = false, penalty = timedOut())

@PreviewTest
@Preview(widthDp = 400, locale = "de")
@Composable
fun ModeratePageBannedDarkGerman() = Moderate(dark = true, penalty = Penalty.Banned)
