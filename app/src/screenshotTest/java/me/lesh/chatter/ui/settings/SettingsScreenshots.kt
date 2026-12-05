package me.lesh.chatter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import com.android.tools.screenshot.PreviewTest
import me.lesh.chatter.R
import me.lesh.chatter.auth.EndedLogin
import me.lesh.chatter.changelog.ChangelogParser
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.stats.Traffic
import me.lesh.chatter.storage.StorageReport
import me.lesh.chatter.ui.changelog.ChangelogPage
import me.lesh.chatter.ui.theme.ChatterTheme

/*
 * Settings pages rendered on the computer, the way Android Studio draws a preview. Without
 * Material You, which needs the phone's wallpaper, so they show Chatter's own colors.
 */

@Composable
private fun Page(dark: Boolean, content: @Composable () -> Unit) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        Column(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) { content() }
    }
}

@Composable
private fun MuteKeywords(dark: Boolean, words: List<String>) = Page(dark) {
    KeywordsPage(
        words = words,
        emptyText = R.string.mute_keywords_none,
        hint = R.string.settings_mute_keywords_hint,
        addTitle = R.string.keyword_add_mute,
        onAdd = {},
        onRemove = {},
    )
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun MuteKeywordsEmpty() = MuteKeywords(dark = false, words = emptyList())

@PreviewTest @Preview(widthDp = 411)
@Composable fun MuteKeywordsDark() = MuteKeywords(dark = true, words = listOf("spoiler", "<word>"))

@PreviewTest @Preview(widthDp = 411)
@Composable fun SwitchesLight() = Page(dark = false) {
    SettingsGroup(title = R.string.settings_messages) {
        item { SwitchItem(R.string.settings_timestamps, checked = true, onChange = {}) }
        item { SwitchItem(R.string.settings_keywords, checked = false, onChange = {}, hint = R.string.settings_keywords_hint) }
    }
}

private const val MB = 1_000_000L

private val SAMPLE_STORAGE = StorageReport(
    images = 104 * MB, emoteLists = 1_600_000, botCommands = 91_000, sevenTvNames = 0,
    saved = 8 * MB, logs = 1_800_000, savedMessages = 623, app = 69 * MB,
)

@PreviewTest @Preview(widthDp = 411)
@Composable fun StorageLight() = Page(dark = false) { StorageGroup(SAMPLE_STORAGE, clearing = false, onClear = {}) }

@PreviewTest @Preview(widthDp = 411)
@Composable fun DataUsedDark() = Page(dark = true) {
    DataUsedGroup(today = Traffic(open = 6 * MB, background = 2 * MB), week = Traffic(open = 25 * MB, background = 9 * MB)) {}
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun BackupNoneYet() = Page(dark = false) { BackupGroup(lastBackupAt = 0, status = null, onSave = {}, onOpen = {}) }

@PreviewTest @Preview(widthDp = 411)
@Composable fun LogoutDark() = Page(dark = true) { SettingsGroup { item { LogoutItem("Chatter") {} } } }

@Composable
private fun EndedLogin(dark: Boolean) = Page(dark) {
    val context = LocalContext.current
    EndedLoginCard(EndedLogin("chatter", "1", "Chatter"), remember { ImageLoader(context) }, onLogIn = {}, onRemove = {})
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun EndedLoginLight() = EndedLogin(dark = false)

@PreviewTest @Preview(widthDp = 411, locale = "de")
@Composable fun EndedLoginDarkGerman() = EndedLogin(dark = true)

@PreviewTest @Preview(widthDp = 411)
@Composable fun NoteBelowGroup() = Page(dark = false) {
    SettingsGroup(note = R.string.settings_media_note) {
        item { SwitchItem(R.string.settings_inline_images, checked = true, onChange = {}) }
        item { SwitchItem(R.string.settings_show_gifs, checked = false, onChange = {}, hint = R.string.settings_show_gifs_hint) }
    }
}

private val SAMPLE_CHANGELOG = """
    ## 2.1.0 — 2026-11-20
    - minor: Let chatters be given a nickname in one channel only
    - patch: Keep a wrapped emote from covering the line above

    ## 2.0.1 — 2026-11-02
    - patch: Count down in the input while timed out
""".trimIndent()

@PreviewTest @Preview(widthDp = 411)
@Composable fun ChangelogLight() = Page(dark = false) {
    ChangelogPage(ChangelogParser.parse(SAMPLE_CHANGELOG), currentVersion = "2.1.0")
}
