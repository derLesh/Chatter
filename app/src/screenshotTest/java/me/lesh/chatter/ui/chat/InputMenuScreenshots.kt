package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * The input's menu, for a viewer and for a mod, whose own entries follow below a line. Cut off
 * where the room above the input is lower than its two rows, and as it is while something is typed.
 */

@Composable
private fun Menu(dark: Boolean, mod: Boolean, writing: Boolean = false) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            InputMenu(
                onPickPicture = if (writing) null else ({}),
                onTakePhoto = if (writing) null else ({}),
                onRecentlySent = if (writing) null else ({}),
                onSaved = if (writing) null else ({}),
                onChatModes = if (mod) ({}) else null,
                onSendLater = {},
                scheduled = 0,
                onScheduled = {},
                onModActivity = if (mod) ({}) else null,
                onChatters = if (mod) ({}) else null,
                onUnbanRequests = if (mod) ({}) else null,
                unbanRequests = 2,
                onSearch = {},
                modifier = Modifier.padding(8.dp),
            )
        }
    }
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun InputMenuViewer() = Menu(dark = false, mod = false)

@PreviewTest @Preview(widthDp = 411)
@Composable fun InputMenuMod() = Menu(dark = false, mod = true)

@PreviewTest @Preview(widthDp = 891, heightDp = 160)
@Composable fun InputMenuModSideways() = Menu(dark = false, mod = true)

@PreviewTest @Preview(widthDp = 411, locale = "de")
@Composable fun InputMenuModDark() = Menu(dark = true, mod = true)

@PreviewTest @Preview(widthDp = 411)
@Composable fun InputMenuViewerWriting() = Menu(dark = false, mod = false, writing = true)

@PreviewTest @Preview(widthDp = 320, locale = "de", fontScale = 2f)
@Composable fun InputMenuModWritingSmallLargeText() = Menu(dark = true, mod = true, writing = true)
