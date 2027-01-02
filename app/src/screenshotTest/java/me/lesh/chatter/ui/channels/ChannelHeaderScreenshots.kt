package me.lesh.chatter.ui.channels

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.channels.ChannelAbout
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* The top of a live channel's page: who it is, how many are watching and for how long. */

private const val LIVE_MILLIS = 134 * 60_000L

@Composable
private fun Header(theme: ThemeMode) {
    ChatterTheme(themeMode = theme, dynamicColor = false) {
        Surface {
            val context = LocalContext.current
            val info = ChannelInfo(
                login = "alexplays",
                displayName = "AlexPlays",
                isLive = true,
                viewers = 12_431,
                title = "Building a game from scratch",
                game = "Software and Game Development",
                liveSince = System.currentTimeMillis() - LIVE_MILLIS,
            )
            Box(Modifier.padding(vertical = 16.dp)) {
                ChannelHeader(info.login, info, ChannelAbout(broadcasterType = "partner", followers = 48_200), remember { ImageLoader(context) })
            }
        }
    }
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun ChannelHeaderLive() = Header(ThemeMode.Light)

@PreviewTest @Preview(widthDp = 411, locale = "de")
@Composable fun ChannelHeaderLiveGermanDark() = Header(ThemeMode.Dark)

@PreviewTest @Preview(widthDp = 320, locale = "de", fontScale = 1.5f)
@Composable fun ChannelHeaderLiveLargeFont() = Header(ThemeMode.Dark)
