package me.lesh.chatter.ui.pill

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

/* The raid offer over the chat: to a new channel, to an open one, and in little room: with the longest names and with large text. */

@Composable
private fun Raid(from: String, target: String, targetInList: Boolean, dark: Boolean) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Surface(color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                RaidPill(RaidOffer(from, target, targetInList), onGoAlong = {}, onClose = {})
            }
        }
    }
}

@PreviewTest @Preview(widthDp = 400)
@Composable fun RaidToNewChannelDark() = Raid("Northlight", "CoffeeCat", targetInList = false, dark = true)

@PreviewTest @Preview(widthDp = 400)
@Composable fun RaidToOpenChannel() = Raid("Northlight", "CoffeeCat", targetInList = true, dark = false)

@PreviewTest @Preview(widthDp = 320, locale = "de")
@Composable fun RaidWithLongNames() = Raid("AChannelWithTheLongestName", "AnotherChannelWithOneToo", targetInList = false, dark = false)

@PreviewTest @Preview(widthDp = 411, locale = "de")
@Composable fun RaidToNewChannelGerman() = Raid("Northlight", "CoffeeCat", targetInList = false, dark = false)

@PreviewTest @Preview(widthDp = 360, locale = "de", fontScale = 2f)
@Composable fun RaidInLargeText() = Raid("Northlight", "CoffeeCat", targetInList = false, dark = true)
