package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

@Composable
private fun Hint(pictures: Int, dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                KeptPicturesHint(pictures, onGoOn = {}, onDiscard = {})
            }
        }
    }
}

@PreviewTest @Preview(widthDp = 400)
@Composable fun KeptPictureHint() = Hint(1, dark = false)

@PreviewTest @Preview(widthDp = 320, locale = "de", fontScale = 1.3f)
@Composable fun KeptPicturesHintDark() = Hint(10, dark = true)
