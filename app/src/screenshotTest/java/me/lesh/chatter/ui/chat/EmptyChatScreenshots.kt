package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * What a chat without messages says: nothing to load, loading failed, loading switched off. Also
 * with the largest text on a narrow screen, and in the little room a bubble has above the keyboard.
 */

@Composable
private fun Empty(reason: EmptyChatReason, dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { EmptyChatText(reason) }
    }
}

@PreviewTest @Preview(widthDp = 411, heightDp = 500)
@Composable fun EmptyChatNothingToLoad() = Empty(EmptyChatReason.NothingToLoad, dark = false)

@PreviewTest @Preview(widthDp = 411, heightDp = 500)
@Composable fun EmptyChatLoadingFailed() = Empty(EmptyChatReason.LoadingFailed, dark = true)

@PreviewTest @Preview(widthDp = 411, heightDp = 500)
@Composable fun EmptyChatLoadingOff() = Empty(EmptyChatReason.LoadingOff, dark = false)

@PreviewTest @Preview(widthDp = 320, heightDp = 500, locale = "de", fontScale = 2f)
@Composable fun EmptyChatLargeGerman() = Empty(EmptyChatReason.LoadingOff, dark = true)

@PreviewTest @Preview(widthDp = 320, heightDp = 120, locale = "de", fontScale = 2f)
@Composable fun EmptyChatLittleRoom() = Empty(EmptyChatReason.LoadingFailed, dark = false)
