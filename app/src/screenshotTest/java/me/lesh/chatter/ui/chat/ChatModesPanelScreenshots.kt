package me.lesh.chatter.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* The chat modes panel a mod opens from the input's menu, with slow mode and the delay for non-mods on. */

@Composable
private fun Panel(dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            ChatModesPanel(RoomState(slow = 10, subsOnly = true, nonModDelay = 4), onChange = {}, onClose = {})
        }
    }
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun ChatModesPanelLight() = Panel(dark = false)

@PreviewTest @Preview(widthDp = 320, locale = "de")
@Composable fun ChatModesPanelNarrowDarkGerman() = Panel(dark = true)
