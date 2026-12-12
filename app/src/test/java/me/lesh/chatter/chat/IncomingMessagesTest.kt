package me.lesh.chatter.chat

import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.settings.Settings
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the app handles what Twitch sends (bans, deletions, mentions, a channel's first ROOMSTATE),
 * fed with nothing but IRC lines.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class IncomingMessagesTest {
    private val dispatcher = StandardTestDispatcher()
    private val scope = TestScope(dispatcher)
    private val settings = MutableStateFlow(Settings(messageLimit = 50))

    private val buffers = MessageBuffers(scope, dispatcher, settings)
    private val rooms = Rooms()
    private val windows = ChatWindows()
    private val chatters = ChatterRegistry()

    private val emotes = object : EmoteSource {
        override fun lookup(channelId: String?, word: String): Emote? = null
        override fun lookupOwnTwitch(channelId: String?, word: String): Emote? = null
    }
    private val builder = MessageBuilder(emotes, { _, _, _ -> emptyList() }, chatters)

    private val notices = object : ChatNotices {
        override fun chatCleared() = "Chat cleared."
        override fun timeout(name: String, seconds: Int) = "$name timed out for $seconds seconds."
        override fun ban(name: String) = "$name banned."
        override fun notConfirmed() = "Not confirmed."
        override fun messagesMissing() = "Missing."
        override fun messagesMaybeMissing() = "Maybe missing."
    }

    private class CountedStats : ChatStats {
        var received = 0
        var mentions = 0
        var sent = 0
        override fun countReceived(channel: String) { received++ }
        override fun countMention(by: TalkedTo?) { mentions++ }
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>) { sent++ }
    }

    private val stats = CountedStats()
    private var filters = ChatFilters(mentions = MentionMatcher("lukas", emptyList()))

    private val mentioned = mutableListOf<Pair<ChatItem, Boolean>>()
    private val mentionOwners = mutableListOf<String?>()
    private var self = "lukas"
    private val whispered = mutableListOf<Pair<InboxWhisper, Boolean>>()
    private val roomsFound = mutableListOf<String>()
    private val refused = mutableListOf<String>()
    private val wrote = mutableListOf<Pair<String, String>>()

    /** The user ids of the accounts on the phone, by login. */
    private val accounts = mapOf("lukas" to "1", "second" to "2")

    /** The active account is the one [self] names. */
    private val threads = FollowedThreads(account = { accounts[self] }) { clock }

    private val penalized = PenalizedChatters { clock }
    private val moderated = mutableSetOf("forsen")

    private val incoming = IncomingMessages(
        builder = builder,
        buffers = buffers,
        rooms = rooms,
        windows = windows,
        chatters = chatters,
        notices = notices,
        stats = stats,
        filters = { filters },
        selfLogin = { self },
        accountOf = { login -> accounts[login.lowercase()] },
        onMention = { item, watched, owner ->
            mentioned += item to watched
            mentionOwners += owner
        },
        onWhisper = { whisper, watched -> whispered += whisper to watched },
        onRoomFound = { roomsFound += it },
        onRefused = { channel, echoId -> refused += "$channel/$echoId" },
        onWrote = { userId, channelId -> wrote += userId to channelId },
        threads = threads,
        penalized = penalized,
        moderates = { it in moderated },
        now = { clock },
    )

    private var clock = 1_000_000L

    private val window = Any()

    private fun line(raw: String) = IrcMessage.parse(raw)!!

    private fun privmsg(from: String, text: String, channel: String = "forsen", id: String = text.hashCode().toString()) =
        line("@id=$id;display-name=$from :$from!$from@$from.tmi.twitch.tv PRIVMSG #$channel :$text")

    // ---- messages ------------------------------------------------------------------------------

    @Test
    fun aMessageLandsInItsChannelAndIsCounted() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "hello"))
        assertEquals(1, stats.received)
        assertEquals(listOf("someone"), chatters.names("forsen"))
    }

    @Test
    fun aMutedWordNeverReachesTheChannel() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(muted = MuteFilter(keywords = listOf("spoiler")))
        incoming.handle(privmsg("someone", "spoiler ahead"))
        incoming.handle(privmsg("someone", "nothing to see"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertEquals(listOf("nothing to see"), buffers.messages("forsen").value.map { it.text })
        assertEquals("only what reaches the chat is counted", 1, stats.received)
        watcher.cancel()
    }

    @Test
    fun watchStreaksTurnedOffNeverReachTheChannel() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(watchStreaks = false)
        incoming.handle(
            line(
                "@id=w;login=someone;display-name=someone;msg-id=viewermilestone;msg-param-category=watch-streak;" +
                    "msg-param-value=5 :tmi.twitch.tv USERNOTICE #forsen",
            ),
        )
        incoming.handle(privmsg("someone", "hello"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertEquals(listOf("hello"), buffers.messages("forsen").value.map { it.text })
        watcher.cancel()
    }

    @Test
    fun aMutedMessageStillMarksHowFarTheChannelHasBeenRead() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(muted = MuteFilter(keywords = listOf("spoiler")))
        incoming.handle(
            line("@id=1;tmi-sent-ts=1700000000000 :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :spoiler ahead")
        )
        // Otherwise the next reconnect would fetch it from the history again.
        assertEquals(1700000000000L, incoming.lastLive("forsen"))
    }

    @Test
    fun aRuleThatHidesAMessageHidesIt() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(
            rules = RuleEngine(listOf(ChatRule(id = "r1", pattern = "bet", action = RuleAction.Hide))),
        )
        incoming.handle(privmsg("someone", "bet"))
        incoming.handle(privmsg("someone", "hello"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertEquals(listOf("hello"), buffers.messages("forsen").value.map { it.text })
        watcher.cancel()
    }

    // ---- own messages ---------------------------------------------------------------------------

    private fun own(id: String, text: String = id, sentAt: Long = System.currentTimeMillis()) = ChatItem(
        id = id, channel = "forsen", kind = MessageKind.Chat, timestamp = sentAt,
        login = "lukas", text = text, isOwn = true,
    )

    private fun ids() = buffers.messages("forsen").value.map { it.id }

    @Test
    fun aSentMessageTakesTheIdTwitchAnswersWith() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.handle(line("@badges=;id=real-1 :tmi.twitch.tv USERSTATE #forsen"))
        advanceUntilIdle()
        assertEquals(listOf("real-1"), ids())
        watcher.cancel()
    }

    @Test
    fun onlyAMessageTwitchTookCountsAsWritten() = runTest(dispatcher) {
        buffers.open("forsen")
        listOf(
            "@user-id=1 :tmi.twitch.tv GLOBALUSERSTATE",
            "@room-id=99 :tmi.twitch.tv ROOMSTATE #forsen",
            "@badges= :tmi.twitch.tv USERSTATE #forsen",
            "@msg-id=msg_slowmode :tmi.twitch.tv NOTICE #forsen :This room is in slow mode.",
        ).map(::line).forEach { incoming.arrived(it); incoming.handle(it) }
        assertEquals(emptyList<Pair<String, String>>(), wrote)

        incoming.arrived(line("@badges=;id=real :tmi.twitch.tv USERSTATE #forsen"))
        assertEquals(listOf("1" to "99"), wrote)
    }

    @Test
    fun anAnswerThatHadToWaitCountsForTheAccountItWasMeantFor() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(line("@user-id=1 :tmi.twitch.tv GLOBALUSERSTATE"))
        incoming.handle(line("@room-id=99 :tmi.twitch.tv ROOMSTATE #forsen"))
        val answer = line("@badges=;id=real :tmi.twitch.tv USERSTATE #forsen")
        incoming.arrived(answer)
        // The channel's emotes are still loading while the user switches accounts.
        incoming.handle(line("@user-id=2 :tmi.twitch.tv GLOBALUSERSTATE"))
        incoming.handle(answer)
        assertEquals(listOf("1" to "99"), wrote)
    }

    @Test
    fun aJoinsUserstateNamesNoMessage() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.handle(line("@badges= :tmi.twitch.tv USERSTATE #forsen"))
        incoming.handle(line("@badges=;id=real-1 :tmi.twitch.tv USERSTATE #forsen"))
        advanceUntilIdle()
        assertEquals(listOf("real-1"), ids())
        watcher.cancel()
    }

    @Test
    fun aRefusedMessageLeavesTheNextOneItsOwnId() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.sent(own("local-2"))
        incoming.handle(line("@msg-id=msg_duplicate :tmi.twitch.tv NOTICE #forsen :Your message is identical."))
        incoming.handle(line("@badges=;id=real-2 :tmi.twitch.tv USERSTATE #forsen"))
        advanceUntilIdle()
        assertEquals(listOf("local-1", "real-2"), ids().filter { it.startsWith("local-") || it.startsWith("real-") })
        watcher.cancel()
    }

    @Test
    fun aRefusedMessageIsStruckOutAndHandedBack() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.handle(line("@msg-id=msg_slowmode :tmi.twitch.tv NOTICE #forsen :This room is in slow mode."))
        advanceUntilIdle()
        assertEquals(listOf("forsen/local-1"), refused)
        assertTrue(buffers.messages("forsen").value.first { it.id == "local-1" }.deleted)
        watcher.cancel()
    }

    @Test
    fun aNoticeWithNothingWaitingRefusesNothing() = runTest(dispatcher) {
        incoming.handle(line("@msg-id=msg_channel_suspended :tmi.twitch.tv NOTICE #forsen :This channel does not exist."))
        assertTrue(refused.isEmpty())
    }

    @Test
    fun aMessageWhoseAnswerWasLostIsNotGivenTheNextOnesId() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1", sentAt = System.currentTimeMillis() - 60_000))
        clock += 60_000
        incoming.sent(own("local-2"))
        incoming.handle(line("@badges=;id=real-2 :tmi.twitch.tv USERSTATE #forsen"))
        advanceUntilIdle()
        assertEquals(listOf("local-1", "real-2"), ids())
        watcher.cancel()
    }

    @Test
    fun aMessageTwitchNeverAnsweredIsStruckOutSaidAndHandedBack() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.expire("forsen", "local-1")
        advanceUntilIdle()
        assertEquals(listOf("forsen/local-1"), refused)
        val shown = buffers.messages("forsen").value
        assertTrue(shown.first { it.id == "local-1" }.deleted)
        assertEquals("Not confirmed.", shown.last().systemText)
        assertFalse(incoming.isUnconfirmed("forsen", "local-1"))
        watcher.cancel()
    }

    @Test
    fun aConfirmedMessageIsNotGivenUpOn() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.handle(line("@badges=;id=real-1 :tmi.twitch.tv USERSTATE #forsen"))
        incoming.expire("forsen", "local-1")
        advanceUntilIdle()
        assertTrue(refused.isEmpty())
        assertEquals(listOf("real-1"), ids())
        watcher.cancel()
    }

    @Test
    fun ownMessagesAreTimedOnTwitchsClock() = runTest(dispatcher) {
        buffers.open("forsen")
        // Twitch's clock is 5 s ahead of the phone's; the line took 100 ms to arrive.
        incoming.handle(line("@id=a;tmi-sent-ts=${clock + 4_900} :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hi"))
        assertEquals(clock + 4_900, incoming.ownTimestamp("forsen"))

        // Held back for a while: it looks older, which barely moves the estimate.
        incoming.handle(line("@id=b;tmi-sent-ts=${clock + 1_900} :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hi"))
        clock += 10
        assertTrue(incoming.ownTimestamp("forsen") >= clock + 4_800)
    }

    @Test
    fun anOwnMessageIsNeverTimedBeforeTheNewestOneShown() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(line("@id=a;tmi-sent-ts=${clock + 60_000} :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hi"))
        incoming.handle(line("@id=b;tmi-sent-ts=${clock - 60_000} :someone!someone@someone.tmi.twitch.tv PRIVMSG #other :hi"))
        assertTrue(incoming.ownTimestamp("forsen") >= clock + 60_000)
    }

    // ---- mentions -------------------------------------------------------------------------------

    @Test
    fun aMentionInTheChannelOnScreenIsNotSomethingToRingAbout() = runTest(dispatcher) {
        buffers.open("forsen")
        windows.setVisible(window, visible = true, channels = setOf("forsen"))
        incoming.handle(privmsg("someone", "hey lukas"))

        assertEquals(1, mentioned.size)
        assertTrue("the user was looking at it", mentioned.single().second)
        assertEquals(1, stats.mentions)
    }

    @Test
    fun aMentionInAChannelNobodyIsLookingAtIsUnreadAndWorthRinging() = runTest(dispatcher) {
        buffers.open("forsen")
        windows.setVisible(window, visible = true, channels = setOf("xqc"))
        incoming.handle(privmsg("someone", "hey lukas"))

        assertFalse(mentioned.single().second)
        assertEquals(mapOf("forsen" to 1), unreadAfterPublish())
    }

    @Test
    fun aMentionBelongsToTheAccountItWasMatchedFor() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "hey lukas", id = "a"))
        self = "second"
        filters = filters.copy(mentions = MentionMatcher("second", emptyList()))
        incoming.handle(privmsg("someone", "hey second", id = "b"))

        assertEquals(listOf("a", "b"), mentioned.map { it.first.id })
        assertEquals(listOf("1", "2"), mentionOwners)
    }

    @Test
    fun aSharedChatMentionInTwoOpenChannelsRingsOnce() = runTest(dispatcher) {
        buffers.open("forsen")
        buffers.open("xqc")
        val tags = "source-room-id=1;source-id=s1"
        incoming.handle(line("@id=a;room-id=1;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hey lukas"))
        incoming.handle(line("@id=b;room-id=2;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #xqc :hey lukas"))

        assertEquals(listOf("a"), mentioned.map { it.first.id })
        assertEquals(1, stats.mentions)
    }

    @Test
    fun theUsersOwnMessagesAreNeitherUnreadNorMentions() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("lukas", "lukas talking to himself"))
        assertEquals(emptyList<Pair<ChatItem, Boolean>>(), mentioned)
        assertEquals("nothing arrived from anybody else", 0, stats.received)
        assertEquals(emptyMap<String, Int>(), unreadAfterPublish())
    }

    private fun reply(from: String, to: String, thread: String, id: String) = line(
        "@id=$id;display-name=$from;reply-parent-msg-id=$thread;reply-parent-user-login=$to;" +
            "reply-thread-parent-msg-id=$thread :$from!$from@$from.tmi.twitch.tv PRIVMSG #forsen :@$to sure",
    )

    @Test
    fun othersGoingOnInAThreadTheUserStartedAreMentions() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(reply("someone", to = "lukas", thread = "root", id = "a"))
        incoming.handle(reply("other", to = "someone", thread = "root", id = "b"))
        assertEquals(listOf("a", "b"), mentioned.map { it.first.id })
    }

    @Test
    fun answeringInAThreadFollowsIt() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.sent(own("local-1").copy(reply = ReplyInfo("root", "someone", "someone", "question", threadId = "root")))
        incoming.handle(reply("other", to = "someone", thread = "root", id = "b"))
        incoming.handle(reply("other", to = "someone", thread = "elsewhere", id = "c"))
        assertEquals(listOf("b"), mentioned.map { it.first.id })
    }

    @Test
    fun anUnfollowedThreadStaysQuietEvenAfterTheNextAnswer() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(reply("someone", to = "lukas", thread = "root", id = "a"))
        threads.unfollow("root")
        incoming.handle(reply("someone", to = "lukas", thread = "root", id = "b"))
        incoming.handle(reply("other", to = "someone", thread = "root", id = "c"))
        assertEquals("only direct answers still mention", listOf("a", "b"), mentioned.map { it.first.id })
    }

    @Test
    fun theNextAccountDoesNotFollowThePreviousOnesThreads() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(reply("someone", to = "lukas", thread = "root", id = "a"))
        threads.unfollow("other-root")
        switchTo("second")
        incoming.handle(reply("other", to = "someone", thread = "root", id = "b"))
        incoming.handle(reply("someone", to = "second", thread = "other-root", id = "c"))
        incoming.handle(reply("other", to = "someone", thread = "other-root", id = "d"))
        assertEquals("and does not keep its unfollows", listOf("a", "c", "d"), mentioned.map { it.first.id })
        assertEquals(listOf("1", "2", "2"), mentionOwners)
    }

    /** Read for the previous account, e.g. history whose load began before the switch. */
    @Test
    fun aMessageReadForThePreviousAccountFollowsNothingForTheNext() = runTest(dispatcher) {
        buffers.open("forsen")
        val answered = reply("someone", to = "lukas", thread = "root", id = "a").at(2_000)
        switchTo("second")
        incoming.addHistory("forsen", listOf(answered), missedFrom = 1_000L, self = "lukas")
        incoming.sent(own("local-1").copy(reply = ReplyInfo("x", "someone", "someone", "question", threadId = "mine")))
        incoming.handle(reply("other", to = "someone", thread = "root", id = "b"))
        incoming.handle(reply("other", to = "someone", thread = "mine", id = "c"))
        assertEquals(listOf("a"), mentioned.map { it.first.id })
        assertEquals(emptyMap<String, Long>(), threads.followed.value)
    }

    private fun switchTo(login: String) {
        self = login
        filters = filters.copy(mentions = MentionMatcher(login, emptyList()))
    }

    @Test
    fun aThreadQuietForHoursIsLetGo() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(reply("someone", to = "lukas", thread = "root", id = "a"))
        clock += FollowedThreads.QUIET_MS - 1
        incoming.handle(reply("other", to = "someone", thread = "root", id = "b"))
        clock += FollowedThreads.QUIET_MS
        incoming.handle(reply("other", to = "someone", thread = "root", id = "c"))
        assertEquals("each reply keeps it going", listOf("a", "b"), mentioned.map { it.first.id })
    }

    // ---- mentions missed while the connection was down --------------------------------------------

    private fun history(vararg items: ChatItem, missedFrom: Long? = 1_000L) =
        incoming.addHistory(items.first().channel, items.toList(), missedFrom, self)

    private fun IrcMessage.at(time: Long) =
        builder.build(this, self, null, filters.mentions, historical = true)!!.copy(timestamp = time)

    @Test
    fun aMissedMentionIsReportedToTheAccountItWasMatchedFor() = runTest(dispatcher) {
        buffers.open("forsen")
        self = "second"
        filters = filters.copy(mentions = MentionMatcher("second", emptyList()))
        history(privmsg("someone", "hey second", id = "a").at(2_000), privmsg("someone", "hey all", id = "b").at(2_001))

        assertEquals(listOf("a"), mentioned.map { it.first.id })
        assertEquals(listOf("2"), mentionOwners)
        assertEquals(1, stats.mentions)
    }

    @Test
    fun theFirstLoadOfAChannelReportsNoMentions() = runTest(dispatcher) {
        buffers.open("forsen")
        history(privmsg("someone", "hey lukas").at(2_000), missedFrom = null)
        assertEquals(1, history(privmsg("someone", "lukas?").at(500)).size)
        assertEquals("the second is from before the drop", emptyList<Pair<ChatItem, Boolean>>(), mentioned)
    }

    @Test
    fun aMissedMentionIsReportedOnce() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "hey lukas", id = "live"))
        repeat(2) {
            history(privmsg("someone", "hey lukas", id = "live").at(2_000), privmsg("someone", "lukas?", id = "missed").at(2_001))
        }
        assertEquals(listOf("live", "missed"), mentioned.map { it.first.id })
    }

    @Test
    fun aMissedSharedChatMentionInSeveralOpenChannelsIsReportedOnce() = runTest(dispatcher) {
        val channels = listOf("forsen", "xqc", "lirik")
        channels.forEach(buffers::open)
        fun copy(channel: String) = line(
            "@id=$channel;room-id=1;source-room-id=1;source-id=s1 " +
                ":someone!someone@someone.tmi.twitch.tv PRIVMSG #$channel :hey lukas",
        )
        incoming.handle(copy("forsen"))
        history(copy("xqc").at(2_000))
        history(copy("lirik").at(2_000))
        assertEquals(listOf("forsen"), mentioned.map { it.first.id })
    }

    @Test
    fun aMissedReplyInAFollowedThreadIsAMention() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.sent(own("local-1").copy(reply = ReplyInfo("root", "someone", "someone", "question", threadId = "root")))
        val fresh = history(
            reply("other", to = "someone", thread = "root", id = "a").at(2_000),
            reply("other", to = "someone", thread = "elsewhere", id = "b").at(2_001),
        )
        assertEquals(listOf("a"), mentioned.map { it.first.id })
        assertEquals("highlighted in the chat too", listOf(true, false), fresh.map { it.isMention })
    }

    @Test
    fun aThreadThatStartedMeanwhileIsFollowed() = runTest(dispatcher) {
        buffers.open("forsen")
        history(
            reply("someone", to = "lukas", thread = "root", id = "a").at(2_000),
            reply("other", to = "someone", thread = "root", id = "b").at(2_001),
        )
        incoming.handle(reply("other", to = "someone", thread = "root", id = "c"))
        assertEquals(listOf("a", "b", "c"), mentioned.map { it.first.id })
    }

    @Test
    fun aMissedMentionThatWasDeletedIsNotReported() = runTest(dispatcher) {
        buffers.open("forsen")
        history(privmsg("someone", "hey lukas").at(2_000).copy(deleted = true))
        assertEquals(emptyList<Pair<ChatItem, Boolean>>(), mentioned)
    }

    private fun TestScope.unreadAfterPublish(): Map<String, Int> {
        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        watcher.cancel()
        return buffers.unreadMessages.value
    }

    // ---- moderation ------------------------------------------------------------------------------

    @Test
    fun aBanStrikesThroughEverythingThatChatterSaidAndSaysSo() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("rulebreaker", "one"))
        incoming.handle(privmsg("rulebreaker", "two"))
        incoming.handle(privmsg("someone", "three"))
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen :rulebreaker"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        val shown = buffers.messages("forsen").value
        assertEquals(listOf(true, true, false, false), shown.map { it.deleted })
        assertEquals("rulebreaker banned.", shown.last().systemText)
        watcher.cancel()
    }

    @Test
    fun aTimeoutSaysHowLong() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(line("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #forsen :rulebreaker"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertEquals("rulebreaker timed out for 600 seconds.", buffers.messages("forsen").value.single().systemText)
        watcher.cancel()
    }

    @Test
    fun beingTimedOutCountsDownFromNow() {
        incoming.handle(line("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #forsen :Lukas"))
        assertEquals(mapOf("forsen" to Penalty.TimedOut(clock + 600_000)), rooms.penalties.value)
    }

    @Test
    fun beingBannedIsKeptPerChannel() {
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen :lukas"))
        assertEquals(mapOf("forsen" to Penalty.Banned), rooms.penalties.value)
    }

    @Test
    fun someoneElsesTimeoutLeavesTheInputAlone() {
        incoming.handle(line("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #forsen :rulebreaker"))
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen"))
        assertTrue(rooms.penalties.value.isEmpty())
    }

    @Test
    fun someoneElsesTimeoutAndBanAreKeptWhereTheUserModerates() {
        incoming.handle(line("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #forsen :rulebreaker"))
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen :spammer"))
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen"))
        assertEquals(
            mapOf("forsen" to mapOf("rulebreaker" to Penalty.TimedOut(clock + 600_000), "spammer" to Penalty.Banned)),
            penalized.penalties.value,
        )
    }

    @Test
    fun someoneElsesBanIsNotKeptWhereTheUserDoesNotModerate() {
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #xqc :spammer"))
        assertTrue(penalized.penalties.value.isEmpty())
    }

    /** Only EventSub tells of a lifted ban, and only with the scopes for it. */
    @Test
    fun aMessageFromSomeoneBannedShowsTheBanWasLifted() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen :spammer"))
        incoming.handle(privmsg("spammer", "sorry"))
        assertTrue(penalized.penalties.value.isEmpty())
    }

    @Test
    fun aMessageFromASharedChatPartnerLeavesTheBanHere() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen :spammer"))
        incoming.handle(
            line("@id=p1;room-id=1;source-room-id=2;display-name=spammer :spammer!spammer@spammer.tmi.twitch.tv PRIVMSG #forsen :hi"),
        )
        assertEquals(Penalty.Banned, penalized.penalties.value["forsen"]?.get("spammer"))
    }

    /** After a restart the CLEARCHAT is gone; Twitch's refusal says how long is left. */
    @Test
    fun aRefusalSaysHowLongTheTimeoutLasts() {
        incoming.handle(line("@msg-id=msg_timedout :tmi.twitch.tv NOTICE #forsen :You are timed out for 297 more seconds."))
        assertEquals(Penalty.TimedOut(clock + 297_000), rooms.penalties.value["forsen"])

        incoming.handle(line("@msg-id=msg_banned :tmi.twitch.tv NOTICE #xqc :You are permanently banned from talking in xqc."))
        assertEquals(Penalty.Banned, rooms.penalties.value["xqc"])
    }

    @Test
    fun aMessageThatGetsThroughEndsABan() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen :lukas"))
        incoming.sent(own("local-1"))
        incoming.handle(line("@badges=;id=real-1 :tmi.twitch.tv USERSTATE #forsen"))
        assertTrue(rooms.penalties.value.isEmpty())
    }

    @Test
    fun aClearedChatKeepsItsMessagesAndSaysWhatHappened() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "hello"))
        incoming.handle(line(":tmi.twitch.tv CLEARCHAT #forsen"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        val shown = buffers.messages("forsen").value
        assertEquals(listOf("hello", "Chat cleared."), shown.map { it.text })
        assertFalse("clearing is not deleting, the user can still read back", shown.first().deleted)
        watcher.cancel()
    }

    @Test
    fun aDeletedMessageIsStruckThroughByItsId() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "oops", id = "msg-1"))
        incoming.handle(privmsg("someone", "fine", id = "msg-2"))
        incoming.handle(line("@target-msg-id=msg-1 :tmi.twitch.tv CLEARMSG #forsen :oops"))

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertEquals(listOf(true, false), buffers.messages("forsen").value.map { it.deleted })
        watcher.cancel()
    }

    // ---- what Twitch says about the room -----------------------------------------------------------

    @Test
    fun theFirstRoomStateOfAChannelIsWhenItsEmotesCanBeFetched() = runTest(dispatcher) {
        incoming.handle(line("@room-id=22484632;slow=30 :tmi.twitch.tv ROOMSTATE #forsen"))
        assertEquals(listOf("22484632"), roomsFound)
        assertEquals(30, rooms.states.value["forsen"]?.slow)

        incoming.handle(line("@room-id=22484632;slow=0 :tmi.twitch.tv ROOMSTATE #forsen"))
        assertEquals("the id was known, so nothing is fetched twice", listOf("22484632"), roomsFound)
        assertEquals(0, rooms.states.value["forsen"]?.slow)
    }

    @Test
    fun theBadgesInAUserStateSayWhatTheUserMayDoHere() = runTest(dispatcher) {
        incoming.handle(line("@badges=moderator/1 :tmi.twitch.tv USERSTATE #forsen"))
        assertEquals(ChatRole.Moderator, rooms.roles.value["forsen"])
        assertTrue(rooms.isPrivileged("forsen"))
        assertFalse("forsen" in rooms.subscribed.value)
        incoming.handle(line("@badges=subscriber/12,premium/1 :tmi.twitch.tv USERSTATE #forsen"))
        assertTrue("forsen" in rooms.subscribed.value)
        incoming.handle(line("@badges=founder/0 :tmi.twitch.tv USERSTATE #forsen"))
        assertTrue("a founder is a subscriber", "forsen" in rooms.subscribed.value)
    }

    // ---- whispers ------------------------------------------------------------------------------------

    @Test
    fun aWhisperIsReadAlreadyWhenItsTabIsInFront() = runTest(dispatcher) {
        windows.setVisible(window, visible = true, channels = emptySet())
        windows.whispersVisible.value = true
        incoming.handle(line("@display-name=Someone;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :hello"))
        assertTrue(whispered.single().second)

        windows.whispersVisible.value = false
        incoming.handle(line("@display-name=Someone;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :again"))
        assertFalse(whispered.last().second)
    }

    @Test
    fun aWhisperBelongsToTheAccountTwitchSentItTo() = runTest(dispatcher) {
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :hello"))
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER Second :hi"))
        assertEquals(listOf("1", "2"), whispered.map { it.first.owner })
    }

    /** One still in the queue when its account was removed has nobody left to be shown to. */
    @Test
    fun aWhisperForAnAccountThatIsGoneIsDropped() = runTest(dispatcher) {
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER removed :hello"))
        assertEquals(emptyList<Pair<InboxWhisper, Boolean>>(), whispered)
    }

    @Test
    fun aMutedWhisperNeverArrives() = runTest(dispatcher) {
        filters = filters.copy(muted = MuteFilter(blocked = setOf("someone")))
        incoming.handle(line("@display-name=Someone;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :hello"))
        assertEquals(emptyList<Pair<InboxWhisper, Boolean>>(), whispered)
    }
}
