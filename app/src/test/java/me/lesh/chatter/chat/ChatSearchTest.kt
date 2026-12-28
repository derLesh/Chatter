package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The chat search reads words and Chatterino's filters from one line and finds messages by them,
 * without building any of them for drawing.
 */
class ChatSearchTest {
    private fun message(
        id: String,
        text: String,
        login: String = "mila",
        displayName: String = login.replaceFirstChar { it.uppercase() },
        timestamp: Long = id.toLong(),
        channel: String = "xqc",
        badges: List<String> = emptyList(),
        kind: MessageKind = MessageKind.Chat,
        isMention: Boolean = false,
        isFirstMessage: Boolean = false,
        reply: ReplyInfo? = null,
    ) = ChatItem(
        id = id,
        channel = channel,
        kind = kind,
        timestamp = timestamp,
        login = login,
        displayName = displayName,
        text = text,
        badgesTag = badges.joinToString(",") { "$it/1" }.ifEmpty { null },
        body = MessageBody.lazily(segments = { error("Built for drawing") }, badges = { error("Built for drawing") }),
        isMention = isMention,
        isFirstMessage = isFirstMessage,
        reply = reply,
    )

    private fun ids(query: String, vararg items: ChatItem, nicknames: Map<String, String> = emptyMap()) =
        searchChat(listOf("xqc" to items.toList()), ChatSearch.parse(query), nicknames).map { it.item.id }

    @Test
    fun findsMessagesWithEveryWordInAnyCase() {
        val a = message("1", "Good game everyone")
        val b = message("2", "what a GAME")
        assertEquals(listOf("2", "1"), ids("game", a, b))
        assertEquals(listOf("1"), ids("game good", a, b))
    }

    @Test
    fun anEmptySearchFindsNothing() {
        assertEquals(emptyList<String>(), ids("   ", message("1", "hello")))
        assertTrue(ChatSearch.parse(" from: ").isEmpty)
    }

    @Test
    fun leavesOutTheAppsOwnLines() {
        assertEquals(emptyList<String>(), ids("joined", message("1", "joined", kind = MessageKind.Notice)))
    }

    @Test
    fun fromMatchesLoginDisplayNameAndNickname() {
        val mila = message("1", "hi", login = "mila", displayName = "Mila")
        val baron = message("2", "hi", login = "bytebaron", displayName = "ByteBaron")
        assertEquals(listOf("1"), ids("from:Mila", mila, baron))
        assertEquals(listOf("2"), ids("from:@bytebaron", mila, baron))
        assertEquals(listOf("2"), ids("from:bert", mila, baron, nicknames = mapOf("bytebaron" to "Bert")))
        assertEquals(listOf("2", "1"), ids("from:mila,bytebaron", mila, baron))
    }

    @Test
    fun badgeNamesStandForTheirTwitchSets() {
        val mod = message("1", "hi", badges = listOf("lead_moderator"))
        val founder = message("2", "hi", badges = listOf("founder"))
        val vip = message("3", "hi", badges = listOf("vip"))
        val streamer = message("4", "hi", badges = listOf("broadcaster"))
        assertEquals(listOf("1"), ids("badge:mod", mod, founder, vip, streamer))
        assertEquals(listOf("2"), ids("badge:sub", mod, founder, vip, streamer))
        assertEquals(listOf("4", "3", "1"), ids("badge:broadcaster,mod,vip", mod, founder, vip, streamer))
        assertEquals(listOf("4"), ids("badge:streamer", mod, founder, vip, streamer))
    }

    @Test
    fun flagsAskForLinksMentionsRepliesAndFirstMessages() {
        val link = message("1", "look x.com")
        val mention = message("2", "hi", isMention = true)
        val reply = message("3", "yes", reply = ReplyInfo("0", "mila", "Mila", "no"))
        val first = message("4", "hello", isFirstMessage = true)
        val all = arrayOf(link, mention, reply, first)
        assertEquals(listOf("1"), ids("has:link", *all))
        assertEquals(listOf("2"), ids("is:mention", *all))
        assertEquals(listOf("3"), ids("IS:REPLY", *all))
        assertEquals(listOf("4"), ids("is:first-msg", *all))
        assertEquals(listOf("3", "2"), ids("is:mention,reply", *all))
    }

    @Test
    fun anExclamationMarkTurnsAFilterAround() {
        val mila = message("1", "gg", login = "mila")
        val bot = message("2", "gg", login = "nightbot")
        assertEquals(listOf("1"), ids("gg !from:nightbot", mila, bot))
        assertEquals(listOf("2", "1"), ids("!has:link", mila, bot))
    }

    @Test
    fun anUnknownFilterOrACommandIsAWord() {
        val time = message("1", "starts at 10:30")
        val command = message("2", "type !discord for the link")
        assertEquals(listOf("1"), ids("10:30", time, command))
        assertEquals(listOf("2"), ids("!discord", time, command))
        assertEquals(emptyList<String>(), ids("has:emote", time, command))
    }

    @Test
    fun keepsAMessageOnBothPagesOnlyOnce() {
        val item = message("1", "gg")
        val hits = searchChat(listOf("xqc" to listOf(item), "group:1" to listOf(item)), ChatSearch.parse("gg"), emptyMap())
        assertEquals(listOf("xqc"), hits.map { it.page })
    }

    @Test
    fun findsAWhisperAndASharedChatMessageOnce() {
        val whisperLine = WhisperLine("chatterdev", "ChatterDev", null, outgoing = false, partnerUserId = "1")
        val inXqc = message("w1", "gg", channel = "xqc", timestamp = 5).copy(whisper = whisperLine)
        val inMila = message("w1", "gg", channel = "mila", timestamp = 5).copy(whisper = whisperLine)
        val fromPartner = message("10", "gg", channel = "xqc").copy(sharedId = "s1", sourceRoomId = "room-mila")
        val writtenHere = message("11", "gg", channel = "mila").copy(sharedId = "s1")
        val hits = searchChat(listOf("xqc" to listOf(inXqc, fromPartner), "mila" to listOf(inMila, writtenHere)), ChatSearch.parse("gg"), emptyMap())
        assertEquals(listOf("11", "w1"), hits.map { it.item.id })
        assertEquals("mila", hits.first().page)
    }

    @Test
    fun aFilterWithoutAValueIsLeftOut() {
        assertTrue(ChatSearch.parse("from:@ badge:, !is:").isEmpty)
    }

    @Test
    fun searchesTheTextOfSubNotices() {
        val sub = message("1", "love the stream", kind = MessageKind.UserNotice).copy(systemText = "Mila subscribed for 12 months")
        assertEquals(listOf("1"), ids("12 months", sub))
        assertEquals(listOf("1"), ids("love", sub))
    }

    @Test
    fun chipsAndAPickedChatterNarrowWhatWasTyped() {
        val mod = message("1", "gg", login = "mila", badges = listOf("moderator"))
        val viewer = message("2", "gg", login = "bytebaron")
        val modLink = message("3", "gg x.com", login = "mila", badges = listOf("vip"))
        fun found(search: ChatSearch) = searchChat(listOf("xqc" to listOf(mod, viewer, modLink)), search, emptyMap()).map { it.item.id }
        val typed = ChatSearch.parse("gg")
        assertEquals(listOf("3", "1"), found(typed.narrowed(setOf(QuickFilter.Team), fromLogin = null)))
        assertEquals(listOf("3"), found(typed.narrowed(setOf(QuickFilter.Team, QuickFilter.Links), fromLogin = null)))
        assertEquals(listOf("2"), found(typed.narrowed(emptySet(), fromLogin = "ByteBaron")))
        val nicknamed = searchChat(listOf("xqc" to listOf(mod, viewer)), typed.narrowed(emptySet(), fromLogin = "mila"), mapOf("bytebaron" to "Mila"))
        assertEquals("not whoever has that name as a nickname", listOf("1"), nicknamed.map { it.item.id })
        assertFalse(ChatSearch.parse("").narrowed(setOf(QuickFilter.Mentions), fromLogin = null).isEmpty)
    }

    @Test
    fun aSearchNobodyWaitsForAnymoreEndsBeforeTheNextChat() {
        val lists = List(3) { "c$it" to listOf(message("$it", "gg")) }
        var chats = 0
        val ended = runCatching {
            searchChat(lists, ChatSearch.parse("gg"), emptyMap(), stillWanted = { if (++chats == 2) error("typed on") })
        }
        assertEquals("typed on", ended.exceptionOrNull()?.message)
        assertEquals(2, chats)
    }
}
