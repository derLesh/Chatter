package me.lesh.chatter.ui.mod

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.chat.ChatterList
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* Who is in the chat: a short list, one Twitch lists more of than were fetched, a failed load, and for someone who only reads. */

private val few = ChatterList(
    listOf(
        ChatterList.Entry("northlight", "Northlight"),
        ChatterList.Entry("quietfox", "quietfox"),
        ChatterList.Entry("coffeecat", "CoffeeCat"),
        ChatterList.Entry("mila_92", "ミラ"),
    ),
    total = 4,
)

@Composable
private fun Chatters(dark: Boolean, list: ChatterList?, failed: Boolean = false, readOnly: Boolean = false) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        ChattersPage(
            channelName = "Channel",
            list = list,
            loading = false,
            failed = failed,
            allowed = true,
            onRefresh = {},
            onPick = if (readOnly) null else ({}),
            onBack = {},
        )
    }
}

@PreviewTest @Preview(widthDp = 411, heightDp = 560)
@Composable fun ChattersLight() = Chatters(dark = false, list = few)

@PreviewTest @Preview(widthDp = 411, heightDp = 560, locale = "de")
@Composable fun ChattersMoreThanShown() = Chatters(dark = true, list = few.copy(total = 1_234))

@PreviewTest @Preview(widthDp = 411, heightDp = 400)
@Composable fun ChattersFailed() = Chatters(dark = false, list = null, failed = true)

@PreviewTest @Preview(widthDp = 411, heightDp = 400)
@Composable fun ChattersReadOnly() = Chatters(dark = true, list = few, readOnly = true)
