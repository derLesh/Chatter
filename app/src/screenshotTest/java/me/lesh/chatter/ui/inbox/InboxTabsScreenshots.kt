package me.lesh.chatter.ui.inbox

import androidx.compose.runtime.Composable
import androidx.compose.ui.tooling.preview.Preview
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.util.INBOX_TAB_MENTIONS
import me.lesh.chatter.util.INBOX_TAB_WHISPERS

/* The inbox's tabs with unread counts, at phone widths where German names are long. */

@Composable
private fun Tabs(selected: Int = INBOX_TAB_MENTIONS, mentionUnread: Int = 12, whisperUnread: Int = 34) {
    ChatterTheme(themeMode = ThemeMode.Light, dynamicColor = false) {
        InboxTabs(selected, mentionUnread, whisperUnread, onSelect = {})
    }
}

/** As wide as a Pixel 11 Pro XL at its usual display size. */
@PreviewTest @Preview(widthDp = 443, locale = "de")
@Composable fun InboxTabsGerman() = Tabs()

@PreviewTest @Preview(widthDp = 360, locale = "de")
@Composable fun InboxTabsGermanNarrow() = Tabs(selected = INBOX_TAB_WHISPERS)

@PreviewTest @Preview(widthDp = 360, locale = "de", fontScale = 1.5f)
@Composable fun InboxTabsGermanLargeFont() = Tabs(mentionUnread = 120)

@PreviewTest @Preview(widthDp = 360)
@Composable fun InboxTabsEnglish() = Tabs()

@PreviewTest @Preview(widthDp = 360)
@Composable fun InboxTabsEnglishNoneUnread() = Tabs(mentionUnread = 0, whisperUnread = 0)

@PreviewTest @Preview(widthDp = 360, locale = "ar")
@Composable fun InboxTabsRightToLeft() = Tabs(selected = INBOX_TAB_WHISPERS)

@PreviewTest @Preview(widthDp = 360, locale = "ar")
@Composable fun InboxTabsRightToLeftFirst() = Tabs()
