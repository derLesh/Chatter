package me.lesh.chatter.ui.channels

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* The empty chat window: "Add channel" stays in one place whether or not there are channels to offer. */

private val someOffers = listOf(
    ChannelOffer(HelixChannelSearch("1", "alexplays", "AlexPlays", isLive = true), "Software and Game Development"),
    ChannelOffer(HelixChannelSearch("2", "a_name_as_long_as_can_be_", "A_name_as_long_as_can_be_", isLive = true), "Just Chatting"),
    ChannelOffer(HelixChannelSearch("3", "samstream", "SamStream")),
)

@Composable
private fun Window(offers: List<ChannelOffer>?, selected: Set<String> = emptySet(), theme: ThemeMode = ThemeMode.Light) {
    ChatterTheme(themeMode = theme, dynamicColor = false) {
        Surface {
            val context = LocalContext.current
            val imageLoader = remember { ImageLoader(context) }
            NoChannelsContent(offers, selected, imageLoader, {}, {}, {}, {}, Modifier.fillMaxSize())
        }
    }
}

@PreviewTest @Preview(widthDp = 411, heightDp = 760)
@Composable fun NoChannelsOffers() = Window(someOffers)

@PreviewTest @Preview(widthDp = 411, heightDp = 760)
@Composable fun NoChannelsNothingToOffer() = Window(emptyList())

@PreviewTest @Preview(widthDp = 411, heightDp = 760, locale = "de")
@Composable fun NoChannelsTickedGermanDark() = Window(someOffers, setOf("alexplays", "samstream"), ThemeMode.Dark)

@PreviewTest @Preview(widthDp = 360, heightDp = 560, locale = "de", fontScale = 2f)
@Composable fun NoChannelsLargeFont() = Window(someOffers, setOf("alexplays"))

@PreviewTest @Preview(widthDp = 840, heightDp = 320)
@Composable fun NoChannelsSideways() = Window(someOffers)

@PreviewTest @Preview(widthDp = 840, heightDp = 320)
@Composable fun NoChannelsSidewaysLoading() = Window(null)

@PreviewTest @Preview(widthDp = 900, heightDp = 800)
@Composable fun NoChannelsWide() = Window(someOffers)
