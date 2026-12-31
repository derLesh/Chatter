package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.eventsub.HoldReason
import me.lesh.chatter.settings.Settings

/*
 * Messages AutoMod holds, between ordinary ones, as a mod sees them in the chat: three still open,
 * one another mod denied, and one allowed, followed by the message itself.
 */

private fun message(id: String, name: String, color: Long, text: String, hold: AutoModHold? = null) = ChatItem(
    id = id,
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = name.lowercase(),
    displayName = name,
    color = color.toInt(),
    body = MessageBody.of(listOf(Segment.Text(text))),
    text = text,
    autoMod = hold,
)

private val chat = listOf(
    message("1", "CoffeeCat", 0xFF1E90FF, "good morning everyone"),
    message(
        "automod-2",
        "Northlight",
        0xFFFF7F50,
        "you are all so bad at this game",
        AutoModHold("2", HoldReason.AutoMod("bullying", 2), owner = "1"),
    ),
    message(
        "automod-5",
        "SunnyOtter",
        0xFFBA55D3,
        "my drawing is on example.com",
        AutoModHold("5", HoldReason.BlockedLink, owner = "1"),
    ),
    message("automod-6", "LateLatte", 0xFF20B2AA, "is this on purpose?", AutoModHold("6", HoldReason.Other, owner = "1")),
    message(
        "automod-3",
        "PixelPal",
        0xFF2E8B57,
        "buy followers at example dot com",
        AutoModHold("3", HoldReason.BlockedTerm, owner = "1", state = AutoModHold.State.Denied, decidedBy = "ModMarie"),
    ),
    message(
        "automod-4",
        "QuietFox",
        0xFFDAA520,
        "that boss fight was brutal",
        AutoModHold("4", HoldReason.AutoMod("smartdetection", 2), owner = "1", state = AutoModHold.State.Allowed, decidedBy = "ModMarie"),
    ),
    message("4", "QuietFox", 0xFFDAA520, "that boss fight was brutal"),
)

@Composable
private fun AutoModLines(dark: Boolean) = ScreenshotMessages(chat, Settings(), dark)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun AutoModLinesLight() = AutoModLines(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun AutoModLinesDark() = AutoModLines(dark = true)

@PreviewTest
@Preview(widthDp = 400, locale = "de")
@Composable
fun AutoModLinesDarkGerman() = AutoModLines(dark = true)
