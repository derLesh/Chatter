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
import me.lesh.chatter.chat.UsageForm
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.Suggestion
import me.lesh.chatter.ui.theme.ChatterTheme

/* The input while a bot command is typed: its hint on the input, made-up names above it. */

private const val TYPED = "!remind "

private val HINT = ArgumentHint(
    command = "!remind",
    forms = listOf(
        UsageForm(listOf(BotArgument("<user>", namesSomeone = true), BotArgument("<text>")), current = 0),
        UsageForm(listOf(BotArgument("<user>", namesSomeone = true), BotArgument("in:<time>"), BotArgument("<text>")), current = 0),
    ),
    description = "Reminds someone the next time they write",
    namesSomeone = true,
)

private val NAMES = listOf("northlight", "coffeecat", "mila").map { Suggestion.ArgumentSuggestion(it) }

@Composable
private fun TypingCommand(dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        Surface(color = MaterialTheme.colorScheme.background) {
            // Room above the input, where the hint and the names lie over the chat.
            Box(Modifier.fillMaxWidth().height(200.dp), contentAlignment = Alignment.BottomCenter) {
                InputBar(
                    value = TextFieldValue(TYPED, TextRange(TYPED.length)),
                    onValueChange = {},
                    enabled = true,
                    replyTo = null,
                    suggestions = NAMES,
                    imageLoader = remember { ImageLoader(context) },
                    onSuggestion = {},
                    onCancelReply = null,
                    emotePicker = null,
                    onSend = {},
                    recentlySent = { emptyList() },
                    onReuseSent = {},
                    suggestionsOverChat = true,
                    argumentHint = HINT,
                )
            }
        }
    }
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingCommandLight() = TypingCommand(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun TypingCommandDark() = TypingCommand(dark = true)
