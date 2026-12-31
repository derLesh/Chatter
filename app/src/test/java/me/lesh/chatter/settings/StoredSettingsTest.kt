package me.lesh.chatter.settings

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.ui.theme.NameColorPalette
import org.junit.Assert.assertEquals
import org.junit.Test

class StoredSettingsTest {
    @Test
    fun nothingStoredReadsAsTheDefaults() {
        assertEquals(Settings(), StoredSettings.read(emptyPreferences()))
    }

    @Test
    fun everySettingWrittenForARestoreReadsBackTheSame() {
        val site = PostSite.entries.first()
        val changed = Settings(
            fontSize = 17f,
            lineSpacing = LineSpacing.Roomy,
            emoteSize = EmoteSize.Large,
            timestamps = TimestampFormat.Seconds,
            nameStyle = NameStyle.Both,
            channelOrder = ChannelOrder.Unread,
            typedEmoteNames = TypedEmoteNames.Confirm,
            forgiveTypos = true,
            messageLimit = 1000,
            mentionKeywords = listOf("gg", "hello there"),
            muteKeywords = listOf("spoiler"),
            animatedEmotes = false,
            themeMode = ThemeMode.Dark,
            pureBlack = true,
            highlightColor = Settings.HIGHLIGHT_ACCENT,
            readOnly = true,
            chatAboveReply = true,
            botCommands = setOf(Bot.entries.first()),
            deletedMessages = DeletedMessages.Hidden,
            showDeletedWhereMod = true,
            imageHosts = emptyList(),
            postSites = setOf(site),
            postCards = Settings().postCards + (site to PostCardSettings(avatar = false, textLines = PostTextLines.ALL, compact = true)),
            mobileData = MobileData.SaveData,
            specialMessages = setOf(SpecialMessage.Reward),
            nameColors = NameColorPalette.entries.last(),
            messageTap = TapAction.Nothing,
            nameTap = TapAction.Mention,
            sendRepeats = true,
            newestAfterSending = true,
            badgeProviders = setOf(BadgeProvider.Twitch),
            emoteProviders = setOf(EmoteProvider.SevenTv),
            globalEmotesOff = setOf(EmoteProvider.Bttv),
        )
        val stored = mutablePreferencesOf()
        StoredSettings.writeAll(stored, changed)
        assertEquals(changed, StoredSettings.read(stored))
    }

    @Test
    fun oldSwitchesStillTurnTheirSettingsOff() {
        val old = mutablePreferencesOf(
            booleanPreferencesKey("timestamps") to false,
            booleanPreferencesKey("show_deleted") to false,
            booleanPreferencesKey("highlight_first_messages") to false,
        )
        val read = StoredSettings.read(old)
        assertEquals(TimestampFormat.Off, read.timestamps)
        assertEquals(DeletedMessages.Hidden, read.deletedMessages)
        assertEquals(SpecialMessage.entries.toSet() - SpecialMessage.FirstMessage, read.specialMessages)
    }

    @Test
    fun newerKeysWinOverTheOldSwitches() {
        val both = mutablePreferencesOf(
            booleanPreferencesKey("timestamps") to false,
            stringPreferencesKey("timestamp_format") to TimestampFormat.Twelve.name,
            booleanPreferencesKey("show_deleted") to false,
            stringPreferencesKey("deleted_messages") to DeletedMessages.GrayedOut.name,
        )
        val read = StoredSettings.read(both)
        assertEquals(TimestampFormat.Twelve, read.timestamps)
        assertEquals(DeletedMessages.GrayedOut, read.deletedMessages)
    }

    @Test
    fun anOldListOfBadgeProvidersTurnedOnKeepsLaterOnesOn() {
        val old = mutablePreferencesOf(stringPreferencesKey("badge_providers") to "Twitch,Chatter")
        // FFZ came after that list, so it is not taken as turned off.
        assertEquals(
            setOf(BadgeProvider.Twitch, BadgeProvider.Chatter, BadgeProvider.Ffz),
            StoredSettings.read(old).badgeProviders,
        )
    }

    @Test
    fun smoothScrollingIsOffUnlessItWasTurnedOnByHand() {
        // A store from when it was on for everyone names it only where the switch was touched.
        val untouched = mutablePreferencesOf(booleanPreferencesKey("animated_emotes") to false)
        assertEquals(false, StoredSettings.read(untouched).smoothScrolling)
        assertEquals(true, StoredSettings.read(mutablePreferencesOf(booleanPreferencesKey("smooth_scrolling") to true)).smoothScrolling)
        assertEquals(false, StoredSettings.read(mutablePreferencesOf(booleanPreferencesKey("smooth_scrolling") to false)).smoothScrolling)
    }

    @Test
    fun writingAllDropsTheOldKeys() {
        val stored = mutablePreferencesOf(
            booleanPreferencesKey("highlight_first_messages") to false,
            stringPreferencesKey("badge_providers") to "Twitch",
        )
        StoredSettings.writeAll(stored, Settings())
        assertEquals(null, stored[booleanPreferencesKey("highlight_first_messages")])
        assertEquals(null, stored[stringPreferencesKey("badge_providers")])
        assertEquals(Settings(), StoredSettings.read(stored))
    }
}
