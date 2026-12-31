package me.lesh.chatter.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.eventsub.EventSubEvent
import me.lesh.chatter.irc.IrcMessage
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote
import me.lesh.chatter.testing.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * How the app handles what Twitch sends (bans, deletions, mentions, a channel's first ROOMSTATE),
 * fed with IRC lines and the whispers EventSub delivers.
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
        override fun chatNotOpened(channel: String) = ""
    }

    private class CountedStats : ChatStats {
        var received = 0
        var mentions = 0
        /** When each counted message went out. */
        val sent = mutableListOf<Long>()
        override fun countReceived(channel: String) { received++ }
        override fun countMention(by: TalkedTo?) { mentions++ }
        override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) { sent += at }
    }

    private val stats = CountedStats()
    private var filters = ChatFilters(mentions = MentionMatcher("lukas", emptyList()))

    private val mentioned = mutableListOf<Pair<ChatItem, Boolean>>()
    private val mentionOwners = mutableListOf<String?>()

    /** Channels whose mentions do not notify, and the mentions that did, as "id@owner". */
    private val quiet = mutableSetOf<String>()
    private val alerted = mutableListOf<String>()
    private var self = "lukas"
    private var afterSnapshot: () -> Unit = {}
    private val whispered = mutableListOf<Pair<InboxWhisper, Boolean>>()
    private val whisperEmotes = mutableListOf<InboxWhisper>()
    private val roomsFound = mutableListOf<String>()
    private val refused = mutableListOf<String>()
    private val wrote = mutableListOf<Pair<String, String>>()

    /** The user ids of the accounts on the phone, by login. */
    private val accounts = mutableMapOf("lukas" to "1", "second" to "2")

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
        state = {
            ChatSnapshot(self, accounts[self], filters).also { afterSnapshot() }
        },
        accountOf = { login -> accounts[login.lowercase()] },
        onMention = { item, watched, owner ->
            mentioned += item to watched
            mentionOwners += owner
        },
        alert = { item, owner -> (item.channel !in quiet).also { if (it) alerted += "${item.id}@$owner" } },
        onWhisper = { whisper, watched -> whispered += whisper to watched },
        onWhisperEmotes = { whisperEmotes += it },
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
            line("@id=1;tmi-sent-ts=1700000000000 :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :spoiler ahead"),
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

    private fun notice(kind: String, says: String, writes: String? = null) = line(
        "@badges=subscriber/12;display-name=Friend;id=$kind;login=friend;msg-id=$kind;system-msg=${says.replace(" ", "\\s")};user-id=7 " +
            ":tmi.twitch.tv USERNOTICE #forsen" + writes?.let { " :$it" }.orEmpty(),
    )

    /** What the inbox shows once a [rule] that notifies matched Friend's sub, gift, raid and resub with a message. */
    private suspend fun TestScope.inboxOfFriendsNotices(rule: ChatRule): List<String> {
        buffers.open("forsen")
        filters = filters.copy(rules = RuleEngine(listOf(rule)))
        incoming.handle(notice("sub", "Friend subscribed at Tier 1."))
        incoming.handle(notice("subgift", "Friend gifted a Tier 1 sub to Someone!"))
        incoming.handle(notice("raid", "15 raiders from Friend have joined!"))
        incoming.handle(notice("resub", "Friend subscribed at Tier 1. They've subscribed for 12 months!", writes = "a whole year"))
        val inbox = MentionInboxRepository(MemoryStore(), MutableStateFlow("1"), backgroundScope)
        mentioned.forEach { (item, watched) -> inbox.add(item, read = watched, account = "1") }
        runCurrent()
        return inbox.mentions.value.map { it.text }
    }

    private val friendsNotices = setOf(
        "Friend subscribed at Tier 1.",
        "Friend gifted a Tier 1 sub to Someone!",
        "15 raiders from Friend have joined!",
        "a whole year",
    )

    @Test
    fun aNoticeMatchedByItsAuthorSaysInTheInboxWhatHappened() = runTest(dispatcher) {
        val shown = inboxOfFriendsNotices(ChatRule(id = "r", pattern = "friend", action = RuleAction.Notify, target = RuleTarget.Author))
        assertEquals(friendsNotices, shown.toSet())
    }

    @Test
    fun aNoticeMatchedByARoleSaysInTheInboxWhatHappened() = runTest(dispatcher) {
        val rule = ChatRule(id = "r", pattern = "", action = RuleAction.Notify, target = RuleTarget.Role, role = AuthorRole.Subscriber)
        assertEquals(friendsNotices, inboxOfFriendsNotices(rule).toSet())
    }

    // ---- own messages ---------------------------------------------------------------------------

    private fun own(id: String, text: String = id, sentAt: Long = System.currentTimeMillis()) = ChatItem(
        id = id,
        channel = "forsen",
        kind = MessageKind.Chat,
        timestamp = sentAt,
        login = "lukas",
        text = text,
        isOwn = true,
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
        // The chat keeps the row it already drew.
        assertEquals("local-1", buffers.messages("forsen").value.single().listKey)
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
    fun aMessageOfALostConnectionIsNotGivenTheNextOnesId() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1"))
        incoming.connectionLost()
        incoming.sent(own("local-2"))
        incoming.handle(line("@badges=;id=real-2 :tmi.twitch.tv USERSTATE #forsen"))
        advanceUntilIdle()
        assertEquals(listOf("local-1", "real-2"), ids())
        assertTrue("given up on like any other", incoming.isUnconfirmed("forsen", "local-1"))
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

    private val taken = line("@badges=;id=real :tmi.twitch.tv USERSTATE #forsen")

    private fun refusal(id: String) = line("@msg-id=$id :tmi.twitch.tv NOTICE #forsen :No.")

    private fun hello(id: String) = own(id, text = "hello", sentAt = clock)

    @Test
    fun aSentMessageCountsOnceTwitchTookItAndForWhenItWentOut() = runTest(dispatcher) {
        buffers.open("forsen")
        val sentAt = clock
        incoming.sent(own("local-1"))
        clock += 7_000
        assertEquals(emptyList<Long>(), stats.sent)
        incoming.handle(taken)
        assertEquals(listOf(sentAt), stats.sent)
    }

    @Test
    fun aRefusedMessageCountsOnlyOnceItGoesThrough() = runTest(dispatcher) {
        buffers.open("forsen")
        repeat(3) {
            incoming.sent(hello("local-$it"))
            incoming.handle(refusal("msg_followersonly"))
        }
        incoming.sent(hello("local-given-up"))
        incoming.expire("forsen", "local-given-up")
        assertEquals(0, stats.sent.size)

        incoming.sent(hello("local-last"))
        incoming.handle(taken)
        // Left and joined again, the channel's whole history is new.
        buffers.close("forsen")
        buffers.open("forsen")
        incoming.addHistory("forsen", listOf(hello("real")), missedFrom = null, ChatSnapshot(self))
        assertEquals(1, stats.sent.size)
    }

    @Test
    fun aHeldMessageCountsOnceAModLetsItThrough() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.sent(hello("local-1"))
        incoming.handle(refusal("msg_rejected"))
        clock += 60_000
        incoming.handle(line("@id=other;tmi-sent-ts=$clock :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hello"))
        assertEquals("another chatter's", 0, stats.sent.size)
        repeat(2) { incoming.handle(line("@id=real-$it;tmi-sent-ts=$clock :lukas!lukas@lukas.tmi.twitch.tv PRIVMSG #forsen :hello")) }
        assertEquals(1, stats.sent.size)
    }

    @Test
    fun aMessageFoundInTheHistoryAfterItsAnswerWasLostCounts() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.sent(hello("local-1"))
        incoming.connectionLost()
        val earlier = hello("yesterday").copy(timestamp = clock - 86_400_000)
        incoming.addHistory("forsen", listOf(earlier), missedFrom = null, ChatSnapshot(self))
        assertEquals("the same words, written before", 0, stats.sent.size)
        incoming.addHistory("forsen", listOf(hello("real")), missedFrom = clock, ChatSnapshot(self))
        assertEquals(1, stats.sent.size)
        incoming.expire("forsen", "local-1")
        assertEquals(1, stats.sent.size)
    }

    @Test
    fun aMessageWhoseAnswerTheUserDidNotWaitForCounts() = runTest(dispatcher) {
        buffers.open("forsen")
        incoming.sent(hello("left"))
        buffers.close("forsen")
        incoming.expire("forsen", "left")
        assertEquals("left the channel", 1, stats.sent.size)

        buffers.open("forsen")
        incoming.sent(hello("switched"))
        self = "second"
        incoming.expire("forsen", "switched")
        assertEquals("switched accounts", 2, stats.sent.size)

        incoming.sent(hello("logged-out"))
        incoming.clear()
        assertEquals("logged out", 3, stats.sent.size)
    }

    @Test
    fun aMessageTheHistoryHasBeforeItsAnswerCameLeavesTheNextOneItsOwnAnswer() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        val first = incoming.sent(own("local-1", text = "one"))
        val second = incoming.sent(own("local-2", text = "two"))
        val history = listOf(own("real-1", text = "one", sentAt = System.currentTimeMillis() - 1_000))
        incoming.sentBack("forsen", history)
        buffers.merge("forsen", history)
        incoming.handle(line("@badges=;id=real-1 :tmi.twitch.tv USERSTATE #forsen"))
        assertFalse(second.isCompleted)
        incoming.handle(line("@badges=;id=real-2 :tmi.twitch.tv USERSTATE #forsen"))
        advanceUntilIdle()
        assertEquals(listOf("real-1", "real-2"), ids())
        assertEquals(listOf(TwitchAnswer.Taken, TwitchAnswer.Taken), listOf(first.await(), second.await()))
        watcher.cancel()
    }

    @Test
    fun aMessageOfTheAccountUsedBeforeIsFoundInTheHistoryToo() = runTest(dispatcher) {
        buffers.open("forsen")
        val watcher = launch { buffers.messages("forsen").collect {} }
        incoming.sent(own("local-1", text = "hello"))
        self = "second"
        incoming.connectionLost()
        incoming.sentBack("forsen", listOf(own("other", text = "hello").copy(login = "second")))
        assertTrue("somebody else's words", incoming.isUnconfirmed("forsen", "local-1"))
        incoming.sentBack("forsen", listOf(own("real-1", text = "hello").copy(isOwn = false)))
        incoming.expire("forsen", "local-1")
        advanceUntilIdle()
        assertTrue(refused.isEmpty())
        assertEquals("the history brings Twitch's copy", emptyList<String>(), ids())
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
    fun aMentionBehindAnotherScreenIsUnread() = runTest(dispatcher) {
        buffers.open("forsen")
        windows.setVisible(window, visible = true, channels = setOf("forsen"))
        windows.setCovered(window, true)
        incoming.handle(privmsg("someone", "hey lukas"))

        assertFalse(mentioned.single().second)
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
    fun anAccountSwitchDuringProcessingKeepsTheOriginalMentionOwner() = runTest(dispatcher) {
        buffers.open("forsen")
        afterSnapshot = {
            switchTo("second")
            afterSnapshot = {}
        }
        incoming.handle(privmsg("someone", "hey lukas", id = "a"))

        assertEquals(listOf("a"), mentioned.map { it.first.id })
        assertEquals(listOf("1"), mentionOwners)
    }

    @Test
    fun aMentionForAnAccountRemovedDuringProcessingHasNoOwner() = runTest(dispatcher) {
        buffers.open("forsen")
        afterSnapshot = { accounts.remove("lukas") }
        incoming.handle(privmsg("someone", "hey lukas", id = "a"))

        assertEquals(listOf("a"), mentioned.map { it.first.id })
        assertEquals(listOf(null), mentionOwners)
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
    fun theSameSharedChatIdMentionsTwoAccountsIndependently() = runTest(dispatcher) {
        buffers.open("forsen")
        buffers.open("xqc")
        val tags = "source-room-id=1;source-id=s1"
        incoming.handle(line("@id=a;room-id=1;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hey lukas"))
        switchTo("second")
        incoming.handle(line("@id=b;room-id=2;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #xqc :hey second"))

        assertEquals(listOf("a", "b"), mentioned.map { it.first.id })
        assertEquals(listOf("1", "2"), mentionOwners)
    }

    @Test
    fun anAccountSwitchForgetsSharedChatMentions() = runTest(dispatcher) {
        buffers.open("forsen")
        val tags = "source-room-id=1;source-id=s1"
        fun shared(id: String, login: String) = line(
            "@id=$id;room-id=1;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hey $login",
        )
        incoming.handle(shared("a", "lukas"))
        switchTo("second")
        incoming.handle(shared("b", "second"))
        switchTo("lukas")
        incoming.handle(shared("c", "lukas"))

        assertEquals(listOf("a", "b", "c"), mentioned.map { it.first.id })
        assertEquals(listOf("1", "2", "1"), mentionOwners)
    }

    @Test
    fun aSharedMentionHeldBackForOneAccountAlertsOnlyTheNextOne() = runTest(dispatcher) {
        buffers.open("forsen")
        buffers.open("xqc")
        quiet += "forsen"
        val tags = "source-room-id=1;source-id=s1"
        incoming.handle(line("@id=a;room-id=1;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hey lukas"))
        switchTo("second")
        incoming.handle(line("@id=b;room-id=2;$tags :someone!someone@someone.tmi.twitch.tv PRIVMSG #xqc :hey second"))

        assertEquals(listOf("b@2"), alerted)
        assertEquals(listOf("1", "2"), mentionOwners)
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
    fun aRuleThatUnmentionsKeepsTheMessageButNotTheMention() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(
            rules = RuleEngine(listOf(ChatRule(id = "r1", pattern = "chatter.lukas.me", action = RuleAction.Unmention))),
        )
        incoming.handle(privmsg("someone", "get it on chatter.lukas.me"))
        assertEquals(emptyList<Pair<ChatItem, Boolean>>(), mentioned)
        assertEquals(0, stats.mentions)

        val watcher = launch { buffers.messages("forsen").collect {} }
        advanceUntilIdle()
        assertEquals(listOf("get it on chatter.lukas.me"), buffers.messages("forsen").value.map { it.text })
        watcher.cancel()
    }

    @Test
    fun anUnmentionedReplyInAFollowedThreadStaysQuiet() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(
            rules = RuleEngine(listOf(ChatRule(id = "r1", pattern = "nightbot", target = RuleTarget.Author, action = RuleAction.Unmention))),
        )
        incoming.handle(reply("someone", to = "lukas", thread = "root", id = "a"))
        incoming.handle(reply("nightbot", to = "someone", thread = "root", id = "b"))
        assertEquals(listOf("a"), mentioned.map { it.first.id })
    }

    @Test
    fun anUnmentionedAnswerToTheUserLeavesTheThreadUnfollowed() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(
            rules = RuleEngine(listOf(ChatRule(id = "r1", pattern = "nightbot", target = RuleTarget.Author, action = RuleAction.Unmention))),
        )
        incoming.handle(reply("nightbot", to = "lukas", thread = "root", id = "a"))
        incoming.handle(reply("other", to = "nightbot", thread = "root", id = "b"))
        assertEquals(emptyList<String>(), mentioned.map { it.first.id })
    }

    @Test
    fun aSilencedMentionStillReachesTheInbox() = runTest(dispatcher) {
        buffers.open("forsen")
        filters = filters.copy(
            rules = RuleEngine(listOf(ChatRule(id = "r1", pattern = "lukas", action = RuleAction.Silence))),
        )
        incoming.handle(privmsg("someone", "hey lukas"))
        assertEquals(Silenced.Notification, mentioned.single().first.silenced)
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
        incoming.addHistory("forsen", listOf(answered), missedFrom = 1_000L, current = ChatSnapshot("lukas", "1", filters))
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
        incoming.addHistory(items.first().channel, items.toList(), missedFrom, ChatSnapshot(self, accounts[self], filters))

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
    fun aMissedCopyAlertsWhenTheLiveOneCameInAQuietChannel() = runTest(dispatcher) {
        listOf("forsen", "xqc", "lirik").forEach(buffers::open)
        quiet += "forsen"
        fun copy(channel: String) = line(
            "@id=$channel;room-id=1;source-room-id=1;source-id=s1 " +
                ":someone!someone@someone.tmi.twitch.tv PRIVMSG #$channel :hey lukas",
        )
        incoming.handle(copy("forsen"))
        history(copy("xqc").at(2_000))
        history(copy("lirik").at(2_000))
        assertEquals(listOf("xqc@1"), alerted)
        assertEquals("one inbox entry", listOf("forsen"), mentioned.map { it.first.id })
        assertEquals(1, stats.mentions)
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

    /** Otherwise the input stays locked for as long as the clock was set back. */
    @Test
    fun aClockSetBackEndsTheTimeoutInsteadOfLengtheningIt() {
        incoming.handle(line("@ban-duration=600;tmi-sent-ts=1 :tmi.twitch.tv CLEARCHAT #forsen :lukas"))
        val timeout = rooms.penalties.value["forsen"] as Penalty.TimedOut
        assertEquals(600L, timeout.secondsLeft(clock))
        assertEquals("the last second shows as one", 1L, timeout.secondsLeft(clock + 599_999))
        assertEquals(0L, timeout.secondsLeft(clock + 600_000))
        assertEquals(0L, timeout.secondsLeft(clock - 900_000))
    }

    @Test
    fun beingTimedOutCountsDownFromNow() {
        incoming.handle(line("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #forsen :Lukas"))
        assertEquals(mapOf("forsen" to Penalty.TimedOut(clock, clock + 600_000)), rooms.penalties.value)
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
            mapOf("forsen" to mapOf("rulebreaker" to Penalty.TimedOut(clock, clock + 600_000), "spammer" to Penalty.Banned)),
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
        assertEquals(Penalty.TimedOut(clock, clock + 297_000), rooms.penalties.value["forsen"])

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
    fun aWhisperIsReadAlreadyOnlyWhenItsConversationIsOpen() = runTest(dispatcher) {
        windows.setVisible(window, visible = true, channels = emptySet())
        windows.whisperConversation.value = WhisperPartner("someone", "7")
        incoming.handle(line("@display-name=Someone;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :hello"))
        assertTrue(whispered.last().second)

        incoming.handle(line("@display-name=Other;user-id=8 :other!other@other.tmi.twitch.tv WHISPER lukas :hi"))
        assertFalse("someone else's whisper", whispered.last().second)

        windows.setVisible(window, visible = false, channels = emptySet())
        incoming.handle(line("@display-name=Someone;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :again"))
        assertFalse("the app is in the background", whispered.last().second)

        windows.setVisible(window, visible = true, channels = emptySet())
        windows.whisperConversation.value = null
        incoming.handle(line("@display-name=Someone;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :still"))
        assertFalse("only the list is open", whispered.last().second)
    }

    /** A conversation started by name knows no user id yet. */
    @Test
    fun aConversationWithoutAUserIdFindsItsWhispersByLogin() {
        val partner = WhisperPartner("someone", userId = null)
        assertTrue(partner.isWith(InboxWhisper(id = "1", login = "Someone", userId = "7", displayName = "Someone", text = "hi", timestamp = 0)))
        assertFalse(partner.isWith(InboxWhisper(id = "2", login = "other", userId = "8", displayName = "Other", text = "hi", timestamp = 0)))
        assertTrue(
            "a renamed person keeps their conversation",
            WhisperPartner("old", "7").isWith(InboxWhisper(id = "3", login = "new", userId = "7", displayName = "New", text = "hi", timestamp = 0)),
        )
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

    private fun whispered(text: String, to: String = "1", id: String = text) =
        EventSubEvent.Whispered(id, fromUserId = "7", fromLogin = "someone", fromDisplayName = "Someone", toUserId = to, text = text)

    @Test
    fun aWhisperThatCameBothWaysArrivesOnce() = watching("forsen") {
        buffers.open("forsen")
        incoming.whisperFromEventSub("1", whispered("twice"))
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :twice"))
        advanceUntilIdle()
        assertEquals(listOf("twice"), whispered.map { it.first.text })
        assertEquals(1, buffers.whispersIn("forsen").size)

        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER Second :twice"))
        assertEquals("the same text to another account is its own whisper", listOf("1", "2"), whispered.map { it.first.owner })
    }

    @Test
    fun ircsCopyComingSecondBringsTheEmotesEventSubLacks() = watching("forsen") {
        buffers.open("forsen")
        incoming.whisperFromEventSub("1", whispered("Kappa hi", id = "es-1"))
        advanceUntilIdle()
        assertTrue(buffers.whispersIn("forsen").single().segments.none { it is Segment.EmoteSeg })

        incoming.handle(line("@emotes=25:0-4;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :Kappa hi"))
        advanceUntilIdle()
        assertEquals(1, whispered.size)
        val later = whisperEmotes.single()
        assertEquals("es-1", later.id)
        assertEquals("1", later.owner)
        assertEquals("25:0-4", later.emotes)
        val shown = buffers.whispersIn("forsen").single()
        shown.body.prepare()
        assertEquals("25", (shown.segments.first() as Segment.EmoteSeg).emote.id)
    }

    @Test
    fun ircsCopyComingFirstKeepsItsEmotes() = runTest(dispatcher) {
        incoming.handle(line("@emotes=25:0-4;user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :Kappa hi"))
        incoming.whisperFromEventSub("1", whispered("Kappa hi"))
        assertEquals("25:0-4", whispered.single().first.emotes)
        assertTrue(whisperEmotes.isEmpty())
    }

    @Test
    fun aWhisperOverEventSubBelongsToTheSessionsAccount() = runTest(dispatcher) {
        incoming.whisperFromEventSub("2", whispered("hi", to = "2"))
        val (whisper, watched) = whispered.single()
        assertEquals(InboxWhisper("hi", "someone", "7", "Someone", "hi", whisper.timestamp, owner = "2"), whisper)
        assertFalse(watched)
    }

    @Test
    fun aWhisperTheUserSentIsNotReceivedOverEventSub() = runTest(dispatcher) {
        incoming.whisperFromEventSub("1", whispered("sent by me", to = "7"))
        assertEquals(emptyList<Pair<InboxWhisper, Boolean>>(), whispered)
    }

    @Test
    fun aWhisperOverEventSubTakesTheColorTheSenderChatsIn() = watching("forsen") {
        buffers.open("forsen")
        incoming.handle(line("@id=c1;color=#00FF00;display-name=Someone :someone!someone@someone.tmi.twitch.tv PRIVMSG #forsen :hello chat"))
        incoming.whisperFromEventSub("1", whispered("hello"))
        advanceUntilIdle()
        assertEquals(0xFF00FF00.toInt(), whispered.single().first.color)
        assertEquals("it shows in the chat as well", 1, buffers.whispersIn("forsen").size)
    }

    @Test
    fun aMutedWhisperOverEventSubNeverArrives() = runTest(dispatcher) {
        filters = filters.copy(muted = MuteFilter(blocked = setOf("someone")))
        incoming.whisperFromEventSub("1", whispered("hello"))
        assertEquals(emptyList<Pair<InboxWhisper, Boolean>>(), whispered)
    }

    private fun MessageBuffers.whispersIn(channel: String) = messages(channel).value.filter { it.whisper != null }

    /** Collects [channels] while [body] runs, since nothing is published to an unwatched one. */
    private fun watching(vararg channels: String, body: suspend kotlinx.coroutines.test.TestScope.() -> Unit) = runTest(dispatcher) {
        val watchers = channels.map { channel -> launch { buffers.messages(channel).collect {} } }
        body()
        advanceUntilIdle()
        watchers.forEach { it.cancel() }
    }

    @Test
    fun aWhisperShowsInEveryOpenChatAsSentToTheUser() = watching("forsen", "xqc") {
        buffers.open("forsen")
        buffers.open("xqc")
        incoming.handle(line("@display-name=Lukas;color=#FF0000 :tmi.twitch.tv USERSTATE #forsen"))
        incoming.handle(line("@display-name=Someone;user-id=7;color=#00FF00 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :hello"))
        advanceUntilIdle()

        val lines = listOf("forsen", "xqc").map { buffers.messages(it).value.single() }
        assertEquals(listOf("hello", "hello"), lines.map { it.text })
        assertEquals("one id, so a combined chat shows it once", 1, lines.map { it.sharedId }.distinct().size)
        val first = lines.first()
        assertEquals("someone", first.login)
        assertEquals(WhisperLine("lukas", "Lukas", 0xFFFF0000.toInt(), outgoing = false, partnerUserId = "7"), first.whisper)
        assertEquals("the name as the channel without a USERSTATE knows it", "lukas", lines.last().whisper?.toDisplayName)
        assertFalse("a whisper is not answered in the channel", first.canReply)
        assertEquals("the inbox still gets it", 1, whispered.size)
        assertEquals("no news of the channel", emptyMap<String, Int>(), buffers.unreadMessages.value)
    }

    @Test
    fun aCombinedChatShowsAWhisperOnce() = watching("+both") {
        buffers.open("forsen")
        buffers.open("xqc")
        buffers.setGroups(mapOf("+both" to listOf("forsen", "xqc")))
        incoming.handle(privmsg("someone", "before"))
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :hello"))
        advanceUntilIdle()
        assertEquals(listOf("before", "hello"), buffers.messages("+both").value.map { it.text })
    }

    @Test
    fun aWhisperSentShowsAsFromTheUser() = watching("forsen") {
        buffers.open("forsen")
        incoming.handle(privmsg("Someone", "hi"))
        incoming.sentWhisper("1", InboxWhisper(id = "sent-a", login = "someone", userId = "7", displayName = "someone", text = "hey", timestamp = 0))
        advanceUntilIdle()

        val sent = buffers.messages("forsen").value.last()
        assertEquals("lukas", sent.login)
        assertTrue(sent.isOwn)
        assertEquals(
            "the name the chat knows, as the recipient's was not looked up",
            WhisperLine("someone", "Someone", null, outgoing = true, partnerUserId = "7"),
            sent.whisper,
        )
    }

    /** Sent just before a switch to another account, which must not appear as its sender. */
    @Test
    fun aWhisperSentAsAnAccountNoLongerActiveStaysOutOfTheChat() = watching("forsen") {
        buffers.open("forsen")
        incoming.sentWhisper("2", InboxWhisper(id = "sent-b", login = "someone", displayName = "someone", text = "hey", timestamp = 0))
        advanceUntilIdle()
        assertEquals(emptyList<ChatItem>(), buffers.messages("forsen").value)
    }

    @Test
    fun aTimeoutInAChannelLeavesTheWhispersOfThatChatterAlone() = watching("forsen") {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "in the channel"))
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :private"))
        incoming.handle(line("@ban-duration=600 :tmi.twitch.tv CLEARCHAT #forsen :someone"))
        advanceUntilIdle()
        val byText = buffers.messages("forsen").value.associateBy { it.text }
        assertTrue(byText.getValue("in the channel").deleted)
        assertFalse(byText.getValue("private").deleted)
    }

    @Test
    fun anAccountSwitchTakesTheWhispersOutOfTheChat() = watching("forsen") {
        buffers.open("forsen")
        incoming.handle(privmsg("someone", "in the channel"))
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :private"))
        buffers.dropWhispers()
        advanceUntilIdle()
        assertEquals(listOf("in the channel"), buffers.messages("forsen").value.map { it.text })
    }

    private fun stored(id: String, text: String, at: Long, outgoing: Boolean = false, login: String = "someone") =
        InboxWhisper(id = id, login = login, userId = "7", displayName = "Someone", text = text, timestamp = at, owner = "1", outgoing = outgoing)

    @Test
    fun whispersThePreviousAccountLeftInTheInboxStayOutOfTheChat() = watching("forsen") {
        buffers.open("forsen")
        buffers.merge("forsen", listOf(privmsg("someone", "first").let { builder.build(it, "lukas", null, MentionMatcher("", emptyList()), historical = true)!!.copy(timestamp = 1_000) }))
        incoming.restoreWhispers("forsen", listOf(stored("a", "theirs", at = 2_000).copy(owner = "2"), stored("b", "mine", at = 2_000)))
        advanceUntilIdle()
        assertEquals(listOf("first", "mine"), buffers.messages("forsen").value.map { it.text })
    }

    @Test
    fun theInboxsWhispersComeBackIntoAReloadedChatAsFarBackAsItsHistory() = watching("forsen") {
        buffers.open("forsen")
        buffers.merge("forsen", listOf(privmsg("someone", "first").let { builder.build(it, "lukas", null, MentionMatcher("", emptyList()), historical = true)!!.copy(timestamp = 1_000) }))
        incoming.handle(line("@user-id=7;thread-id=7_1 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :live"))
        filters = filters.copy(muted = MuteFilter(blocked = setOf("pest")))

        advanceUntilIdle()
        val live = buffers.whispersIn("forsen").single()
        incoming.restoreWhispers(
            "forsen",
            listOf(
                stored(live.id.removePrefix("whisper-"), "live", clock),
                stored("7_1-1", "kept", 2_000),
                stored("sent-1", "sent too", 3_000, outgoing = true),
                stored("7_1-0", "older than the history", 500),
                stored("9_1-1", "muted", 2_500, login = "pest"),
            ),
        )
        advanceUntilIdle()

        val shown = buffers.messages("forsen").value
        assertEquals(listOf("first", "kept", "sent too", "live"), shown.map { it.text })
        assertTrue("faded like the rest of the history", shown[1].historical)
        assertEquals("lukas", shown[2].login)
    }

    /** A sent whisper has the same id in the chat as in the inbox, so the same text twice stays twice. */
    @Test
    fun sentWhispersComeBackByIdNotByText() = watching("forsen") {
        buffers.open("forsen")
        buffers.merge("forsen", listOf(privmsg("someone", "first").let { builder.build(it, "lukas", null, MentionMatcher("", emptyList()), historical = true)!!.copy(timestamp = 1_000) }))
        incoming.sentWhisper("1", stored("sent-live", "ok", 0, outgoing = true))
        advanceUntilIdle()

        incoming.restoreWhispers(
            "forsen",
            listOf(stored("sent-live", "ok", clock, outgoing = true), stored("sent-earlier", "ok", 2_000, outgoing = true)),
        )
        advanceUntilIdle()
        assertEquals(listOf("first", "ok", "ok"), buffers.messages("forsen").value.map { it.text })
    }

    @Test
    fun whispersStayOutOfTheChatWhenTurnedOffOrForAnotherAccount() = watching("forsen") {
        buffers.open("forsen")
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER Second :for the other account"))
        filters = filters.copy(whispersInChat = false)
        incoming.handle(line("@user-id=7 :someone!someone@someone.tmi.twitch.tv WHISPER lukas :turned off"))
        incoming.sentWhisper("1", InboxWhisper(id = "sent-c", login = "someone", displayName = "someone", text = "turned off too", timestamp = 0))
        advanceUntilIdle()
        assertEquals(emptyList<ChatItem>(), buffers.messages("forsen").value)
        assertEquals("the inbox still gets both", 2, whispered.size)
    }
}
