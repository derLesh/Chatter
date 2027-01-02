package me.lesh.chatter.ui.update

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.update.AvailableUpdate

@Composable
private fun Themed(dark: Boolean, content: @Composable () -> Unit) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.TopCenter) { content() }
        }
    }
}

@PreviewTest @Preview(widthDp = 400)
@Composable fun PlayUpdateOverChatDark() = Themed(dark = true) { PlayUpdateHint(shown = true, onHide = {}) }

@PreviewTest @Preview(widthDp = 400, locale = "de")
@Composable fun PlayUpdateOverChatGerman() = Themed(dark = false) { PlayUpdateHint(shown = true, onHide = {}) }

@PreviewTest @Preview(widthDp = 320, locale = "de", fontScale = 2f)
@Composable fun PlayUpdateOverChatLargeText() = Themed(dark = true) { PlayUpdateHint(shown = true, onHide = {}) }

@PreviewTest @Preview(widthDp = 400)
@Composable fun PlayUpdateInSettingsDark() = Themed(dark = true) { PlayUpdateCard("0.20.0") }

@PreviewTest @Preview(widthDp = 320, locale = "de")
@Composable fun PlayUpdateOverChatNarrow() = Themed(dark = false) { PlayUpdateHint(shown = true, onHide = {}) }

@PreviewTest @Preview(widthDp = 320, locale = "de", fontScale = 2f)
@Composable fun PlayUpdateInSettingsLargeText() = Themed(dark = true) { PlayUpdateCard("0.20.0") }

@PreviewTest @Preview(widthDp = 320, locale = "de")
@Composable fun PlayUpdateInSettingsNarrow() = Themed(dark = false) { PlayUpdateCard("0.20.0") }

@PreviewTest @Preview(widthDp = 400, locale = "de")
@Composable fun PlayUpdateInSettingsGerman() = Themed(dark = false) { PlayUpdateCard("0.20.0") }

private val onGitHub = AvailableUpdate(version = "0.21.0", date = "", notes = "", url = "")

@PreviewTest @Preview(widthDp = 400)
@Composable fun GitHubUpdateInSettingsDark() = Themed(dark = true) { UpdateCard(onGitHub, onWhatsNew = {}) }

@PreviewTest @Preview(widthDp = 400, locale = "de")
@Composable fun GitHubUpdateInSettingsGerman() = Themed(dark = false) { UpdateCard(onGitHub, onWhatsNew = {}) }

@PreviewTest @Preview(widthDp = 320, locale = "de")
@Composable fun GitHubUpdateInSettingsNarrow() = Themed(dark = false) { UpdateCard(onGitHub, onWhatsNew = {}) }

@PreviewTest @Preview(widthDp = 320, locale = "de", fontScale = 2f)
@Composable fun GitHubUpdateInSettingsLargeText() = Themed(dark = true) { UpdateCard(onGitHub, onWhatsNew = {}) }
