package me.lesh.chatter.ui.chat

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* The scheduled messages: one that waits, one that failed here and one that failed in a removed channel. */

@Composable
private fun Panel(dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            ScheduledPanel(
                messages = listOf(
                    ScheduledMessage("1", "me", "example", "good night", sendAt = 0),
                    ScheduledMessage("2", "me", "example", "see you tomorrow", sendAt = 0, failed = true),
                ),
                leftBehind = listOf(ScheduledMessage("3", "me", "a_channel_with_a_long_name", "happy birthday", sendAt = 0, failed = true)),
                nameOf = { it },
                canTakeBack = true,
                onTakeBack = {},
                onDrop = {},
                onClose = {},
            )
        }
    }
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun ScheduledPanelLight() = Panel(dark = false)

@PreviewTest @Preview(widthDp = 320, locale = "de")
@Composable fun ScheduledPanelNarrowDarkGerman() = Panel(dark = true)
