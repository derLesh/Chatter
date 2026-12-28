package me.lesh.chatter.settings

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.HiddenBadge
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.RuleAction
import me.lesh.chatter.chat.RuleTarget
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmote
import me.lesh.chatter.ui.theme.NameColorPalette
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val json = SettingsBackup.json

    private fun settings(text: String): Settings = SettingsBackup.decode(text).settings!!

    @Test
    fun aBackupTooLargeToReadIndentedIsWrittenCompact() {
        val backup = SettingsBackup(createdAt = 1, nicknames = mapOf("forsen" to "The Man"))
        val readable = SettingsBackup.encode(backup).decodeToString()
        assertTrue(readable.contains('\n'))

        val compact = SettingsBackup.encode(backup, limit = readable.toByteArray().size - 1).decodeToString()
        assertTrue('\n' !in compact)
        assertEquals(backup, SettingsBackup.decode(compact))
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

        val restored = SettingsBackup.decode(SettingsBackup.encode(backup).decodeToString())
        assertEquals(backup, restored)
    }

    @Test
    fun partsThatAreMissingStayNull() {
        val restored = SettingsBackup.decode("""{"app":"Chatter","version":1}""")
        assertNull(restored.settings)
        assertNull(restored.rules)
        assertNull(restored.channels)
    }

    @Test
    fun aBackupFromBeforeCombinedChatsHasNone() {
        val restored = SettingsBackup.decode(
            """{"app":"Chatter","version":1,"channels":{"logins":["forsen"]}}""",
        )
        assertEquals(emptyList<ChannelGroup>(), restored.channels?.groups)
    }

    @Test
    fun unknownFieldsFromANewerVersionAreIgnored() {
        val restored = SettingsBackup.decode(
            """{"app":"Chatter","version":99,"whatIsThis":true,"nicknames":{"forsen":"Sen"}}""",
        )
        assertEquals(mapOf("forsen" to "Sen"), restored.nicknames)
    }

    @Test
    fun ffzBadgesStartOnWhenABackupFromBeforeThemIsRestored() {
        val old = settings("""{"app":"Chatter","version":1,"settings":{"badgeProviders":["Twitch","Chatter"]}}""")
        assertEquals(setOf(BadgeProvider.Twitch, BadgeProvider.Ffz, BadgeProvider.Chatter), old.badgeProviders)
    }

    @Test
    fun aBackupNeitherAgreesToNorCarriesTheOwn7tvStyle() {
        val written = """{"app":"Chatter","version":4,"settings":{"fontSize":18,"ownSevenTvStyleForOthers":true}}"""
        assertEquals("the rest is restored", 18f, settings(written).fontSize)
        assertFalse(SettingsBackup.encode(SettingsBackup(settings = Settings())).decodeToString().contains("SevenTvStyle"))
    }

    @Test
    fun whatIsOffInVersions2And3StaysOff() {
        for (version in 2..3) {
            val restored = settings(
                """{"app":"Chatter","version":$version,"settings":{
                    "botCommands":["Nightbot","Supibot"],
                    "badgeProviders":["Twitch"],
                    "emoteProviders":["SevenTv"],
                    "specialMessages":["Reward"],
                    "postSites":["X"]}}""",
            )
            assertEquals(setOf(Bot.Nightbot, Bot.Supibot), restored.botCommands)
            assertEquals(setOf(BadgeProvider.Twitch), restored.badgeProviders)
            assertEquals(setOf(EmoteProvider.SevenTv), restored.emoteProviders)
            assertEquals(setOf(SpecialMessage.Reward), restored.specialMessages)
            assertEquals(setOf(PostSite.X), restored.postSites)
        }
    }

    @Test
    fun aBotAddedAfterVersion1StartsOn() {
        val restored = settings("""{"app":"Chatter","version":1,"settings":{"botCommands":["Nightbot"]}}""")
        assertEquals(setOf(Bot.Nightbot, Bot.ChronophylosBot), restored.botCommands)
    }

    @Test
    fun theOldSwitchForFirstMessagesDecidesAboutThem() {
        fun restored(settings: String) = settings("""{"app":"Chatter","version":1,"settings":{$settings}}""").specialMessages
        val all = SpecialMessage.entries.toSet()
        val before = """"specialMessages":["GiantEmote","Highlighted","Effect","Reward"]"""
        assertEquals(all - SpecialMessage.WatchStreak, restored(""""highlightFirstMessages":true,$before"""))
        assertEquals(all - SpecialMessage.WatchStreak - SpecialMessage.FirstMessage, restored(""""highlightFirstMessages":false,$before"""))
        assertEquals("before special messages", all - SpecialMessage.FirstMessage, restored(""""highlightFirstMessages":false"""))
        assertEquals("before either", all, restored(""""fontSize":18"""))
    }

    /** The lists name what is off, so a backup cannot tell a value added later from one that was on. */
    @Test
    fun onlyWhatIsOffIsWritten() {
        val some = Settings(
            botCommands = Bot.entries.toSet() - Bot.Moobot,
            badgeProviders = BadgeProvider.entries.toSet() - BadgeProvider.Ffz,
            emoteProviders = emptySet(),
            specialMessages = SpecialMessage.entries.toSet() - SpecialMessage.Effect,
        )
        val text = SettingsBackup.encode(SettingsBackup(settings = some)).decodeToString()
        val written = json.parseToJsonElement(text).jsonObject.getValue("settings").jsonObject
        fun off(name: String) = written.getValue(name).jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("Moobot"), off("botCommandsOff"))
        assertEquals(listOf("Ffz"), off("badgeProvidersOff"))
        assertEquals(EmoteProvider.entries.map { it.name }, off("emoteProvidersOff"))
        assertEquals(listOf("Effect"), off("specialMessagesOff"))
        assertTrue("botCommands" !in written && "badgeProviders" !in written)
        assertEquals(some, settings(text))
    }

    @Test
    fun anImageHostAddedAfterTheBackupJoinsItsList() {
        fun restored(hosts: String, known: String) =
            settings("""{"app":"Chatter","version":4,"settings":{"imageHosts":[$hosts]},"defaultImageHosts":[$known]}""").imageHosts
        val beforeKappa = ImageLinks.FIRST_DEFAULT_HOSTS.joinToString(",") { "\"$it\"" }
        assertEquals(listOf("imgur.com", "kappalol.com"), restored(""""imgur.com"""", beforeKappa))
        assertEquals("emptied stays empty", emptyList<String>(), restored("", beforeKappa))
        assertEquals("removed stays removed", listOf("imgur.com"), restored(""""imgur.com"""", "$beforeKappa,\"kappalol.com\""))
        assertEquals(
            "a version 3 knew kappa.lol, not kappalol.com",
            listOf("imgur.com", "kappalol.com"),
            settings("""{"app":"Chatter","version":3,"settings":{"imageHosts":["imgur.com"]}}""").imageHosts,
        )
    }

    @Test
    fun anUnknownChoiceFallsBackToItsDefaultAndTheRestStays() {
        val restored = settings(
            """{"app":"Chatter","version":4,"settings":{
                "fontSize":18,"themeMode":"Sepia","nameColors":"Rainbow","deletedMessages":"Blurred","messageTap":"Copy","pureBlack":true}}""",
        )
        assertEquals(Settings(fontSize = 18f, pureBlack = true), restored)
    }

    @Test
    fun unknownValuesInListsAreSkipped() {
        val restored = settings(
            """{"app":"Chatter","version":4,"settings":{
                "botCommandsOff":["Moobot","BotOfTomorrow"],
                "badgeProvidersOff":["Gone"],
                "emoteProvidersOff":["Ffz","Gone"],
                "specialMessagesOff":["Gone","Reward"],
                "postSites":["X","Mastodon","YouTube"],
                "globalEmotesOff":["Gone","Bttv"]}}""",
        )
        assertEquals(Bot.entries.toSet() - Bot.Moobot, restored.botCommands)
        assertEquals(BadgeProvider.entries.toSet(), restored.badgeProviders)
        assertEquals(EmoteProvider.entries.toSet() - EmoteProvider.Ffz, restored.emoteProviders)
        assertEquals(SpecialMessage.entries.toSet() - SpecialMessage.Reward, restored.specialMessages)
        assertEquals(setOf(PostSite.X, PostSite.YouTube), restored.postSites)
        assertEquals(setOf(EmoteProvider.Bttv), restored.globalEmotesOff)
    }

    /** A bot or provider an old version had and the app has no more. */
    @Test
    fun valuesRemovedSinceVersion3AreSkipped() {
        val restored = settings(
            """{"app":"Chatter","version":3,"settings":{"botCommands":["OldBot","Nightbot"],"badgeProviders":["OldBadges","Twitch"]}}""",
        )
        assertEquals(setOf(Bot.Nightbot), restored.botCommands)
        assertEquals(setOf(BadgeProvider.Twitch), restored.badgeProviders)
    }

    @Test
    fun theCardsOfAnUnknownSiteAreSkipped() {
        val restored = settings(
            """{"app":"Chatter","version":4,"settings":{"postCards":{
                "Mastodon":{"avatar":false},
                "X":{"avatar":false,"pictureSize":"Huge"},
                "Bluesky":{"date":false}}}}""",
        )
        assertEquals(
            mapOf(PostSite.X to PostCardSettings(avatar = false), PostSite.Bluesky to PostCardSettings(date = false)),
            restored.postCards,
        )
    }

    /** 0.12.1 and older. */
    @Test
    fun theOneLookOfAllCardsIsKeptForEverySite() {
        val old = settings("""{"app":"Chatter","version":4,"settings":{"postAvatar":false,"postTextLines":2}}""")
        assertEquals(PostSite.entries.toSet(), old.postCards.keys)
        assertEquals(PostCardSettings.default(PostSite.X).copy(avatar = false, textLines = 2), old.postCard(PostSite.X))
        assertEquals(PostCardSettings.default(PostSite.YouTube).copy(avatar = false, textLines = 2), old.postCard(PostSite.YouTube))
    }

    /** A rule with half of what it says would do something else than was written. */
    @Test
    fun anEntryWithAnUnknownValueIsSkippedWhole() {
        val restored = SettingsBackup.decode(
            """{"app":"Chatter","version":4,
                "rules":[
                    {"id":"1","pattern":"a","action":"Translate"},
                    {"id":"2","pattern":"b","target":"Pronouns","action":"Hide"},
                    {"id":"3","pattern":"c","action":"Notify"},
                    {"pattern":"no id"}],
                "hiddenEmotes":[{"provider":"NewTv","id":"1","name":"x"},{"provider":"Bttv","id":"2","name":"y"}],
                "hiddenBadges":[{"provider":"NewTv","set":"a","title":"A"},{"provider":"Ffz","set":"b","title":"B"}],
                "nicknames":{"forsen":"Sen"}}""",
        )
        assertEquals(listOf(ChatRule("3", "c", action = RuleAction.Notify)), restored.rules)
        assertEquals(listOf(HiddenEmote(EmoteProvider.Bttv, "2", "y")), restored.hiddenEmotes)
        assertEquals(listOf(HiddenBadge(BadgeProvider.Ffz, "b", "B")), restored.hiddenBadges)
        assertEquals(mapOf("forsen" to "Sen"), restored.nicknames)
    }

    @Test
    fun aValueOfAnotherKindIsSkipped() {
        val restored = SettingsBackup.decode(
            """{"app":"Chatter","version":4,"rules":"none","notes":null,
                "settings":{"fontSize":"big","messageLimit":1e99,"haptics":[],"keepScreenOn":true,"uploader":null}}""",
        )
        assertNull(restored.rules)
        assertNull(restored.notes)
        assertEquals(Settings(keepScreenOn = true), restored.settings)
    }

    @Test
    fun aFileThatIsNoBackupIsTurnedDown() {
        for (text in listOf("", "hello", "[]", """{"app":"Other"}""", """{"app":5,"rules":[]}""")) {
            assertTrue(text, runCatching { SettingsBackup.decode(text) }.isFailure)
        }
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

    /** Up to 0.8.0 they were one of the settings. */
    @Test
    fun recentEmotesFromAmongTheSettingsComeBack() {
        fun restored(parts: String) = SettingsBackup.decode("""{"app":"Chatter","version":1,$parts}""").recentEmotes
        val old = """"settings":{"fontSize":18,"recentEmotes":["Kappa","KEKW"]}"""
        assertEquals(listOf("Kappa", "KEKW"), restored(old))
        assertEquals("the newer place wins", listOf("LUL"), restored("""$old,"recentEmotes":["LUL"]"""))
        assertEquals("also when it is empty", emptyList<String>(), restored("""$old,"recentEmotes":[]"""))
        assertNull("the phone keeps its own", restored(""""settings":{"fontSize":18}"""))
    }

    /** Every field 0.8.0 wrote, each away from its default. */
    @Test
    fun aBackupOf080ComesBackInFull() {
        val written = """{"app":"Chatter","version":1,"createdAt":1790000000000,
            "settings":{"fontSize":17.5,"timestamps":"Seconds","messageLimit":1200,"mentionKeywords":["gg","hello there"],
                "muteKeywords":["spoiler"],"animatedEmotes":false,"slowIdleEmotes":false,"recentEmotes":["Kappa","KEKW"],
                "themeMode":"Dark","dynamicColor":false,"pureBlack":true,"alternateBackground":true,"highlightColor":-16776961,
                "loadHistory":false,"smoothScrolling":false,"emotesEnabled":false,"zeroWidthEmotes":false,"showUnlisted7tv":true,
                "sevenTvEvents":false,"unreadInTitleBar":false,"channelTabs":false,"emoteSuggestions":false,"userSuggestions":false,
                "mentionWithAt":false,"showDeleted":false,"updateCheck":false,"inlineImages":false,"imageHosts":["imgur.com"],
                "fullLinks":true,"mobileData":"SaveData","carouselChannels":true,"badgeProviders":["Twitch","SevenTv"],
                "emoteProviders":["Twitch","Bttv"],"haptics":false,"keepScreenOn":true,"bubbles":true,"senderAvatars":false,
                "highlightFirstMessages":false,"nameColors":"HslLoop","messageTap":"Mention","nameTap":"Nothing","copyFirst":true},
            "rules":[{"id":"r1","pattern":"give.*","enabled":false,"regex":true,"target":"Author","action":"Hide","color":-1,"channel":"xqc"}],
            "nicknames":{"forsen":"Sen"},
            "channels":{"logins":["forsen","+ab12cd34","xqc"],"names":{"xqc":"X"},"notificationsOff":["xqc"],"hiddenUnread":["forsen"],
                "groups":[{"id":"ab12cd34","name":"Both","channels":["forsen","xqc"]}]}}"""
        val file = json.parseToJsonElement(written).jsonObject
        val expected = SettingsBackup(
            version = 1,
            createdAt = 1_790_000_000_000,
            settings = Settings(
                fontSize = 17.5f,
                timestamps = TimestampFormat.Seconds,
                messageLimit = 1200,
                mentionKeywords = listOf("gg", "hello there"),
                muteKeywords = listOf("spoiler"),
                animatedEmotes = false,
                slowIdleEmotes = false,
                themeMode = ThemeMode.Dark,
                dynamicColor = false,
                pureBlack = true,
                alternateBackground = true,
                highlightColor = -16776961,
                loadHistory = false,
                smoothScrolling = false,
                emotesEnabled = false,
                zeroWidthEmotes = false,
                showUnlisted7tv = true,
                sevenTvEvents = false,
                unreadInTitleBar = false,
                channelTabs = false,
                emoteSuggestions = false,
                userSuggestions = false,
                mentionWithAt = false,
                deletedMessages = DeletedMessages.Hidden,
                updateCheck = false,
                inlineImages = false,
                imageHosts = listOf("imgur.com", "kappalol.com"),
                fullLinks = true,
                mobileData = MobileData.SaveData,
                carouselChannels = true,
                // On since version 2, like in every backup from before them.
                badgeProviders = setOf(BadgeProvider.Twitch, BadgeProvider.SevenTv, BadgeProvider.Ffz),
                emoteProviders = setOf(EmoteProvider.Twitch, EmoteProvider.Bttv),
                haptics = false,
                keepScreenOn = true,
                bubbles = true,
                senderAvatars = false,
                specialMessages = SpecialMessage.entries.toSet() - SpecialMessage.FirstMessage,
                nameColors = NameColorPalette.HslLoop,
                messageTap = TapAction.Mention,
                nameTap = TapAction.Nothing,
                copyFirst = true,
            ),
            rules = listOf(
                ChatRule("r1", "give.*", enabled = false, regex = true, target = RuleTarget.Author, action = RuleAction.Hide, color = -1, channel = "xqc"),
            ),
            nicknames = mapOf("forsen" to "Sen"),
            recentEmotes = listOf("Kappa", "KEKW"),
            channels = ChannelBackup(
                logins = listOf("forsen", "+ab12cd34", "xqc"),
                names = mapOf("xqc" to "X"),
                notificationsOff = listOf("xqc"),
                hiddenUnread = listOf("forsen"),
                groups = listOf(ChannelGroup("ab12cd34", "Both", listOf("forsen", "xqc"))),
            ),
        )
        assertEquals(CheckedBackup(expected), BackupCheck.check(file, SettingsBackup.decode(file)))
    }

    @Test
    fun theLookOfDeletedMessagesSurvivesTheRoundTrip() {
        val backup = SettingsBackup(settings = Settings(deletedMessages = DeletedMessages.TextReplaced))
        assertEquals(backup, SettingsBackup.decode(SettingsBackup.encode(backup).decodeToString()))
    }

    @Test
    fun anExportCarriesTheAppNameSoAForeignFileCanBeTurnedDown() {
        val text = json.encodeToString(SettingsBackup())
        assertTrue(text.contains("\"app\": \"Chatter\""))
    }
}
