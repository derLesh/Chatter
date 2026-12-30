package me.lesh.chatter.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.channels.AddChannelSheet
import me.lesh.chatter.ui.channels.ChannelSearch
import me.lesh.chatter.ui.chat.NicknameSheet
import me.lesh.chatter.ui.chat.NoteSheet
import me.lesh.chatter.ui.chat.SendLaterSheet
import me.lesh.chatter.ui.settings.KeywordSheet
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * Sheets with a field upright, on a phone held sideways, and in the height the keyboard leaves
 * there, where the buttons stand beside the field.
 */

private const val ABOVE_KEYBOARD = "spec:width=780dp,height=182dp"

@Preview(device = "spec:width=411dp,height=891dp", locale = "de")
@Preview(device = "spec:width=780dp,height=360dp", locale = "de")
@Preview(device = ABOVE_KEYBOARD, locale = "de")
@Preview(device = ABOVE_KEYBOARD, locale = "de", fontScale = 2f)
private annotation class SheetPreviews

@Composable
private fun Light(content: @Composable () -> Unit) = ChatterTheme(themeMode = ThemeMode.Light, dynamicColor = false, content = content)

@Composable
private fun Word() = Light { KeywordSheet(R.string.settings_mute_keywords, R.string.settings_mute_keywords_hint, {}, {}, initial = "gg") }

@Composable
private fun Note() = Light { NoteSheet("alex", "Knows every speedrun\nAsk about the next one", {}, {}) }

@Composable
private fun Nickname() = Light { NicknameSheet("alex", "Lexi", "Alex", {}, {}) }

@Composable
private fun Later() = Light { SendLaterSheet({}, {}) }

@Composable
private fun Channel() = Light {
    val moderated = listOf("alex", "robin").map { HelixChannelSearch(id = it, login = it, displayName = it) }
    AddChannelSheet({ ChannelSearch.Found(emptyList()) }, { moderated }, ImageLoader(LocalContext.current), { _, _ -> }, {})
}

@Composable
private fun Question() = Light {
    FormSheet("Unban Alex?", "Unban", {}, {}, text = "Alex can write in the chat again.", destructive = true)
}

@PreviewTest @SheetPreviews
@Composable fun SheetWord() = Word()

@PreviewTest @SheetPreviews
@Composable fun SheetNote() = Note()

@PreviewTest @SheetPreviews
@Composable fun SheetNickname() = Nickname()

@PreviewTest @SheetPreviews
@Composable fun SheetLater() = Later()

@PreviewTest @SheetPreviews
@Composable fun SheetChannel() = Channel()

@PreviewTest @SheetPreviews
@Composable fun SheetQuestion() = Question()
