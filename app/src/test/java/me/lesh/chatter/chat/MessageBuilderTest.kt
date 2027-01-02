package me.lesh.chatter.chat

import me.lesh.chatter.badges.Badge
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.FfzEffects
import me.lesh.chatter.irc.IrcMessage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageBuilderTest {
    private val thirdParty = mapOf(
        "OMEGALUL" to Emote("OMEGALUL", "1", "u1", EmoteProvider.Bttv),
        "RainTime" to Emote("RainTime", "2", "u2", EmoteProvider.SevenTv, zeroWidth = true),
        "LULW" to Emote("LULW", "3", "u3", EmoteProvider.Ffz),
    )
    private val own = mapOf("Kappa" to Emote("Kappa", "25", "k", EmoteProvider.Twitch))

    private val emotes = object : EmoteSource {
        override fun lookup(channelId: String?, word: String) = thirdParty[word]
        override fun lookupOwnTwitch(channelId: String?, word: String) = own[word]
    }
    private val builder = MessageBuilder(emotes, { _, _, _ -> emptyList() })
    private val mentions = MentionMatcher("lukas", listOf("chatter"))

    private fun privmsg(text: String, tags: String = "") =
        IrcMessage.parse("@id=x;display-name=User${if (tags.isEmpty()) "" else ";$tags"} :user!user@user.tmi.twitch.tv PRIVMSG #chan :$text")!!

    private fun build(msg: IrcMessage) = builder.build(msg, "lukas", "1", mentions)!!

    @Test
    fun aMessageBuiltBeforeTheChannelsListsArriveGetsThemWhenBuiltAgain() {
        var loaded = false
        val channelEmotes = object : EmoteSource {
            override fun lookup(channelId: String?, word: String) = thirdParty[word]?.takeIf { loaded }
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
            override fun complete(channelId: String?) = loaded
        }
        val channelBadges = object : BadgeSource {
            override fun resolve(channelId: String?, badgesTag: String?, userId: String?) =
                if (loaded) listOf(Badge("b", "Subscriber")) else emptyList()
            override fun complete(channelId: String?) = loaded
        }
        val item = MessageBuilder(channelEmotes, channelBadges)
            .build(privmsg("OMEGALUL hi", "badges=subscriber/12"), "lukas", "1", mentions)!!
        item.body.prepare()
        assertTrue(item.badges.isEmpty())

        loaded = true
        val rebuilt = item.copy(body = item.body.rebuilt())
        assertEquals("OMEGALUL", (rebuilt.segments[0] as Segment.EmoteSeg).emote.name)
        assertEquals(listOf("Subscriber"), rebuilt.badges.map { it.title })
    }

    @Test
    fun twitchEmotesFromTag() {
        val item = build(privmsg("Kappa hi Kappa", "emotes=25:0-4,9-13"))
        assertEquals(3, item.segments.size)
        assertEquals("Kappa", (item.segments[0] as Segment.EmoteSeg).emote.name)
        assertEquals(Segment.Text(" hi "), item.segments[1])
        assertEquals("25", (item.segments[2] as Segment.EmoteSeg).emote.id)
    }

    @Test
    fun twitchEmotePositionsCountCodePoints() {
        // The emoji is 2 UTF-16 units but 1 code point, so Twitch puts the emote at 2.
        val text = "😀 Kappa"
        val item = build(privmsg(text, "emotes=25:2-6"))
        val emote = item.segments.filterIsInstance<Segment.EmoteSeg>().single()
        assertEquals("Kappa", emote.emote.name)
    }

    @Test
    fun invalidEmoteRangesAreIgnored() {
        val item = build(privmsg("hi", "emotes=25:0-10"))
        assertEquals(listOf<Segment>(Segment.Text("hi")), item.segments)
    }

    @Test
    fun thirdPartyEmotesAndZeroWidth() {
        val item = build(privmsg("OMEGALUL RainTime nice LULW"))
        val first = item.segments[0] as Segment.EmoteSeg
        assertEquals("OMEGALUL", first.emote.name)
        assertEquals(listOf("RainTime"), first.overlays.map { it.name })
        assertEquals(Segment.Text(" nice "), item.segments[1])
        assertEquals("LULW", (item.segments[2] as Segment.EmoteSeg).emote.name)
    }

    @Test
    fun zeroWidthWithoutBaseIsNormalEmote() {
        val item = build(privmsg("RainTime"))
        val seg = item.segments.single() as Segment.EmoteSeg
        assertEquals("RainTime", seg.emote.name)
        assertTrue(seg.overlays.isEmpty())
    }

    @Test
    fun linksAndMentions() {
        val item = build(privmsg("see twitch.tv/forsen and https://x.com/a @someone e.g."))
        val links = item.segments.filterIsInstance<Segment.Link>()
        assertEquals(listOf("https://twitch.tv/forsen", "https://x.com/a"), links.map { it.url })
        assertEquals("twitch.tv/forsen", links[0].text)
        assertEquals(listOf("@someone"), item.segments.filterIsInstance<Segment.Mention>().map { it.name })
    }

    @Test
    fun mentionsOfActiveChattersCarryTheirColor() {
        val chatters = ChatterRegistry().apply {
            remember("chan", "Forsen", "Forsen", 0xFF00FF00.toInt())
            remember("chan", "nocolor", "NoColor", null)
            remember("other", "elsewhere", "Elsewhere", 0xFFFF0000.toInt())
        }
        val builder = MessageBuilder(emotes, { _, _, _ -> emptyList() }, chatters)
        val mentioned = builder.build(privmsg("@forsen, @NoColor @elsewhere @stranger"), "lukas", "1", mentions)!!
            .segments.filterIsInstance<Segment.Mention>()

        // Known chatters keep their login (for coloring), even with trailing punctuation.
        assertEquals(listOf("forsen", "NoColor", null, null), mentioned.map { it.login })
        assertEquals(listOf(0xFF00FF00.toInt(), null, null, null), mentioned.map { it.color })
    }

    /** Several people can share a name in Japanese, Korean or Chinese, and none of them gets the other's color. */
    @Test
    fun aMentionByTheNameShownBelongsToTheOnlyOneWhoHasIt() {
        val chatters = ChatterRegistry().apply {
            remember("chan", "daniel", "다니엘", 0xFF00FF00.toInt())
            remember("chan", "sakura_one", "さくら", null)
            setPresent("chan", mapOf("daniel" to "다니엘", "sakura_two" to "さくら", "lurker" to "ルカ"))
            remember("other", "elsewhere", "하루", null)
        }
        val builder = MessageBuilder(emotes, { _, _, _ -> emptyList() }, chatters)
        val mentioned = builder.build(privmsg("@다니엘, @さくら @ルカ @하루 @다니"), "lukas", "1", mentions)!!
            .segments.filterIsInstance<Segment.Mention>()
        assertEquals(listOf("daniel", null, "lurker", null, null), mentioned.map { it.login })
        assertEquals(0xFF00FF00.toInt(), mentioned.first().color)
        assertEquals("@다니엘,", mentioned.first().name)
    }

    @Test
    fun mentionsOfUsersFromTheTwitchChatterList() {
        val chatters = ChatterRegistry().apply {
            setPresent("chan", mapOf("lurker" to "Lurker"))
            remember("chan", "Forsen", "Forsen", 0xFF00FF00.toInt())
        }
        val builder = MessageBuilder(emotes, { _, _, _ -> emptyList() }, chatters)
        val mentioned = builder.build(privmsg("@Lurker @stranger"), "lukas", "1", mentions)!!
            .segments.filterIsInstance<Segment.Mention>()

        // Listed but silent chatters are colored from their login, not skipped.
        assertEquals(listOf("Lurker", null), mentioned.map { it.login })
        assertEquals(listOf(null, null), mentioned.map { it.color })
        // Recently active chatters still come first in the suggestions.
        assertEquals(listOf("Forsen", "Lurker"), chatters.names("chan"))
    }

    @Test
    fun actionMessages() {
        val item = build(privmsg("\u0001ACTION waves\u0001"))
        assertEquals(MessageKind.Action, item.kind)
        assertEquals("waves", item.text)
    }

    @Test
    fun mentionDetection() {
        assertTrue(build(privmsg("hey @Lukas how are you")).isMention)
        assertTrue(build(privmsg("LUKAS!")).isMention)
        assertTrue(build(privmsg("I love chatter")).isMention)
        assertFalse(build(privmsg("lukasz is here")).isMention)
    }

    @Test
    fun ownMessagesAreNeverMentions() {
        val msg = IrcMessage.parse("@id=y :lukas!lukas@lukas.tmi.twitch.tv PRIVMSG #chan :lukas talking to himself")!!
        val item = builder.build(msg, "lukas", "1", mentions)!!
        assertTrue(item.isOwn)
        assertFalse(item.isMention)
    }

    @Test
    fun repliesStripTheLeadingMentionAndShiftEmotes() {
        val tags = "reply-parent-msg-id=p;reply-parent-user-login=lukas;reply-parent-display-name=Lukas;" +
            "reply-parent-msg-body=hi\\sthere;emotes=25:7-11"
        val item = build(privmsg("@lukas Kappa yes", tags))
        assertEquals("Kappa yes", item.text)
        assertEquals("Kappa", (item.segments[0] as Segment.EmoteSeg).emote.name)
        assertEquals("hi there", item.reply!!.parentBody)
        assertTrue("reply to me counts as mention", item.isMention)
    }

    @Test
    fun repliesKnowTheConversationTheyArePartOf() {
        val deep = build(privmsg("@lukas yes", "reply-parent-msg-id=p;reply-parent-user-login=lukas;reply-thread-parent-msg-id=root"))
        assertEquals("p", deep.reply!!.parentId)
        assertEquals("root", deep.reply!!.threadId)

        // An answer to the first message has no thread of its own: the parent is the start.
        val first = build(privmsg("@lukas yes", "reply-parent-msg-id=p;reply-parent-user-login=lukas"))
        assertEquals("p", first.reply!!.threadId)
    }

    @Test
    fun repliesStripTheMentionByDisplayName() {
        // Twitch writes the display name into the message, which may look nothing like the login.
        val tags = "reply-parent-msg-id=p;reply-parent-user-login=lukas;reply-parent-display-name=ルカス;" +
            "reply-parent-msg-body=hi;emotes=25:5-9"
        val item = build(privmsg("@ルカス Kappa yes", tags))
        assertEquals("Kappa yes", item.text)
        assertEquals("Kappa", (item.segments[0] as Segment.EmoteSeg).emote.name)
    }

    @Test
    fun ownEchoUsesUserEmotes() {
        val item = builder.buildOwn("chan", "Kappa OMEGALUL", mapOf("display-name" to "Lukas", "color" to "#00FF00"), "lukas", "42", "1", null)
        assertEquals(listOf("Kappa", "OMEGALUL"), item.segments.filterIsInstance<Segment.EmoteSeg>().map { it.emote.name })
        assertEquals("Lukas", item.displayName)
        assertEquals(0xFF00FF00.toInt(), item.color)
    }

    @Test
    fun ownEchoWearsTheBadgesOfOtherClientsThoughUserStateHasNoUserId() {
        val supporter = Badge("s", "Chatter supporter")
        val builder = MessageBuilder(emotes, { _, _, userId -> if (userId == "42") listOf(supporter) else emptyList() })
        // A channel's USERSTATE, as Twitch sends it: badges, but no user-id.
        val channelUserState = mapOf("badges" to "subscriber/12", "display-name" to "Lukas")
        val item = builder.buildOwn("chan", "hi", channelUserState, "lukas", "42", "1", null)
        assertEquals(listOf("Chatter supporter"), item.badges.map { it.title })
    }

    @Test
    fun anFfzEffectEmoteChangesTheEmoteBeforeIt() {
        val flip = Emote("ffzX", "720508", "x", EmoteProvider.Ffz, modifier = 3)
        val source = object : EmoteSource {
            override fun lookup(channelId: String?, word: String) = if (word == "ffzX") flip else thirdParty[word]
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
        }
        fun segments(text: String, options: EmoteOptions = EmoteOptions()) =
            MessageBuilder(source, { _, _, _ -> emptyList() }) { options }.build(privmsg(text), "lukas", "1", mentions)!!.segments

        val flipped = segments("OMEGALUL RainTime ffzX").single() as Segment.EmoteSeg
        assertEquals(listOf("RainTime"), flipped.overlays.map { it.name })
        assertEquals(listOf("ffzX"), flipped.modifiers.map { it.name })
        assertEquals(FfzEffects.FLIP_X, FfzEffects.of(flipped.modifiers))
        // With nothing before it, or with effects off, it is an emote of its own.
        assertEquals(listOf("ffzX"), segments("ffzX").filterIsInstance<Segment.EmoteSeg>().map { it.emote.name })
        assertEquals(listOf("OMEGALUL", "ffzX"), segments("OMEGALUL ffzX", EmoteOptions(ffzEffects = false)).filterIsInstance<Segment.EmoteSeg>().map { it.emote.name })
        // A word between them ends the emote it could change.
        assertEquals(2, segments("OMEGALUL hi ffzX").filterIsInstance<Segment.EmoteSeg>().size)
    }

    @Test
    fun emoteOptions() {
        val unlisted = Emote("Secret", "4", "u4", EmoteProvider.SevenTv, unlisted = true)
        val source = object : EmoteSource {
            override fun lookup(channelId: String?, word: String) = if (word == "Secret") unlisted else thirdParty[word]
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
        }
        fun segments(options: EmoteOptions, text: String, tags: String = "") =
            MessageBuilder(source, { _, _, _ -> emptyList() }) { options }.build(privmsg(text, tags), "lukas", "1", mentions)!!.segments

        // Emotes off: everything is text, also Twitch emotes from the tag.
        assertEquals(listOf<Segment>(Segment.Text("Kappa OMEGALUL")), segments(EmoteOptions(enabled = false), "Kappa OMEGALUL", "emotes=25:0-4"))
        // Zero-width off: the overlay becomes a normal emote next to the base.
        val noZw = segments(EmoteOptions(zeroWidth = false), "OMEGALUL RainTime")
        assertEquals(listOf("OMEGALUL", "RainTime"), noZw.filterIsInstance<Segment.EmoteSeg>().map { it.emote.name })
        // Unlisted 7TV emotes are text unless enabled.
        assertEquals(listOf<Segment>(Segment.Text("Secret")), segments(EmoteOptions(showUnlisted = false), "Secret"))
        assertTrue(segments(EmoteOptions(showUnlisted = true), "Secret").single() is Segment.EmoteSeg)
    }

    @Test
    fun aProvidersGlobalEmotesCanStayTextWhileItsChannelEmotesShow() {
        val global = Emote("monkaS", "5", "u5", EmoteProvider.Bttv)
        val channel = Emote("forsenE", "6", "u6", EmoteProvider.Bttv, isChannel = true)
        val source = object : EmoteSource {
            override fun lookup(channelId: String?, word: String) = mapOf("monkaS" to global, "forsenE" to channel, "LULW" to thirdParty.getValue("LULW"))[word]
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
        }
        val options = EmoteOptions(globalsOff = setOf(EmoteProvider.Bttv))
        val segments = MessageBuilder(source, { _, _, _ -> emptyList() }) { options }.build(privmsg("monkaS forsenE LULW"), "lukas", "1", mentions)!!.segments
        assertEquals(Segment.Text("monkaS "), segments.first())
        assertEquals(listOf("forsenE", "LULW"), segments.filterIsInstance<Segment.EmoteSeg>().map { it.emote.name })
    }

    @Test
    fun sharedChatMessagesFromAPartnerWearTheBadgesOfTheirChannel() {
        val asked = mutableListOf<Pair<String?, String?>>()
        val builder = MessageBuilder(emotes, { channelId, tag, _ -> asked += channelId to tag; emptyList() })
        val tags = "room-id=1;source-room-id=2;source-id=shared;badges=subscriber/0;" +
            "source-badges=moderator/1,subscriber/12;source-badge-info=subscriber/14"
        val item = builder.build(privmsg("hi", tags), "lukas", "1", mentions)!!
        item.body.prepare()

        assertEquals("2", item.sourceRoomId)
        assertEquals("shared", item.sharedId)
        // Looked up where they were earned, not where the copy arrived.
        assertEquals(listOf<Pair<String?, String?>>("2" to "moderator/1,subscriber/12"), asked)
        assertEquals("rules by role see the same ones", "moderator/1,subscriber/12", item.badgesTag)
    }

    /** Twitch sends `source-badges` empty or not at all for somebody who wears nothing there. */
    @Test
    fun whoWearsNoBadgeInThePartnersChannelWearsNoneOnTheCopy() {
        for (nothing in listOf("", "source-badges=;source-badge-info=;")) {
            val asked = mutableListOf<Pair<String?, String?>>()
            val builder = MessageBuilder(emotes, { channelId, tag, _ -> asked += channelId to tag; emptyList() })
            val tags = "room-id=1;source-room-id=2;source-id=shared;${nothing}badge-info=subscriber/27;badges=subscriber/24"
            val message = builder.build(privmsg("hi", tags), "lukas", "1", mentions)!!
            val notice = builder.build(
                IrcMessage.parse("@id=n;login=sub;msg-id=sharedchatnotice;$tags :tmi.twitch.tv USERNOTICE #chan :hi")!!,
                "lukas",
                "1",
                mentions,
            )!!
            for (item in listOf(message, notice)) {
                item.body.prepare()
                assertEquals("rules and the search by role", null, item.badgesTag)
            }
            assertEquals(listOf<Pair<String?, String?>>("2" to null, "2" to null), asked)
        }
    }

    @Test
    fun aMessageWrittenHereKeepsItsBadgesDuringASharedChat() {
        assertEquals("subscriber/24", build(privmsg("hi", "room-id=1;source-room-id=1;source-id=x;badges=subscriber/24")).badgesTag)
    }

    @Test
    fun sharedChatMessagesWrittenHereAreNotFromAPartner() {
        val item = build(privmsg("hi", "room-id=1;source-room-id=1;source-id=x;source-badges=vip/1"))
        assertEquals(null, item.sourceRoomId)
        assertEquals("x", item.sharedId)

        val plain = build(privmsg("hi", "room-id=1"))
        assertEquals(null, plain.sourceRoomId)
        assertEquals(null, plain.sharedId)
    }

    @Test
    fun sharedChatNoticesAreMarkedAsWell() {
        val msg = IrcMessage.parse(
            "@id=n;login=sub;display-name=Sub;msg-id=sharedchatnotice;source-msg-id=sub;room-id=1;" +
                "source-room-id=2;source-id=s;system-msg=Sub\\ssubscribed. :tmi.twitch.tv USERNOTICE #chan",
        )!!
        val item = builder.build(msg, "lukas", "1", mentions)!!
        assertEquals(MessageKind.UserNotice, item.kind)
        assertEquals("2", item.sourceRoomId)
        assertEquals("s", item.sharedId)
    }

    @Test
    fun aSubMessageOfTheUserIsTheirOwn() {
        fun resub(login: String) = builder.build(
            IrcMessage.parse("@id=n;login=$login;msg-id=resub;room-id=1;system-msg=Resubscribed. :tmi.twitch.tv USERNOTICE #chan :hi all")!!,
            "lukas",
            "1",
            mentions,
        )!!
        assertEquals(true, resub("lukas").isOwn)
        assertEquals(false, resub("sub").isOwn)
    }

    @Test
    fun aLinkLeadsToALowerCaseScheme() {
        assertEquals("https://www.twitch.tv/x", MessageBuilder.linkTarget("Https://www.twitch.tv/x"))
        assertEquals("http://Example.com/A", MessageBuilder.linkTarget("HTTP://Example.com/A"))
        assertEquals("https://example.com", MessageBuilder.linkTarget("example.com"))
        assertEquals("https://example.com/a", MessageBuilder.linkTarget("https://example.com/a"))
        assertEquals("https://Example.com/?r=http://x", MessageBuilder.linkTarget("Example.com/?r=http://x"))
    }

    @Test
    fun parseColor() {
        assertEquals(0xFFFF0000.toInt(), MessageBuilder.parseColor("#FF0000"))
        assertEquals(null, MessageBuilder.parseColor(""))
        assertEquals(null, MessageBuilder.parseColor("#XYZ"))
    }

    @Test
    fun theAnsweredMessageIsQuotedWithItsEmotesAndLinks() {
        val tags = "reply-parent-msg-id=p;reply-parent-user-login=ole;reply-parent-display-name=ole;" +
            "reply-parent-msg-body=ole\\sOMEGALUL\\shttps://i.imgur.com/abc.png"
        val item = build(privmsg("@ole nice", tags))
        assertEquals(
            listOf(
                Segment.Text("ole "),
                Segment.EmoteSeg(thirdParty.getValue("OMEGALUL")),
                Segment.Text(" "),
                Segment.Link("https://i.imgur.com/abc.png", "https://i.imgur.com/abc.png"),
            ),
            item.quote,
        )
    }

    @Test
    fun theAnsweredMessageIsRebuiltFromTheAnswerInItsWritersColor() {
        val chatters = ChatterRegistry().apply { remember("chan", "ole", "Ole", 0xFF00FF00.toInt()) }
        val builder = MessageBuilder(emotes, { _, _, _ -> emptyList() }, chatters)
        val tags = "reply-parent-msg-id=p;reply-parent-user-login=ole;reply-parent-display-name=Ole;" +
            "reply-parent-msg-body=OMEGALUL\\sexample.com"
        val answer = builder.build(privmsg("@Ole nice", tags), "lukas", "1", mentions)!!

        val answered = answer.answered()!!
        assertEquals("p", answered.id)
        assertEquals("Ole", answered.displayName)
        assertEquals(0xFF00FF00.toInt(), answered.color)
        assertEquals(answer.quote, answered.segments)
        assertTrue(answered.segments[2] is Segment.Link)
        assertEquals(null, build(privmsg("OMEGALUL")).answered())
    }

    @Test
    fun aMessageThatAnswersNothingQuotesNothing() {
        assertTrue(build(privmsg("OMEGALUL")).quote.isEmpty())
    }

    /** The example from Twitch's docs. */
    @Test
    fun aGifFromTheTagReplacesItsTitle() {
        val url = "https://media4.giphy.com/media/joSNxeswxuc74Juo8X/giphy.gif?" +
            "cid=095d7a5dzizsiwgabonagkmigggv8v1spfai91ac3x0dsiy0&ep=v1_gifs_trending&rid=giphy.gif&ct=g"
        val item = build(privmsg("[Y A Y Yes GIF by Djemilah Birnie]", "gifs=0-33|joSNxeswxuc74Juo8X|$url"))
        assertEquals(listOf<Segment>(Segment.Gif("[Y A Y Yes GIF by Djemilah Birnie]", url)), item.segments)
        assertEquals("[Y A Y Yes GIF by Djemilah Birnie]", item.text)
    }

    @Test
    fun aGifInTheMiddleKeepsTheTextAroundIt() {
        val url = "https://media.giphy.com/media/b/giphy.gif"
        val item = build(privmsg("😀 [Kappa GIF] OMEGALUL", "gifs=2-12|b|$url"))
        assertEquals(
            listOf(Segment.Text("😀 "), Segment.Gif("[Kappa GIF]", url), Segment.Text(" "), Segment.EmoteSeg(thirdParty.getValue("OMEGALUL"))),
            item.segments,
        )
    }

    @Test
    fun aGifFromAnywhereButGiphyStaysText() {
        val item = build(privmsg("[Yes GIF]", "gifs=0-8|x|https://evil.example/giphy.gif"))
        assertEquals(listOf<Segment>(Segment.Text("[Yes GIF]")), item.segments)
    }

    @Test
    fun aGifInAReplyIsShiftedLikeEmotes() {
        val url = "https://media.giphy.com/media/b/giphy.gif"
        val tags = "reply-parent-msg-id=p;reply-parent-user-login=ole;reply-parent-display-name=ole;gifs=5-13|b|$url"
        val item = build(privmsg("@ole [Yes GIF]", tags))
        assertEquals(listOf<Segment>(Segment.Gif("[Yes GIF]", url)), item.segments)
    }

    @Test
    fun powerUpsAreReadFromTheMessageId() {
        assertEquals(PowerUp.GiantEmote, build(privmsg("Kappa", "msg-id=gigantified-emote-message;emotes=25:0-4")).powerUp)
        assertEquals(PowerUp.Highlighted, build(privmsg("hi", "msg-id=highlighted-message")).powerUp)
        assertEquals(PowerUp.Effect, build(privmsg("hi", "msg-id=animated-message;animation-id=simmer")).powerUp)
        assertEquals(null, build(privmsg("hi")).powerUp)
    }

    @Test
    fun aFirstMessageIsMarkedEvenWhenItIsYourOwn() {
        assertEquals(true, build(privmsg("hi", "first-msg=1")).isFirstMessage)
        assertEquals(false, build(privmsg("hi", "first-msg=0")).isFirstMessage)
        val own = IrcMessage.parse("@id=x;first-msg=1 :lukas!lukas@lukas.tmi.twitch.tv PRIVMSG #chan :hi")!!
        assertEquals(true, build(own).isFirstMessage)
    }

    @Test
    fun aRewardMessageKnowsItsReward() {
        assertEquals("r1", build(privmsg("hydrate!", "custom-reward-id=r1")).rewardId)
        assertEquals(null, build(privmsg("hi", "custom-reward-id=")).rewardId)
    }

    @Test
    fun aWatchStreakCountsItsStreams() {
        fun notice(tags: String) = IrcMessage.parse(
            "@id=n;login=user;display-name=User;$tags;system-msg=User\\swatched\\s5\\sconsecutive\\sstreams :tmi.twitch.tv USERNOTICE #chan",
        )!!
        val streak = build(notice("msg-id=viewermilestone;msg-param-category=watch-streak;msg-param-value=5"))
        assertEquals(5, streak.watchStreak)
        assertEquals(MessageKind.UserNotice, streak.kind)
        assertEquals(null, build(notice("msg-id=viewermilestone;msg-param-category=other;msg-param-value=5")).watchStreak)
        assertEquals(null, build(notice("msg-id=resub;msg-param-value=5")).watchStreak)
    }
    /** The tags as Twitch sent them, from Chatterino's `mod-streak-no-msg.json`; shortened. */
    @Test
    fun aModsAnniversarySaysWhoseItIs() {
        fun anniversary(says: String) = build(
            IrcMessage.parse(
                "@badges=moderator/1;system-msg=$says;login=somemod;id=a;user-id=7;msg-param-months=18;" +
                    "display-name=SomeMod;msg-id=modiversary :tmi.twitch.tv USERNOTICE #forsen",
            )!!,
        ).systemText
        val whole = "SomeMod has been a moderator for 18 months!"
        assertEquals(whole, anniversary("has\\sbeen\\sa\\smoderator\\sfor\\s18\\smonths!"))
        assertEquals("once Twitch names them", whole, anniversary("SomeMod\\shas\\sbeen\\sa\\smoderator\\sfor\\s18\\smonths!"))
    }

    @Test
    fun sharedChatBadgesRebuildOnlyWhenTheirTablesChange() {
        var badgeVersion = 0L
        val versionedBadges = object : BadgeSource {
            override fun resolve(channelId: String?, badgesTag: String?, userId: String?) = emptyList<Badge>()
            override fun complete(channelId: String?) = false
            override fun revision(channelId: String?) = badgeVersion
        }
        val versionedEmotes = object : EmoteSource {
            override fun lookup(channelId: String?, word: String) = null
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
            override fun revision(channelId: String?) = 0L
        }
        val body = MessageBuilder(versionedEmotes, versionedBadges)
            .build(privmsg("hello", "room-id=1;source-room-id=2;source-badges=subscriber/1"), "lukas", "1", mentions)!!.body
        body.prepare()
        assertTrue(body === body.rebuilt(setOf("2")))
        badgeVersion++
        assertTrue(body === body.rebuilt(setOf("3")))
        assertTrue(body !== body.rebuilt(setOf("2")))
    }

    @Test
    fun anArrivalWhileABodyIsBeingBuiltStillRebuildsThatBody() {
        var loaded = false
        var version = 0L
        val racingEmotes = object : EmoteSource {
            override fun lookup(channelId: String?, word: String): Emote? {
                val found = thirdParty[word]?.takeIf { loaded }
                if (!loaded) {
                    loaded = true
                    version++
                }
                return found
            }
            override fun lookupOwnTwitch(channelId: String?, word: String) = null
            override fun revision(channelId: String?) = version
            override fun complete(channelId: String?) = loaded
        }
        val versionedBadges = object : BadgeSource {
            override fun resolve(channelId: String?, badgesTag: String?, userId: String?) = emptyList<Badge>()
            override fun revision(channelId: String?) = 0L
        }
        val body = MessageBuilder(racingEmotes, versionedBadges)
            .build(privmsg("OMEGALUL"), "lukas", "1", mentions)!!.body
        body.prepare()
        assertEquals(listOf(Segment.Text("OMEGALUL")), body.segments)
        val rebuilt = body.rebuilt(setOf("1"))
        assertTrue(body !== rebuilt)
        rebuilt.prepare()
        assertEquals("OMEGALUL", (rebuilt.segments.single() as Segment.EmoteSeg).emote.name)
    }

    private fun List<Segment>.emoteNames() = filterIsInstance<Segment.EmoteSeg>().map { it.emote.name }

    @Test
    fun aWhisperShowsTheTwitchEmotesItCameWithAndGlobalOnes() {
        val received = builder.whisperSegments("PogChamp OMEGALUL Kappa", emotesTag = "305954156:0-7", outgoing = false)
        assertEquals("only the positions say which Twitch emotes it has", listOf("PogChamp", "OMEGALUL"), received.emoteNames())
        assertEquals("305954156", (received.first() as Segment.EmoteSeg).emote.id)
    }

    @Test
    fun aWhisperWithoutPositionsShowsTheTwitchEmotesTheUserHas() {
        assertEquals(listOf("Kappa"), builder.whisperSegments("Kappa hi", emotesTag = null, outgoing = false).emoteNames())
        assertEquals(listOf("Kappa"), builder.whisperSegments("Kappa hi", emotesTag = null, outgoing = true).emoteNames())
    }

    @Test
    fun aWhisperKeepsItsLinksForTheBubbleToOpen() {
        val segments = builder.whisperSegments("look https://example.com/a?b=1 Kappa", emotesTag = null, outgoing = false)
        assertEquals(listOf("https://example.com/a?b=1"), segments.filterIsInstance<Segment.Link>().map { it.url })
    }

    @Test
    fun ownEchoCarriesItsTwitchBadgesForTheSearch() {
        val item = builder.buildOwn("chan", "hi", mapOf("badges" to "moderator/1,subscriber/12"), "lukas", "42", "1", null)
        assertEquals("moderator/1,subscriber/12", item.badgesTag)
    }

    @Test
    fun aLinkEndsBeforeThePunctuationAroundIt() {
        fun links(text: String) = build(privmsg(text)).segments.filterIsInstance<Segment.Link>().map { it.url }
        val clip = "https://clips.twitch.tv/BlushingBoldTofu"
        for (end in listOf(",", ".", "!", "?", ")", "\"", ":", ";", "...", "?!", "),")) assertEquals("with $end", listOf(clip), links("watch $clip$end now"))
        for (around in listOf("($clip)", "\"$clip\"", "[$clip].", "<$clip>")) assertEquals(around, listOf(clip), links("this one $around is good"))
        assertEquals(listOf("https://example.com"), links("look at example.com, it is good"))
        // What belongs to the address stays.
        for (whole in listOf(
            "https://en.wikipedia.org/wiki/Kappa_(folklore)",
            "https://example.com/?q=a.b,c",
            "https://example.com/a/",
        )) assertEquals(listOf(whole), links("see $whole there"))
        assertEquals(listOf("https://en.wikipedia.org/wiki/Kappa_(folklore)"), links("(see https://en.wikipedia.org/wiki/Kappa_(folklore))."))
        for (none in listOf("e.g., this", "wow...", "(1.5)", "...", ".", "(", "\"'", "hi.)")) assertEquals(none, emptyList<String>(), links(none))
    }

    @Test
    fun thePunctuationAroundALinkIsStillShown() {
        val text = "this one (https://youtu.be/dQw4w9WgXcQ), then example.com!"
        val item = build(privmsg(text))
        assertEquals(text, item.text)
        assertEquals(
            text,
            item.segments.joinToString("") {
                when (it) {
                    is Segment.Text -> it.text
                    is Segment.Link -> it.text
                    else -> error("$it")
                }
            },
        )
    }

    /** One picture and one video, as people paste them into a sentence. */
    @Test
    fun aLinkInASentenceGetsItsPictureOrCard() {
        val links = build(privmsg("https://i.imgur.com/abcdefg.png, lol (https://youtu.be/dQw4w9WgXcQ)")).segments.filterIsInstance<Segment.Link>().map { it.url }
        assertEquals("https://i.imgur.com/abcdefg.png", ImageLinks.imageUrl(links[0], ImageLinks.DEFAULT_HOSTS))
        assertEquals("dQw4w9WgXcQ", PostLinks.find(links[1], setOf(PostSite.YouTube))?.key)
    }

    @Test
    fun aLinkIsFoundInTheTextWheneverTheMessageShowsOne() {
        val texts = listOf(
            "see twitch.tv/forsen", "https://x.com/a", "HTTP://X.COM", "x.com, nice", "(x.com)", "e.g. this", "hi...", "1.5 GB", "nothing", "a://b", "",
        )
        for (text in texts) {
            val shown = build(privmsg(text)).segments.any { it is Segment.Link }
            assertEquals(text, shown, MessageBuilder.hasLink(text))
        }
    }

    @Test
    fun aGiftOfManySubsIsTiedTogetherByItsId() {
        fun notice(tags: String) = IrcMessage.parse(
            "@id=n;login=user;display-name=User;$tags;system-msg=User\\sgifted :tmi.twitch.tv USERNOTICE #chan",
        )!!
        val whole = build(notice("msg-id=submysterygift;msg-param-mass-gift-count=50;msg-param-community-gift-id=123"))
        assertEquals(CommunityGift("123", recipient = null), whole.communityGift)
        val one = build(notice("msg-id=subgift;msg-param-community-gift-id=123;msg-param-recipient-user-name=someone"))
        assertEquals(CommunityGift("123", recipient = "someone"), one.communityGift)
        val fromPartner = notice("msg-id=sharedchatnotice;source-msg-id=subgift;msg-param-community-gift-id=123;msg-param-recipient-user-name=someone")
        assertEquals("under Twitch's name for a partner's notice too", one.communityGift, build(fromPartner).communityGift)
        assertEquals("to one chosen person", null, build(notice("msg-id=subgift;msg-param-recipient-user-name=someone")).communityGift)
    }
}
