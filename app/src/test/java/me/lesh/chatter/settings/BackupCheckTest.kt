package me.lesh.chatter.settings

import kotlinx.serialization.json.jsonObject
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.badges.HiddenBadge
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.chat.AuthorRole
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.NicknameRepository
import me.lesh.chatter.chat.NoteRepository
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.chat.RuleTarget
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.HiddenEmote
import org.junit.Assert.assertEquals
import org.junit.Test

/** A backup from someone else, limited to what the settings screen allows. */
class BackupCheckTest {
    private fun clean(settings: Settings) = BackupCheck.clean(SettingsBackup(settings = settings)).settings!!

    /** "com" would match every .com site and load every picture linked from one. */
    @Test
    fun hostsThatMatchWholeDomainsAreDropped() {
        val hosts = clean(Settings(imageHosts = listOf("com", "", ".", "imgur.com", "*.example.com", "a..b"))).imageHosts
        assertEquals(listOf("imgur.com"), hosts)
    }

    @Test
    fun hostsAreCleanedTheWayTheSettingsScreenCleansThem() {
        val hosts = clean(Settings(imageHosts = listOf("https://www.Gyazo.com/abc", "user@i.nuuls.com:443", "gyazo.com"))).imageHosts
        assertEquals(listOf("gyazo.com", "i.nuuls.com"), hosts)
    }

    @Test
    fun numbersAreBroughtIntoTheirRange() {
        val s = clean(Settings(fontSize = 400f, messageLimit = 2_000_000))
        assertEquals(24f, s.fontSize)
        assertEquals(2000, s.messageLimit)
        assertEquals(10f, clean(Settings(fontSize = -1f)).fontSize)
        assertEquals(Settings().fontSize, clean(Settings(fontSize = Float.NaN)).fontSize)
    }

    @Test
    fun hiddenEmotesKeepOnlyPicturesFromEmoteHostsAndRealChannels() {
        val hidden = BackupCheck.clean(
            SettingsBackup(
                hiddenEmotes = listOf(
                    HiddenEmote(EmoteProvider.SevenTv, "1", "KEKW", "https://cdn.7tv.app/emote/1/2x.webp", channel = "XQC"),
                    HiddenEmote(EmoteProvider.SevenTv, "1", "KEKW"),
                    HiddenEmote(EmoteProvider.Bttv, "2", "LUL", "https://evil.example/a.png"),
                    HiddenEmote(EmoteProvider.Ffz, "3", "x", channel = "not a login"),
                    HiddenEmote(EmoteProvider.Twitch, " ", "Kappa"),
                ),
            ),
        ).hiddenEmotes
        assertEquals(
            listOf(
                HiddenEmote(EmoteProvider.SevenTv, "1", "KEKW", "https://cdn.7tv.app/emote/1/2x.webp", channel = "xqc"),
                HiddenEmote(EmoteProvider.Bttv, "2", "LUL", url = null),
            ),
            hidden,
        )
    }

    /** Stored space-separated: a space inside would split one into two. */
    @Test
    fun recentEmotesLoseSpacesAndRepeats() {
        val backup = BackupCheck.clean(SettingsBackup(recentEmotes = listOf("KEKW", "two words", "", "KEKW", "LUL")))
        assertEquals(listOf("KEKW", "LUL"), backup.recentEmotes)
    }

    /** Stored comma-separated: a comma inside would split one into two. */
    @Test
    fun keywordsLoseTheirCommasAndBlanks() {
        val s = clean(Settings(mentionKeywords = listOf("a,b", " ", "c", "c")))
        assertEquals(listOf("ab", "c"), s.mentionKeywords)
    }

    @Test
    fun listsAreCapped() {
        val s = clean(Settings(muteKeywords = List(SettingsRepository.MAX_KEYWORDS + 1) { "w$it" }))
        assertEquals(SettingsRepository.MAX_KEYWORDS, s.muteKeywords.size)
        val rules = BackupCheck.clean(SettingsBackup(rules = List(RuleRepository.MAX_RULES + 1) { ChatRule("r$it", "p$it") })).rules!!
        assertEquals(RuleRepository.MAX_RULES, rules.size)
    }

    @Test
    fun aCombinedChatPastTheLimitIsLeftOut() {
        val logins = List(ChannelRepository.MAX_PAGES - 1) { "chan$it" }
        val groups = listOf("a", "b").map { ChannelGroup(it, "", listOf("chan1", "chan2")) }
        val channels = BackupCheck.clean(SettingsBackup(channels = ChannelBackup(logins = logins + groups.map { it.key }, groups = groups))).channels!!
        assertEquals(logins + "+a", channels.logins)
        assertEquals(listOf("a"), channels.groups.map { it.id })
    }

    @Test
    fun aRoleRuleNeedsARoleInsteadOfAPattern() {
        val byRole = ChatRule("1", "", target = RuleTarget.Role, role = AuthorRole.Moderator)
        val rules = listOf(byRole, ChatRule("2", "x", target = RuleTarget.Role))
        assertEquals(listOf(byRole), BackupCheck.clean(SettingsBackup(rules = rules)).rules)
    }

    @Test
    fun emptyAndOverlongRulesAreDropped() {
        val rules = listOf(ChatRule("1", " "), ChatRule("2", "x".repeat(RuleRepository.MAX_PATTERN + 1)), ChatRule("3", "ok"))
        assertEquals(listOf("3"), BackupCheck.clean(SettingsBackup(rules = rules)).rules!!.map { it.id })
    }

    @Test
    fun nicknamesNeedARealLogin() {
        val nicknames = mapOf("Forsen" to " The Man ", "not a login!" to "x", "xqc" to "")
        assertEquals(mapOf("forsen" to "The Man"), BackupCheck.clean(SettingsBackup(nicknames = nicknames)).nicknames)
    }

    @Test
    fun notesNeedARealLoginAndAreCut() {
        val notes = mapOf("Forsen" to " brother ", "not a login!" to "x", "xqc" to " ", "lirik" to "a".repeat(600))
        val cleaned = BackupCheck.clean(SettingsBackup(notes = notes)).notes
        assertEquals(mapOf("forsen" to "brother", "lirik" to "a".repeat(NoteRepository.MAX_LENGTH)), cleaned)
    }

    @Test
    fun hiddenBadgesNeedAKindAndATrustedPicture() {
        val hidden = listOf(
            HiddenBadge(BadgeProvider.Twitch, " predictions ", "Predicted Blue (1)", "https://static-cdn.jtvnw.net/badges/v1/x/2"),
            HiddenBadge(BadgeProvider.Twitch, "predictions", "again", null),
            HiddenBadge(BadgeProvider.Twitch, " ", "no kind", null),
            HiddenBadge(BadgeProvider.SevenTv, "abc", "7TV", "https://example.com/spy.png"),
            // The light theme's picture is shown as well.
            HiddenBadge(BadgeProvider.Ffz, "def", "FFZ", "https://cdn.frankerfacez.com/badge/2/4", urlOnLight = "https://example.com/spy-light.png"),
            HiddenBadge(BadgeProvider.Ffz, "ghi", "FFZ light", null, urlOnLight = "https://cdn.frankerfacez.com/badge/3/4"),
        )
        assertEquals(
            listOf(
                HiddenBadge(BadgeProvider.Twitch, "predictions", "Predicted Blue (1)", "https://static-cdn.jtvnw.net/badges/v1/x/2"),
                HiddenBadge(BadgeProvider.SevenTv, "abc", "7TV", null),
                HiddenBadge(BadgeProvider.Ffz, "def", "FFZ", "https://cdn.frankerfacez.com/badge/2/4", urlOnLight = null),
                HiddenBadge(BadgeProvider.Ffz, "ghi", "FFZ light", null, urlOnLight = "https://cdn.frankerfacez.com/badge/3/4"),
            ),
            BackupCheck.clean(SettingsBackup(hiddenBadges = hidden)).hiddenBadges,
        )
    }

    @Test
    fun savedMessagesNeedARealChannelAndTwitchEmoteIds() {
        val saved = listOf(
            SavedMessage("1", " Forsen ", "Forsen", "Forsen", "Kappa hi", 0, emotes = mapOf("Kappa" to "25", "Evil" to "../../x", "two words" to "1")),
            SavedMessage("2", "not a login!", "x", "x", "hi", 0),
            SavedMessage("3", "xqc", "xqc", "xqc", "  ", 0),
            SavedMessage("1", "forsen", "forsen", "forsen", "again", 0),
        )
        assertEquals(
            listOf(SavedMessage("1", "forsen", "forsen", "Forsen", "Kappa hi", 0, emotes = mapOf("Kappa" to "25"))),
            BackupCheck.clean(SettingsBackup(savedMessages = saved)).savedMessages,
        )
    }

    @Test
    fun snippetsAreTrimmedAndKeptOncePerId() {
        val snippets = listOf(
            Snippet("1", " hi "),
            Snippet("2", "hi"),
            Snippet("3", " "),
            Snippet("4", "a".repeat(600)),
            // Another text under an id taken already: deleting one would delete both.
            Snippet("1", "other"),
        )
        // Two snippets may read the same, as an edit can make them; both stay.
        assertEquals(
            listOf(Snippet("1", "hi"), Snippet("2", "hi"), Snippet("4", "a".repeat(SendLimits.MAX_LENGTH))),
            BackupCheck.clean(SettingsBackup(snippets = snippets)).snippets,
        )
    }

    @Test
    fun aMessageOfEmojiKeepsAllItsCharacters() {
        // 500 emoji are 1,000 UTF-16 units, but as many characters as Twitch allows.
        val grin = String(Character.toChars(0x1F600))
        val saved = SavedMessage("1", "forsen", "forsen", "forsen", grin.repeat(SendLimits.MAX_LENGTH + 1), 0)
        assertEquals(
            grin.repeat(SendLimits.MAX_LENGTH),
            BackupCheck.clean(SettingsBackup(savedMessages = listOf(saved))).savedMessages!!.single().text,
        )
    }

    @Test
    fun aWellBehavedBackupComesThroughUnchanged() {
        val backup = SettingsBackup(settings = Settings(), rules = listOf(ChatRule("1", "giveaway")), nicknames = mapOf("forsen" to "F"))
        assertEquals(backup, BackupCheck.clean(backup))
    }

    private fun check(text: String): CheckedBackup {
        val file = SettingsBackup.json.parseToJsonElement(text).jsonObject
        return BackupCheck.check(file, SettingsBackup.decode(file))
    }

    @Test
    fun whatAFileHoldsTooMuchOfIsCounted() {
        val backup = SettingsBackup(
            settings = Settings(
                mentionKeywords = List(SettingsRepository.MAX_KEYWORDS + 3) { "w$it" },
                imageHosts = listOf("com", "imgur.com"),
            ),
            rules = List(RuleRepository.MAX_RULES + 2) { ChatRule("r$it", "p$it") },
            nicknames = mapOf("forsen" to "a".repeat(NicknameRepository.MAX_LENGTH + 1), "xqc" to "X"),
            notes = mapOf("forsen" to "a".repeat(NoteRepository.MAX_LENGTH + 1)),
            channels = ChannelBackup(logins = List(ChannelRepository.MAX_PAGES + 1) { "c$it" }),
        )
        val checked = check(SettingsBackup.encode(backup).decodeToString())
        assertEquals(
            mapOf(BackupPart.Rules to 2, BackupPart.Channels to 1, BackupPart.MentionKeywords to 3, BackupPart.ImageHosts to 1),
            checked.leftOut,
        )
        assertEquals(2, checked.tooLong)
    }

    @Test
    fun entriesThisVersionDoesNotKnowAreCountedToo() {
        val checked = check(
            """{"app":"Chatter","rules":[{"id":"1","pattern":"a"},{"id":"2","pattern":"b","action":"Translate"}],
                "hiddenBadges":[{"provider":"NewTv","set":"a","title":"A"}]}""",
        )
        assertEquals(mapOf(BackupPart.Rules to 1, BackupPart.HiddenBadges to 1), checked.leftOut)
        assertEquals(listOf("1"), checked.backup.rules!!.map { it.id })
    }

    @Test
    fun aFileThatFitsLeavesNothingOut() {
        val checked = check("""{"app":"Chatter","version":3,"settings":{"imageHosts":["imgur.com"]},"channels":{"logins":["forsen","xqc","forsen"]},"nicknames":{"forsen":"F"}}""")
        assertEquals(emptyMap<BackupPart, Int>(), checked.leftOut)
        assertEquals(0, checked.tooLong)
        assertEquals(CheckedBackup(SettingsBackup()), check("""{"app":"Chatter","version":4}"""))
    }

    @Test
    fun aFileTooLargeToBeABackupIsNotReadIntoMemory() {
        val huge = java.io.ByteArrayInputStream(ByteArray(BackupCheck.MAX_FILE_BYTES + 1) { 'x'.code.toByte() })
        assertEquals(null, BackupCheck.readLimited(huge))
        val small = java.io.ByteArrayInputStream("{\"app\":\"Chatter\"}".toByteArray())
        assertEquals("{\"app\":\"Chatter\"}", BackupCheck.readLimited(small))
    }
}
