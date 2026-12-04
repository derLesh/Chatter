package me.lesh.chatter.settings

import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.RuleAction
import me.lesh.chatter.emotes.EmoteProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val json = SettingsBackup.json

    @Test
    fun aBackupTooLargeToReadIndentedIsWrittenCompact() {
        val backup = SettingsBackup(createdAt = 1, nicknames = mapOf("forsen" to "The Man"))
        val readable = SettingsBackup.encode(backup)
        assertTrue(readable.contains('\n'))

        val compact = SettingsBackup.encode(backup, limit = readable.toByteArray().size - 1)
        assertTrue('\n' !in compact)
        assertEquals(backup, json.decodeFromString<SettingsBackup>(compact))
    }

    @Test
    fun everythingSurvivesTheRoundTrip() {
        val backup = SettingsBackup(
            createdAt = 1_700_000_000_000,
            settings = Settings(
                fontSize = 18f,
                highlightColor = 0xFF23B7A5.toInt(),
                timestamps = TimestampFormat.Seconds,
                muteKeywords = listOf("bot", "spam"),
                emoteProviders = setOf(EmoteProvider.SevenTv),
            ),
            rules = listOf(ChatRule("r1", "giveaway", action = RuleAction.Notify, color = 0xFF2196F3.toInt())),
            nicknames = mapOf("forsen" to "The Man"),
            channels = ChannelBackup(
                logins = listOf("forsen", "+a1b2c3d4", "xqc"),
                names = mapOf("xqc" to "X"),
                groups = listOf(ChannelGroup("a1b2c3d4", "Both", listOf("forsen", "xqc"))),
            ),
        )

        val restored = json.decodeFromString<SettingsBackup>(json.encodeToString(backup))
        assertEquals(backup, restored)
    }

    @Test
    fun partsThatAreMissingStayNull() {
        val restored = json.decodeFromString<SettingsBackup>("""{"app":"Chatter","version":1}""")
        assertNull(restored.settings)
        assertNull(restored.rules)
        assertNull(restored.channels)
    }

    @Test
    fun aBackupFromBeforeCombinedChatsHasNone() {
        val restored = json.decodeFromString<SettingsBackup>(
            """{"app":"Chatter","version":1,"channels":{"logins":["forsen"]}}"""
        )
        assertEquals(emptyList<ChannelGroup>(), restored.channels?.groups)
    }

    @Test
    fun unknownFieldsFromANewerVersionAreIgnored() {
        val restored = json.decodeFromString<SettingsBackup>(
            """{"app":"Chatter","version":99,"whatIsThis":true,"nicknames":{"forsen":"Sen"}}"""
        )
        assertEquals(mapOf("forsen" to "Sen"), restored.nicknames)
    }

    @Test
    fun ffzBadgesStartOnWhenABackupFromBeforeThemIsRestored() {
        val old = json.decodeFromString<SettingsBackup>(
            """{"app":"Chatter","version":1,"settings":{"badgeProviders":["Twitch","Chatter"]}}"""
        ).upgraded()
        assertEquals(setOf(BadgeProvider.Twitch, BadgeProvider.Ffz, BadgeProvider.Chatter), old.settings?.badgeProviders)
    }

    @Test
    fun ffzBadgesTurnedOffStayOffInANewerBackup() {
        val backup = SettingsBackup(settings = Settings(badgeProviders = setOf(BadgeProvider.Twitch)))
        val restored = json.decodeFromString<SettingsBackup>(json.encodeToString(backup)).upgraded()
        assertEquals(setOf(BadgeProvider.Twitch), restored.settings?.badgeProviders)
    }

    @Test
    fun anOlderBackupLeavesThePhonesChoiceAboutTheOwn7tvStyle() {
        val off = Settings(ownSevenTvStyleForOthers = false)
        fun restored(text: String, onPhone: Settings) =
            json.decodeFromString<SettingsBackup>(text).upgraded(onPhone).settings!!.ownSevenTvStyleForOthers
        val older = """{"app":"Chatter","version":2,"settings":{"fontSize":18}}"""
        assertEquals(false, restored(older, onPhone = off))
        assertEquals(true, restored(older, onPhone = Settings()))

        val newer = json.encodeToString(SettingsBackup(settings = off))
        assertEquals("a newer one says it itself", false, restored(newer, onPhone = Settings()))
    }

    @Test
    fun anOlderBackupThatHidDeletedMessagesStillDoes() {
        fun restored(settings: String) =
            SettingsBackup.decode("""{"app":"Chatter","version":3,"settings":{$settings}}""").settings!!.deletedMessages
        assertEquals(DeletedMessages.Hidden, restored(""""showDeleted":false"""))
        assertEquals(DeletedMessages.StruckThrough, restored(""""showDeleted":true"""))
        assertEquals(DeletedMessages.StruckThrough, restored(""""fontSize":18"""))
        assertEquals(DeletedMessages.GrayedOut, restored(""""showDeleted":false,"deletedMessages":"GrayedOut""""))
    }

    @Test
    fun theLookOfDeletedMessagesSurvivesTheRoundTrip() {
        val backup = SettingsBackup(settings = Settings(deletedMessages = DeletedMessages.TextReplaced))
        assertEquals(backup, SettingsBackup.decode(SettingsBackup.encode(backup)))
    }

    @Test
    fun anExportCarriesTheAppNameSoAForeignFileCanBeTurnedDown() {
        val text = json.encodeToString(SettingsBackup())
        assertTrue(text.contains("\"app\": \"Chatter\""))
    }
}
