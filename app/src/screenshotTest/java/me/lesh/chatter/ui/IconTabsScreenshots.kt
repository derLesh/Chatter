package me.lesh.chatter.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.R
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme

/* Each tab chosen once: the line below has to lie under it, from left to right and mirrored. */

@Composable
private fun Tabs() = ChatterTheme(themeMode = ThemeMode.Light, dynamicColor = false) {
    val tabs = listOf(
        IconTab("Message", R.drawable.ic_chat),
        IconTab("History", R.drawable.ic_history, count = 12),
        IconTab("Moderate", R.drawable.ic_shield),
    )
    Surface { Column { tabs.indices.forEach { IconTabs(tabs, it, onPick = {}) } } }
}

@PreviewTest @Preview(widthDp = 400)
@Composable fun IconTabsLeftToRight() = Tabs()

@PreviewTest @Preview(widthDp = 400, locale = "ar")
@Composable fun IconTabsRightToLeft() = Tabs()
