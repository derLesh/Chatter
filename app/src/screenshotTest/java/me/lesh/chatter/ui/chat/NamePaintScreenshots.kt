package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.badges.NamePaint
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageBody
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* Names with a 7TV paint, from made-up chatters. */

/** Two hard-edged stripes over 30% of the name, then again from the start. */
private val STRIPES = NamePaint(
    id = "stripes",
    kind = NamePaint.Kind.Linear,
    stops = listOf(
        NamePaint.Stop(0f, 0xFFE0B310.toInt()),
        NamePaint.Stop(0.15f, 0xFFFF9500.toInt()),
        NamePaint.Stop(0.15f, 0xFF787878.toInt()),
        NamePaint.Stop(0.3f, 0xFFB5B5B5.toInt()),
    ),
    angle = 135f,
    repeat = true,
)

private val SUNSET = NamePaint(
    id = "sunset",
    kind = NamePaint.Kind.Linear,
    stops = listOf(NamePaint.Stop(0f, 0xFFFF3366.toInt()), NamePaint.Stop(1f, 0xFF33CCFF.toInt())),
    angle = 90f,
)

private val GLOW = NamePaint(
    id = "glow",
    kind = NamePaint.Kind.Radial,
    stops = listOf(NamePaint.Stop(0f, 0xFFFFFF00.toInt()), NamePaint.Stop(1f, 0xFFFF0000.toInt())),
)

private fun message(name: String, text: String, paint: NamePaint) = ChatItem(
    id = name,
    channel = "channel",
    kind = MessageKind.Chat,
    timestamp = 0L,
    login = name.lowercase(),
    displayName = name,
    text = text,
    body = MessageBody.of(listOf(Segment.Text(text))).withSevenTv(badge = null, paint = paint),
)

private val MESSAGES = listOf(
    message("Northlight", "stripes", STRIPES),
    message("CoffeeCat", "from left to right, in a message long enough to go on in a second line", SUNSET),
    message("MilaInTheMorning", "from the middle out", GLOW),
)

@Composable
private fun PaintedNames(dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        val imageLoader = remember { ImageLoader(context) }
        val style = rememberChatStyle(Settings(), nicknames = emptyMap())
        Surface(color = MaterialTheme.colorScheme.background) {
            Column {
                MESSAGES.forEach { MessageRow(it, style, imageLoader, onGesture = { _, _ -> }) }
            }
        }
    }
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun PaintedNamesLight() = PaintedNames(dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun PaintedNamesDark() = PaintedNames(dark = true)
