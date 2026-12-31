package me.lesh.chatter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Icon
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
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.EndedLogin
import me.lesh.chatter.changelog.ChangelogParser
import me.lesh.chatter.channels.BlockListState
import me.lesh.chatter.chat.AuthorRole
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.ChatSnapshot
import me.lesh.chatter.chat.RuleAction
import me.lesh.chatter.chat.RuleTarget
import me.lesh.chatter.service.BatteryRestrictions
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.stats.Traffic
import me.lesh.chatter.storage.StorageReport
import me.lesh.chatter.ui.SearchField
import me.lesh.chatter.ui.SettingsHomeList
import me.lesh.chatter.ui.SettingsPageScaffold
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

/** Scrolls itself like on the phone, so it needs a fixed height. */
@Composable
private fun MuteKeywords(dark: Boolean, words: List<String>) =
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        SettingsPageScaffold(title = R.string.settings_mute_keywords, onBack = {}, scrollsItself = true) {
            KeywordsPage(
                words = words,
                emptyText = R.string.mute_keywords_none,
                hint = R.string.settings_mute_keywords_hint,
                addTitle = R.string.keyword_add_mute,
                onAdd = {},
                onRemove = {},
            )
        }
    }

@PreviewTest @Preview(widthDp = 411, heightDp = 600)
@Composable fun MuteKeywordsEmpty() = MuteKeywords(dark = false, words = emptyList())

@PreviewTest @Preview(widthDp = 411, heightDp = 600)
@Composable fun MuteKeywordsDark() = MuteKeywords(dark = true, words = listOf("spoiler", "<word>"))

/** Use the real toolbar and group spacing when previewing several sections together. */
@Composable
private fun SettingsSubmenu(title: Int, content: @Composable () -> Unit) {
    ChatterTheme(themeMode = ThemeMode.Dark, dynamicColor = false) {
        SettingsPageScaffold(title = title, onBack = {}, content = content)
    }
}

@PreviewTest @Preview(widthDp = 360, heightDp = 960, locale = "de")
@Composable fun WordListsGerman() = SettingsSubmenu(R.string.settings_filters) {
    val settings = Settings(mentionKeywords = listOf("chatter"), muteKeywords = listOf("spoiler", "leak"))
    WordLists(settings) {}
    RulesAndBlockedUsers(ruleCount = 3, blockedCount = 0, BlockListState.Missing) {}
    SettingsGroup(R.string.settings_group_mentions) {
        item { HighlightColorPicker(settings.highlightColor) {} }
    }
}

@Composable
private fun RuleEditor(rule: ChatRule) = ChatterTheme(themeMode = ThemeMode.Dark, dynamicColor = false) {
    RuleEditorPage(rule, savedRules = listOf(rule), ChatSnapshot(), loadedMessages = { emptyList() }, onSave = {}, onBack = {})
}

@PreviewTest @Preview(widthDp = 360, heightDp = 960, locale = "de")
@Composable fun RuleByRoleGerman() = RuleEditor(ChatRule("1", "", target = RuleTarget.Role, role = AuthorRole.Moderator))

@PreviewTest @Preview(widthDp = 360, heightDp = 960, locale = "de")
@Composable fun RuleHidingAPersonGerman() =
    RuleEditor(ChatRule("1", "nightbot", regex = true, target = RuleTarget.Author, action = RuleAction.Hide))

@PreviewTest @Preview(widthDp = 360, heightDp = 960)
@Composable fun RuleByWord() = RuleEditor(ChatRule("1", "giveaway"))

@PreviewTest @Preview(widthDp = 360, heightDp = 840, locale = "de")
@Composable fun RestrictedBatteryGerman() = SettingsSubmenu(R.string.settings_notifications) {
    BackgroundCard(stop = null, battery = BatteryRestrictions(restricted = true)) {}
    MentionSettings(Settings(), open = {}, onReadWhenWritingElsewhere = {}, onSenderAvatars = {}, onBubbles = {})
}

@PreviewTest @Preview(widthDp = 360, locale = "de")
@Composable fun ChannelAlertsGerman() = Page(dark = true) {
    SettingsGroup(R.string.live_channels_in_list, hint = R.string.settings_mention_sound_hint) {
        listOf("Beispielkanal" to true, "EinLangerKanalname" to false).forEach { (name, enabled) ->
            item {
                ChannelAlertSwitch(name, enabled, onChange = {}, onSoundSettings = {}) {
                    Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(40.dp))
                }
            }
        }
    }
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun SwitchesLight() = Page(dark = false) {
    SettingsGroup(title = R.string.settings_messages) {
        item { SwitchItem(R.string.settings_timestamps, checked = true, onChange = {}) }
        item { SwitchItem(R.string.settings_keywords, checked = false, onChange = {}, hint = R.string.settings_keywords_hint) }
    }
}

private const val MB = 1_000_000L

private val SAMPLE_STORAGE = StorageReport(
    images = 104 * MB, emoteLists = 1_600_000, botCommands = 91_000, sevenTvNames = 120_000,
    saved = 8 * MB, logs = 1_800_000, savedMessages = 623, whispers = 48_000, recentUploads = 530_000, app = 69 * MB,
)

@PreviewTest @Preview(widthDp = 411)
@Composable fun StorageLight() = Page(dark = false) { StorageGroup(SAMPLE_STORAGE, recentUploadsKept = 50, clearing = false, onClear = {}) }

@PreviewTest @Preview(widthDp = 360, heightDp = 840, locale = "de")
@Composable fun StorageGerman() = SettingsSubmenu(R.string.settings_storage) {
    MobileDataGroup(MobileData.Normal, saving = false) {}
    StorageGroup(SAMPLE_STORAGE, recentUploadsKept = 50, clearing = false, onClear = {})
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun DataUsedDark() = Page(dark = true) {
    DataUsedGroup(today = Traffic(open = 6 * MB, background = 2 * MB), week = Traffic(open = 25 * MB, background = 9 * MB))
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

@Composable
private fun EndingLogin(dark: Boolean) = Page(dark) {
    val context = LocalContext.current
    // Midday, so the day is the same in every time zone.
    val account = Account("chatter", "1", token = "", refreshToken = null, expiresAt = 1_799_150_400_000, displayName = "Chatter")
    EndingLoginCard(account, remember { ImageLoader(context) }, onLogIn = {})
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun EndingLoginLight() = EndingLogin(dark = false)

@PreviewTest @Preview(widthDp = 360, locale = "de")
@Composable fun EndingLoginDarkGerman() = EndingLogin(dark = true)

/** One login that renews itself and one that ends. */
@Composable
private fun Accounts(dark: Boolean) = Page(dark) {
    val context = LocalContext.current
    val renewed = Account("chatter", "1", token = "", refreshToken = "", expiresAt = 1_799_150_400_000, displayName = "Chatter")
    val ending = Account("second", "2", token = "", refreshToken = null, expiresAt = 1_799_150_400_000, displayName = "Second")
    AccountsGroup(
        listOf(renewed, ending),
        active = renewed,
        imageLoader = remember { ImageLoader(context) },
        onSwitch = {},
        onAdd = {},
        onAddWithToken = {},
        onLogout = {},
    )
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun AccountsLight() = Accounts(dark = false)

@PreviewTest @Preview(widthDp = 360, locale = "de")
@Composable fun AccountsDarkGerman() = Accounts(dark = true)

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

private val SAMPLE_CHANGELOG_WITH_HIGHLIGHTS = """
    ## 2.2.0 — 2026-12-20
    - highlight: Whispers like a messaging app | One conversation per person, with search, emotes and answers from the notification
    - highlight: Search the chat | Filter by name or text and jump to the message it finds
    - minor: Search whispers by name or text and jump right to the whisper you found
    - minor: Send up to 10 images in one message, each with its own link
    - patch: Show each whisper's time inside its bubble, as in a messaging app
""".trimIndent()

@PreviewTest @Preview(widthDp = 411)
@Composable fun ChangelogHighlights() = Page(dark = false) {
    ChangelogPage(ChangelogParser.parse(SAMPLE_CHANGELOG_WITH_HIGHLIGHTS), currentVersion = "2.2.0")
}

@PreviewTest @Preview(widthDp = 411)
@Composable fun ChangelogHighlightsDark() = Page(dark = true) {
    ChangelogPage(ChangelogParser.parse(SAMPLE_CHANGELOG_WITH_HIGHLIGHTS), currentVersion = "2.2.0")
}

@Composable
private fun SettingsHome(dark: Boolean, notificationWarning: Int? = null) {
    ChatterTheme(themeMode = if (dark) ThemeMode.Dark else ThemeMode.Light, dynamicColor = false) {
        val context = LocalContext.current
        SettingsPageScaffold(
            title = R.string.settings,
            onBack = {},
            homeSearch = { SearchField(Modifier) {} },
            actions = { AccountAction(AuthState.Guest, remember { ImageLoader(context) }) {} },
        ) {
            SettingsHomeList(colorful = false, newCategories = emptySet(), notificationWarning = notificationWarning) {}
        }
    }
}

@PreviewTest @Preview(widthDp = 392, heightDp = 820, locale = "de")
@Composable fun SettingsHomeGerman() = SettingsHome(dark = true)

@PreviewTest @Preview(widthDp = 360, heightDp = 800, locale = "de")
@Composable fun SettingsHomeBatteryWarning() = SettingsHome(
    dark = true,
    notificationWarning = NotificationStatus(allowed = true, battery = BatteryRestrictions(restricted = true)).warning,
)

@PreviewTest @Preview(widthDp = 360, heightDp = 800)
@Composable fun SettingsHomeLight() = SettingsHome(dark = false)

@PreviewTest @Preview(widthDp = 392, heightDp = 650, locale = "de")
@Composable fun SettingsQuickAccess() {
    ChatterTheme(themeMode = ThemeMode.Dark, dynamicColor = false) {
        SearchPage(Modifier, colorful = false, query = "", onQuery = {}, onOpen = {}, onBack = {})
    }
}
