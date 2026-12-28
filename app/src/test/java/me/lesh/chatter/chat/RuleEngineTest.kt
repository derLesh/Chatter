package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RuleEngineTest {
    private var nextId = 0

    private fun rule(
        pattern: String,
        action: RuleAction = RuleAction.Highlight,
        target: RuleTarget = RuleTarget.Message,
        regex: Boolean = false,
        color: Int? = null,
        channel: String? = null,
        enabled: Boolean = true,
    ) = ChatRule("${nextId++}", pattern, enabled, regex, target, action, color, channel)

    private fun message(
        text: String = "",
        login: String = "someone",
        channel: String = "forsen",
        isOwn: Boolean = false,
    ) = ChatItem(
        id = "id-$text",
        channel = channel,
        kind = MessageKind.Chat,
        timestamp = 0,
        login = login,
        displayName = login.replaceFirstChar { it.uppercase() },
        text = text,
        isOwn = isOwn,
    )

    @Test
    fun plainPatternsMatchWholeWords() {
        val engine = RuleEngine(listOf(rule("sub", color = RED)))
        assertEquals(RED, engine.apply(message("free sub today"))?.highlight)
        assertNull(engine.apply(message("subscribe now"))?.highlight)
    }

    @Test
    fun regexPatternsAreUsedAsWritten() {
        val engine = RuleEngine(listOf(rule("^!\\w+", regex = true, color = RED)))
        assertEquals(RED, engine.apply(message("!uptime"))?.highlight)
        assertNull(engine.apply(message("that !uptime thing"))?.highlight)
    }

    @Test
    fun aRuleReadsAMessageOfManyEmojiToItsEnd() {
        val engine = RuleEngine(listOf(rule("giveaway", color = RED)))
        assertEquals(RED, engine.apply(message("\uD83D\uDE00".repeat(300) + " giveaway"))?.highlight)
    }

    @Test
    fun brokenRegexNeverMatches() {
        val engine = RuleEngine(listOf(rule("(unclosed", regex = true, color = RED)))
        assertTrue(engine.isEmpty)
        assertNull(engine.apply(message("(unclosed"))?.highlight)
    }

    @Test
    fun authorRulesLookAtTheName() {
        val engine = RuleEngine(listOf(rule("nightbot", target = RuleTarget.Author, action = RuleAction.Hide)))
        assertNull(engine.apply(message("!commands", login = "nightbot")))
        assertEquals("nightbot is quiet", engine.apply(message("nightbot is quiet", login = "someone"))?.text)
    }

    @Test
    fun anyLooksAtBoth() {
        val engine = RuleEngine(listOf(rule("bot", target = RuleTarget.Any, color = RED)))
        assertEquals(RED, engine.apply(message("hi", login = "bot"))?.highlight)
        assertEquals(RED, engine.apply(message("that bot again"))?.highlight)
    }

    private fun roleRule(role: AuthorRole?, action: RuleAction = RuleAction.Highlight, channel: String? = null) =
        rule("", action, RuleTarget.Role, color = RED, channel = channel).copy(role = role)

    private fun AuthorRole.matches(badgesTag: String?) =
        RuleEngine(listOf(roleRule(this))).apply(message("hi").copy(badgesTag = badgesTag))!!.highlight == RED

    @Test
    fun roleRulesLookAtTheBadges() {
        assertTrue(AuthorRole.Moderator.matches("moderator/1"))
        assertTrue("behind another badge", AuthorRole.Vip.matches("subscriber/12,vip/1"))
        assertTrue(AuthorRole.Broadcaster.matches("broadcaster/1,subscriber/3012"))
        assertTrue(AuthorRole.Staff.matches("staff/1"))
        assertFalse(AuthorRole.Broadcaster.matches("moderator/1"))
        assertFalse(AuthorRole.Vip.matches(""))
        assertFalse(AuthorRole.Vip.matches(null))
    }

    @Test
    fun aRoleIsNotFoundInAnotherBadgesName() {
        assertFalse(AuthorRole.Subscriber.matches("not-a-subscriber/1"))
        assertFalse(AuthorRole.Staff.matches("staff-picks/1"))
    }

    @Test
    fun aLeadModIsAModAndAFounderASubscriber() {
        assertTrue(AuthorRole.Moderator.matches("lead_moderator/1"))
        assertTrue(AuthorRole.Subscriber.matches("founder/0"))
        assertFalse(AuthorRole.Founder.matches("subscriber/12"))
    }

    @Test
    fun roleRulesTakeEveryActionAndAChannel() {
        val vip = message("hi").copy(badgesTag = "vip/1")
        assertNull(RuleEngine(listOf(roleRule(AuthorRole.Vip, RuleAction.Hide))).apply(vip))
        assertTrue(RuleEngine(listOf(roleRule(AuthorRole.Vip, RuleAction.Notify))).apply(vip)!!.isMention)
        assertNull(RuleEngine(listOf(roleRule(AuthorRole.Vip, channel = "xqc"))).apply(vip)!!.highlight)
    }

    @Test
    fun aRoleRuleWithoutARoleIsLeftOut() {
        assertTrue(RuleEngine(listOf(roleRule(null))).isEmpty)
    }

    @Test
    fun notifyTurnsAMessageIntoAMention() {
        val engine = RuleEngine(listOf(rule("giveaway", action = RuleAction.Notify)))
        val item = engine.apply(message("giveaway starting"))
        assertTrue(item!!.isMention)
        // Without a color of its own the message keeps the mention highlight from the settings.
        assertNull(item.highlight)
    }

    @Test
    fun aHighlightWithoutColorUsesTheMentionColor() {
        val engine = RuleEngine(listOf(rule("giveaway")))
        val item = engine.apply(message("giveaway starting"))!!
        assertEquals(ChatItem.MENTION_HIGHLIGHT, item.highlight)
        assertFalse(item.isMention)
    }

    @Test
    fun aRuleColorBeatsTheMentionColor() {
        val engine = RuleEngine(listOf(rule("giveaway"), rule("giveaway", color = RED)))
        assertEquals(RED, engine.apply(message("giveaway starting"))?.highlight)
        val reversed = RuleEngine(listOf(rule("giveaway", color = RED), rule("giveaway")))
        assertEquals(RED, reversed.apply(message("giveaway starting"))?.highlight)
    }

    @Test
    fun hideWins() {
        val engine = RuleEngine(listOf(rule("spam", color = RED), rule("spam", action = RuleAction.Hide)))
        assertNull(engine.apply(message("spam spam")))
    }

    @Test
    fun unmentionTakesAwayAMention() {
        val engine = RuleEngine(listOf(rule("chatter.lesh.me", action = RuleAction.Unmention)))
        val item = engine.apply(message("get it on chatter.lesh.me").copy(isMention = true))!!
        assertFalse(item.isMention)
        assertEquals(Silenced.Mention, item.silenced)
        assertTrue("a message it does not match keeps its mention", engine.apply(message("hi lesh").copy(isMention = true))!!.isMention)
    }

    @Test
    fun unmentionBeatsNotifyWhereverItStands() {
        val notify = rule("giveaway", action = RuleAction.Notify, color = RED)
        val unmention = rule("nightbot", target = RuleTarget.Author, action = RuleAction.Unmention)
        listOf(listOf(notify, unmention), listOf(unmention, notify)).forEach { rules ->
            val item = RuleEngine(rules).apply(message("giveaway starting", login = "nightbot"))!!
            assertFalse(item.isMention)
            assertNull("no highlight from the notify rule either", item.highlight)
        }
    }

    @Test
    fun unmentionKeepsAHighlightAndLosesToHide() {
        val highlight = RuleEngine(listOf(rule("drop", color = RED), rule("drop", action = RuleAction.Unmention)))
        assertEquals(RED, highlight.apply(message("drop"))?.highlight)
        val hide = RuleEngine(listOf(rule("drop", action = RuleAction.Unmention), rule("drop", action = RuleAction.Hide)))
        assertNull(hide.apply(message("drop")))
    }

    @Test
    fun silenceKeepsTheMentionWithoutANotification() {
        val rules = listOf(rule("giveaway", action = RuleAction.Silence), rule("giveaway", action = RuleAction.Notify))
        val item = RuleEngine(rules).apply(message("giveaway starting"))!!
        assertTrue(item.isMention)
        assertEquals(Silenced.Notification, item.silenced)
    }

    @Test
    fun silenceMakesNoMention() {
        val item = RuleEngine(listOf(rule("giveaway", action = RuleAction.Silence))).apply(message("giveaway starting"))!!
        assertFalse(item.isMention)
        assertNull(item.highlight)
    }

    @Test
    fun unmentionBeatsSilence() {
        val rules = listOf(rule("drop", action = RuleAction.Silence), rule("drop", action = RuleAction.Unmention))
        val item = RuleEngine(rules).apply(message("drop").copy(isMention = true))!!
        assertFalse(item.isMention)
        assertEquals(Silenced.Mention, item.silenced)
    }

    @Test
    fun rulesCanBeLimitedToOneChannel() {
        val engine = RuleEngine(listOf(rule("drop", action = RuleAction.Hide, channel = "forsen")))
        assertNull(engine.apply(message("drop", channel = "forsen")))
        assertEquals("drop", engine.apply(message("drop", channel = "xqc"))?.text)
    }

    @Test
    fun disabledRulesAndOwnMessagesAreLeftAlone() {
        val engine = RuleEngine(listOf(rule("hi", action = RuleAction.Hide, enabled = false)))
        assertTrue(engine.isEmpty)

        val hiding = RuleEngine(listOf(rule("hi", action = RuleAction.Hide)))
        val own = message("hi", isOwn = true)
        assertSame(own, hiding.apply(own))
    }

    /**
     * `(a+)+$` against a long run of a's that does not match takes a backtracking engine forever;
     * RE2 is as fast as with any other pattern.
     */
    @Test
    fun aPatternThatWouldBacktrackRunsInLinearTime() {
        val engine = RuleEngine(listOf(rule("(a+)+$", regex = true, color = RED)))
        val started = System.nanoTime()
        assertNull(engine.apply(message("a".repeat(400) + "!"))?.highlight)
        assertEquals(RED, engine.apply(message("aaaa"))?.highlight)
        val millis = (System.nanoTime() - started) / 1_000_000
        assertTrue("took $millis ms", millis < 1_000)
        assertFalse(RuleEngine.skips("(a+)+$"))
    }

    /**
     * Shapes no heuristic catches (an alternation matching the same text twice, a bounded repeat of
     * one) run on RE2 as well and finish.
     */
    @Test
    fun ambiguousRepetitionRunsInLinearTimeToo() {
        listOf("(a|a)*$", "(a|aa){1,30}$", "(.*a){12}").forEach { pattern ->
            val engine = RuleEngine(listOf(rule(pattern, regex = true, color = RED)))
            val started = System.nanoTime()
            engine.apply(message("a".repeat(400) + "!"))
            val millis = (System.nanoTime() - started) / 1_000_000
            assertTrue("$pattern took $millis ms", millis < 1_000)
        }
    }

    /**
     * RE2 has no lookarounds or backreferences, and other engines cannot be stopped, so such
     * patterns are not used at all.
     */
    @Test
    fun aPatternRE2CannotRunIsNotUsed() {
        listOf("(?<!@)lesh", """(?=x)(\w+\s?)*$""", """(a)\1""", "(unclosed").forEach { pattern ->
            assertTrue(pattern, RuleEngine.skips(pattern))
            assertTrue(pattern, RuleEngine(listOf(rule(pattern, regex = true, color = RED))).isEmpty)
        }
    }

    /** The rule editor says which of the two it is, so the user knows what to fix. */
    @Test
    fun aBrokenPatternIsToldApartFromOneRE2LeavesOut() {
        listOf("(unclosed", "[a-", "a{2,1}", """\""").forEach { pattern ->
            assertEquals(pattern, PatternProblem.Broken, RuleEngine.problem(pattern))
        }
        listOf("(?<!@)lesh", "foo(?=bar)", """(a)\1""").forEach { pattern ->
            assertEquals(pattern, PatternProblem.Unsupported, RuleEngine.problem(pattern))
        }
        // Finding nothing right now is no problem.
        assertNull(RuleEngine.problem("""^zzz\d{40}$"""))
    }

    @Test
    fun ordinaryPatternsAreUsed() {
        assertFalse(RuleEngine.skips("""^!\w+"""))
        assertFalse(RuleEngine.skips("(foo|bar)+"))
        assertFalse(RuleEngine.skips("""\bgiveaway\b"""))
    }

    /** Plain words still match whole words. */
    @Test
    fun plainWordsAreNotAffected() {
        val engine = RuleEngine(listOf(rule("(?<!@)lesh", color = RED)))
        assertEquals(RED, engine.apply(message("look (?<!@)lesh here"))?.highlight)
    }

    private companion object {
        const val RED = 0xFFFF0000.toInt()
    }

    @Test
    fun manyRulesTogetherMatchLikeEachAlone() {
        val words = listOf("drop", "free drop", "nightbot", "Nächt", "ss", "ß", ":)", "😀", "bot_")
        val rules = words.flatMap { word -> listOf(RuleTarget.Message, RuleTarget.Author, RuleTarget.Any).map { rule(word, target = it) } }
        val together = RuleEngine(rules)
        val messages = listOf("a FREE DROP", "drop_ :)", "nächt 😀", "ẞ", "nothing", "x".repeat(495) + " drop", "x".repeat(498) + " drop", "")
            .flatMap { text -> listOf("nightbot", "someone", "bot_").map { message(text, login = it) } } +
            message("hi").copy(displayName = "日本 drop") + message("hi").copy(login = null, displayName = null)
        messages.forEach { item ->
            val alone = rules.filter { !RuleEngine(listOf(it)).matching(item).isEmpty() }
            assertEquals(item.text, alone, together.matching(item))
        }
        assertEquals(listOf("drop"), RuleEngine(listOf(rule("drop"))).matching(messages[15]).map { it.pattern })
        assertTrue(RuleEngine(listOf(rule("drop"))).matching(messages[18]).isEmpty())
    }
}
