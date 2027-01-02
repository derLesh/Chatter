package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.emotes.Emoji
import me.lesh.chatter.emotes.EmojiGroup
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * The emote picker on its recent emoji, with the delete key over them: gray while nothing is typed,
 * then ready.
 */

private val EMOJI = (0x1F600..0x1F64F).map { Emoji(String(Character.toChars(it)), EmojiGroup.Smileys, listOf("emoji$it")) }

@Composable
private fun Picking(typed: String, dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        Surface(color = MaterialTheme.colorScheme.surfaceContainerLow) {
            EmotePicker(
                emotes = emptyList(),
                owners = emptyMap(),
                emoji = EMOJI,
                recent = EMOJI.map { it.value },
                imageLoader = remember { ImageLoader(context) },
                typed = { TextFieldValue(typed, TextRange(typed.length)) },
                onPick = {},
                onPickEmoji = {},
                onDeleteBackward = {},
                onReload = {},
                modifier = Modifier.fillMaxWidth().height(280.dp),
            )
        }
    }
}

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun PickingLight() = Picking("hi 😀 ", dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun PickingDark() = Picking("hi 😀 ", dark = true)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun NothingTypedLight() = Picking("", dark = false)

@PreviewTest
@Preview(widthDp = 400)
@Composable
fun NothingTypedDark() = Picking("", dark = true)

@PreviewTest
@Preview(widthDp = 320, locale = "de", fontScale = 2f)
@Composable
fun PickingNarrowLargeText() = Picking("hi 😀 ", dark = false)
