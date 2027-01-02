package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.chat.WhisperLine
import me.lesh.chatter.settings.Settings

/*
 * Whispers in the chat between channel messages: one received, one sent, and a long one that wraps.
 */

private fun line(id: String, name: String, color: Long, text: String, whisper: WhisperLine? = null) = ChatItem(
    id = id,
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = name.lowercase(),
    displayName = name,
    color = color.toInt(),
    body = MessageBody.of(listOf(Segment.Text(text))),
    text = text,
    isOwn = whisper?.outgoing == true,
    whisper = whisper,
)

private val lines = listOf(
    line("1", "CoffeeCat", 0xFF1E90FF, "good morning everyone"),
    line("2", "Northlight", 0xFFFF7F50, "are you around later?", WhisperLine("pixelpal", "PixelPal", 0xFF2E8B57.toInt(), outgoing = false, partnerUserId = "7")),
    line("3", "PixelPal", 0xFF2E8B57, "sure, after the stream", WhisperLine("northlight", "Northlight", 0xFFFF7F50.toInt(), outgoing = true, partnerUserId = "7")),
    line("4", "CoffeeCat", 0xFF1E90FF, "that raid was huge"),
    line(
        "5",
        "Northlight",
        0xFFFF7F50,
        "great, then let's meet in my channel and plan the charity stream for next weekend",
        WhisperLine("pixelpal", "PixelPal", 0xFF2E8B57.toInt(), outgoing = false, partnerUserId = "7"),
    ),
)

@Composable
private fun WhisperLines(dark: Boolean) = ScreenshotMessages(lines, Settings(), dark)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun WhisperLinesLight() = WhisperLines(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun WhisperLinesDark() = WhisperLines(dark = true)
