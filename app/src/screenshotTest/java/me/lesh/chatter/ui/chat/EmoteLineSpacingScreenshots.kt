package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.tooling.preview.Preview
import coil3.ColorImage
import coil3.annotation.ExperimentalCoilApi
import coil3.compose.AsyncImagePreviewHandler
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.badges.Badge
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.LineSpacing
import me.lesh.chatter.settings.Settings

/*
 * Messages of several lines with an emote in one of them. Only the emote's line may grow; the
 * other lines keep the line spacing, the same as in the message without an emote. The badges have
 * spaces in their titles and must still sit as close together as in any message.
 */

private val badges = listOf(
    Badge("https://example.com/moderator", "Moderator"),
    Badge("https://example.com/subscriber", "1-Year Subscriber"),
    Badge("https://example.com/partner", "Verified Partner Badge"),
)

private val emote = Segment.EmoteSeg(Emote("Kappa", "25", "https://example.com/kappa", EmoteProvider.Twitch))

private const val LONG_TEXT = "this message is long enough to wrap onto a few lines, so the space between them shows"

private val messages = listOf(
    coffeeCatSays(Segment.Text(LONG_TEXT), badges = badges),
    coffeeCatSays(Segment.Text("$LONG_TEXT "), emote, badges = badges),
    coffeeCatSays(emote, Segment.Text(" $LONG_TEXT"), badges = badges),
    coffeeCatSays(Segment.Text("$LONG_TEXT "), emote, Segment.Text(" $LONG_TEXT"), badges = badges),
)

@OptIn(ExperimentalCoilApi::class)
@Composable
private fun EmoteLines(lineSpacing: LineSpacing) = ScreenshotMessages(
    messages,
    Settings(lineSpacing = lineSpacing),
    dark = true,
    pictures = AsyncImagePreviewHandler { ColorImage(Color(0xFFE8710A).toArgb(), width = 28, height = 28) },
)

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun EmoteLinesCompact() = EmoteLines(LineSpacing.Compact)

@PreviewTest
@Preview(widthDp = 360)
@Composable
fun EmoteLinesNormal() = EmoteLines(LineSpacing.Normal)
