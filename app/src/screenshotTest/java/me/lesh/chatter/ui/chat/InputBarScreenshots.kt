package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ArgumentHint
import me.lesh.chatter.chat.BotArgument
import me.lesh.chatter.chat.BotUsage
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRole
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.SlowWait
import me.lesh.chatter.chat.TwitchCommands
import me.lesh.chatter.chat.UsageForm
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.Suggestion
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * The input while a command is typed: a bot's with its hint on the input and made-up names above
 * it, Twitch's while a mod types its name, and /timeout at its length. Answering someone, the reply
 * lies between the names and the hint, out or pulled down, and right on the input before anything
 * is typed. And while the chat reconnects: the send button with its cloud, and with a message
 * waiting for the connection. In slow mode, the send button's seconds in their ring, two thirds
 * left; and the characters left, counted from the first one. In a combined chat that lost the
 * channel a text was written for, the card asking for another, also narrow and in German.
 */

private val REMIND_HINT = ArgumentHint(
    command = "!remind",
    forms = listOf(
        UsageForm(listOf(BotArgument("<user>", namesSomeone = true), BotArgument("<text>")), current = 0),
        UsageForm(listOf(BotArgument("<user>", namesSomeone = true), BotArgument("in:<time>"), BotArgument("<text>")), current = 0),
    ),
    description = "Reminds someone the next time they write",
    namesSomeone = true,
)

private val NAMES = listOf("northlight", "coffeecat", "mila").map { Suggestion.ArgumentSuggestion(it) }

private val ANSWERED = ChatItem(
    id = "m1",
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = "northlight",
    displayName = "northlight",
    text = "Remind me about the raffle later",
)

@Composable
private fun Typing(
    typed: String,
    suggestions: List<Suggestion>,
    hint: ArgumentHint?,
    dark: Boolean,
    replyTo: ChatItem? = null,
    tucked: Boolean = false,
    connected: Boolean = true,
    sending: Boolean = false,
    slowWait: SlowWait? = null,
    alwaysCountCharacters: Boolean = false,
    lostChannel: String? = null,
) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        Surface(color = MaterialTheme.colorScheme.background) {
            // Room above the input, where the hint and the suggestions lie over the chat.
            Box(Modifier.fillMaxWidth().height(if (replyTo != null) 280.dp else 200.dp), contentAlignment = Alignment.BottomCenter) {
                InputBar(
                    value = TextFieldValue(typed, TextRange(typed.length)),
                    onValueChange = {},
                    enabled = true,
                    replyTo = replyTo,
                    suggestions = suggestions,
                    imageLoader = remember { ImageLoader(context) },
                    onSuggestion = {},
                    onCancelReply = null,
                    emotePicker = null,
                    onSend = {},
                    recentlySent = { emptyList() },
                    onReuseSent = {},
                    suggestionsOverChat = true,
                    argumentHint = hint,
                    tuckedHint = hint?.command?.takeIf { tucked },
                    connected = connected,
                    sending = sending,
                    slowWait = slowWait,
                    alwaysCountCharacters = alwaysCountCharacters,
                    sendChannels = if (lostChannel == null) emptyList() else listOf("northlight", "coffeecat", "mila"),
                    lostChannel = lostChannel,
                    // A fixed time, so the ring is drawn alike on every run.
                    clock = { NOW },
                )
            }
        }
    }
}

@Composable
private fun TypingCommand(dark: Boolean) = Typing("!remind ", NAMES, REMIND_HINT, dark)

@Composable
private fun TypingTwitchCommand(dark: Boolean) {
    val commands = TwitchCommands { "" }.suggest("/", ChatRole.Moderator).map { Suggestion.CommandSuggestion(it) }
    Typing("/", commands, null, dark)
}

@Composable
private fun TypingTimeout(dark: Boolean) {
    val typed = "/timeout northlight "
    val context = LocalContext.current
    val hint = TwitchCommands(context::getString).hint(BotUsage.typed(typed, typed.length)!!, ChatRole.Moderator)!!
    Typing(typed, hint.choices.map { Suggestion.ArgumentSuggestion(it) }, hint, dark)
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingCommandLight() = TypingCommand(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingCommandDark() = TypingCommand(dark = true)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingTwitchCommandLight() = TypingTwitchCommand(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingTwitchCommandDark() = TypingTwitchCommand(dark = true)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingTimeoutLight() = TypingTimeout(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingTimeoutDark() = TypingTimeout(dark = true)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun OfflineLight() = Typing("gg that was close", emptyList(), null, dark = false, connected = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun OfflineDark() = Typing("gg that was close", emptyList(), null, dark = true, connected = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun OfflineEmptyDark() = Typing("", emptyList(), null, dark = true, connected = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun WaitingForConnectionDark() = Typing("gg that was close", emptyList(), null, dark = true, connected = false, sending = true)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun ReplyingWithCommand() = Typing("!remind ", NAMES, REMIND_HINT, dark = false, replyTo = ANSWERED)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun ReplyingWithCommandTucked() = Typing("!remind ", NAMES, REMIND_HINT, dark = false, replyTo = ANSWERED, tucked = true)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun Replying() = Typing("", emptyList(), null, dark = false, replyTo = ANSWERED)

private const val NOW = 1_800_000_000_000L

/** Ten of thirty seconds gone. */
private fun slowWait() = SlowWait(NOW - 10_000, NOW + 20_000)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun SlowModeLight() = Typing("gg that was close", emptyList(), null, dark = false, slowWait = slowWait())

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun SlowModeDark() = Typing("gg that was close", emptyList(), null, dark = true, slowWait = slowWait())

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun LostChannelLight() = Typing("gg that was close", emptyList(), null, dark = false, lostChannel = "raffle_evening")

@PreviewTest
@Preview(widthDp = 320, locale = "de")
@Composable
fun LostChannelAnsweringDark() =
    Typing("gg that was close", emptyList(), null, dark = true, replyTo = ANSWERED, lostChannel = "a_long_name_of_25_letters")

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun CountingCharacters() = Typing("gg that was close", emptyList(), null, dark = false, alwaysCountCharacters = true)
