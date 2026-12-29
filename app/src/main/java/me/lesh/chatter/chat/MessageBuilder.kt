package me.lesh.chatter.chat

import me.lesh.chatter.badges.Badge
import me.lesh.chatter.badges.NamePaint
import me.lesh.chatter.emotes.Cheermote
import me.lesh.chatter.emotes.Emote
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.emotes.twitchEmoteUrl
import me.lesh.chatter.irc.IrcMessage
import java.util.UUID

/** Where the builder gets emotes. Implemented by the repositories, faked in tests. */
interface EmoteSource {
    fun lookup(channelId: String?, word: String): Emote?
    /** Twitch emotes the user may use: their emote sets plus the channel's follower emotes. */
    fun lookupOwnTwitch(channelId: String?, word: String): Emote?

    /**
     * False while a provider still owes emotes here; a message built now may change once they
     * arrive, so it stays rebuildable. See [MessageBody].
     */
    fun complete(channelId: String?): Boolean = true

    /** Changes to the tables this channel reads; null for sources without version tracking. */
    fun revision(channelId: String?): Long? = null
}

/** Where the builder finds cheermotes, by channel and prefix ("Cheer" of "Cheer100"). */
fun interface CheerSource {
    fun lookup(channelId: String?, prefix: String): Cheermote?

    companion object {
        val NONE = CheerSource { _, _ -> null }
    }
}

/** User settings that affect how emotes are recognized in new messages. */
data class EmoteOptions(
    val enabled: Boolean = true,
    val zeroWidth: Boolean = true,
    val showUnlisted: Boolean = false,
    /** Emotes from other providers stay plain text. */
    val providers: Set<EmoteProvider> = EmoteProvider.entries.toSet(),
    /** The global emotes of these providers stay plain text; their channel emotes do not. */
    val globalsOff: Set<EmoteProvider> = emptySet(),
    /** FFZ's effect emotes change the emote before them; off, they show as emotes of their own. */
    val ffzEffects: Boolean = true,
)

fun interface BadgeSource {
    /**
     * [userId] from the `user-id` tag: other clients' badges belong to the user, not to the tag.
     */
    fun resolve(channelId: String?, badgesTag: String?, userId: String?): List<Badge>

    /** The 7TV paint [userId] wears, if any. */
    fun paint(userId: String?): NamePaint? = null

    /** False while badges for [channelId] are still on their way; see [EmoteSource.complete]. */
    fun complete(channelId: String?): Boolean = true

    /** Changes to the tables this channel reads; null for sources without version tracking. */
    fun revision(channelId: String?): Long? = null
}

/** Turns IRC messages into [ChatItem]s, once per message. */
class MessageBuilder(
    private val emotes: EmoteSource,
    private val badges: BadgeSource,
    private val chatters: ChatterRegistry = ChatterRegistry(),
    private val cheers: CheerSource = CheerSource.NONE,
    private val options: () -> EmoteOptions = { EmoteOptions() },
) {
    fun build(
        msg: IrcMessage,
        selfLogin: String,
        channelId: String?,
        mentions: MentionMatcher,
        historical: Boolean = false,
    ): ChatItem? {
        val channel = msg.channel ?: return null
        return when (msg.command) {
            "PRIVMSG" -> buildPrivmsg(msg, channel, selfLogin, channelId, mentions, historical)
            "USERNOTICE" -> buildUserNotice(msg, channel, selfLogin, channelId, mentions, historical)
            "NOTICE" -> msg.trailing?.let {
                ChatItem(
                    id = UUID.randomUUID().toString(),
                    channel = channel,
                    kind = MessageKind.Notice,
                    timestamp = System.currentTimeMillis(),
                    systemText = it,
                    text = it,
                    historical = historical,
                )
            }
            else -> null
        }
    }

    /** Local echo of a message the user sent; Twitch does not send it back. */
    fun buildOwn(
        channel: String,
        text: String,
        userState: Map<String, String>,
        selfLogin: String,
        /** From the account: a channel's USERSTATE has no `user-id`, so other clients' badges need this. */
        selfUserId: String?,
        channelId: String?,
        reply: ReplyInfo?,
        /** The segments of the answered message, already built; null builds them from [reply]. */
        quote: List<Segment>? = null,
        /** On Twitch's clock, like every other message; see [IncomingMessages.ownTimestamp]. */
        timestamp: Long = System.currentTimeMillis(),
        /** Until Twitch's answer brings the real one; starts with [OWN_ID_PREFIX]. */
        id: String = OWN_ID_PREFIX + UUID.randomUUID(),
    ): ChatItem {
        val isAction = isAction(text)
        val body = if (isAction) actionText(text) else text
        return ChatItem(
            id = id,
            channel = channel,
            kind = if (isAction) MessageKind.Action else MessageKind.Chat,
            timestamp = timestamp,
            login = selfLogin,
            displayName = userState["display-name"]?.ifEmpty { null } ?: selfLogin,
            color = parseColor(userState["color"]),
            body = MessageBody.from(
                DeferredBody(
                    channel, body, emotesTag = null, badgesTag = userState["badges"],
                    userId = selfUserId ?: userState["user-id"], channelId = channelId, ownMessage = true,
                    builtQuote = quote, reply = reply,
                ),
            ),
            text = body,
            badgesTag = userState["badges"],
            isOwn = true,
            reply = reply,
        )
    }

    /**
     * A message fetched from Helix instead of read from IRC, such as a pin no longer in the chat.
     * [emotesTag] and [badgesTag] are in the form of the IRC tags. Helix sends neither badges nor a
     * color; without [color] the one the sender last wrote with here is used.
     */
    fun buildFetched(
        channel: String,
        channelId: String?,
        id: String,
        login: String,
        displayName: String,
        userId: String?,
        text: String,
        emotesTag: String?,
        timestamp: Long,
        badgesTag: String? = null,
        color: Int? = null,
    ): ChatItem = ChatItem(
        id = id,
        channel = channel,
        kind = MessageKind.Chat,
        timestamp = timestamp,
        login = login,
        displayName = displayName,
        color = color ?: chatters.find(channel, login)?.color,
        body = MessageBody.from(
            DeferredBody(channel, text, emotesTag = emotesTag, badgesTag = badgesTag, userId = userId, channelId = channelId, ownMessage = false),
        ),
        text = text,
        userId = userId,
    )

    /**
     * A whisper shown in [channel]'s chat, drawn with that channel's emotes. Without [emotesTag], as
     * for a sent whisper or one EventSub brought, a Twitch emote only shows when the user has it too;
     * see [guessesTwitchEmotes]. [id] is also the shared id: every open channel gets a copy, and a
     * combined chat shows one.
     */
    fun buildWhisper(
        channel: String,
        channelId: String?,
        id: String,
        login: String,
        displayName: String,
        userId: String?,
        color: Int?,
        text: String,
        emotesTag: String?,
        timestamp: Long,
        whisper: WhisperLine,
        historical: Boolean = false,
    ): ChatItem = ChatItem(
        id = id,
        channel = channel,
        kind = MessageKind.Chat,
        timestamp = timestamp,
        login = login,
        displayName = displayName,
        color = color,
        body = MessageBody.from(
            DeferredBody(
                channel,
                text,
                emotesTag = emotesTag,
                badgesTag = null,
                userId = userId,
                channelId = channelId,
                ownMessage = guessesTwitchEmotes(emotesTag, whisper.outgoing),
            ),
        ),
        text = text,
        isOwn = whisper.outgoing,
        historical = historical,
        sharedId = id,
        whisper = whisper,
    )

    /**
     * A whisper's text in its conversation. It belongs to no channel, so of 7TV, BTTV and FFZ only
     * the global emotes show; Twitch's come from [emotesTag], as in [buildWhisper].
     */
    fun whisperSegments(text: String, emotesTag: String?, outgoing: Boolean): List<Segment> =
        segments(channel = "", text, twitchEmotes(text, emotesTag), channelId = null, ownMessage = guessesTwitchEmotes(emotesTag, outgoing))

    /**
     * Whether a whisper's words are looked up among the Twitch emotes the user has: always for the
     * user's own, and for one that came without positions, where an emote the user has is the
     * sender's too more often than not.
     */
    private fun guessesTwitchEmotes(emotesTag: String?, outgoing: Boolean) = outgoing || emotesTag == null

    /**
     * The drawing part of a message, built on first use. Keeps only the tag values it needs instead
     * of the whole [IrcMessage].
     *
     * [strippedPrefix] is the "@parent " of a reply: Twitch's emote positions count from the
     * untrimmed text, so they are shifted after parsing.
     */
    private inner class DeferredBody(
        private val channel: String,
        private val rawBody: String,
        private val emotesTag: String?,
        private val badgesTag: String?,
        private val gifsTag: String? = null,
        private val userId: String?,
        private val channelId: String?,
        private val ownMessage: Boolean,
        private val strippedPrefix: Int = 0,
        /** Where the badges were earned: a Shared Chat partner's message shows that channel's. */
        private val badgeChannelId: String? = channelId,
        /** The answered message, already built for the user's own reply. */
        private val builtQuote: List<Segment>? = null,
        /** The answered message of a reply that arrived, built from its text. */
        private val reply: ReplyInfo? = null,
        /** Only a message that carries bits turns "Cheer100" into a cheermote. */
        private val cheered: Boolean = false,
    ) : MessageBody.Source {
        private var emoteRevision: Long? = null
        private var badgeRevision: Long? = null

        override fun segments(): List<Segment> {
            // A provider can finish on another thread while these parts are being built.
            emoteRevision = emotes.revision(channelId)
            badgeRevision = badges.revision(badgeChannelId)
            val text = if (strippedPrefix == 0) rawBody else rawBody.substring(strippedPrefix)
            var ranges = twitchEmotes(rawBody, emotesTag)
            var gifs = twitchGifs(rawBody, gifsTag)
            if (strippedPrefix > 0) {
                ranges = ranges.mapNotNull { r ->
                    if (r.start < strippedPrefix) null
                    else r.copy(start = r.start - strippedPrefix, end = r.end - strippedPrefix)
                }
                gifs = gifs.mapNotNull { g ->
                    if (g.start < strippedPrefix) null
                    else g.copy(start = g.start - strippedPrefix, end = g.end - strippedPrefix)
                }
            }
            return segments(channel, text, ranges, channelId, ownMessage, cheered, gifs)
        }

        override fun badges() = this@MessageBuilder.badges.resolve(badgeChannelId, badgesTag, userId)

        override fun paint() = this@MessageBuilder.badges.paint(userId)

        override fun quote() = builtQuote ?: reply?.let { quoteSegments(channel, it.parentBody, channelId) }.orEmpty()

        override fun affectedBy(channelIds: Set<String>) = channelId in channelIds || badgeChannelId in channelIds

        override fun hasChanges() = emoteRevision == null || badgeRevision == null ||
            emoteRevision != emotes.revision(channelId) || badgeRevision != badges.revision(badgeChannelId)

        // A list still on its way would change the message once it arrives.
        override fun worthKeeping(): Boolean = !emotes.complete(channelId) || !badges.complete(badgeChannelId) ||
            (emoteRevision != null && emoteRevision != emotes.revision(channelId)) ||
            (badgeRevision != null && badgeRevision != badges.revision(badgeChannelId))
    }

    private fun buildPrivmsg(
        msg: IrcMessage,
        channel: String,
        selfLogin: String,
        channelId: String?,
        mentions: MentionMatcher,
        historical: Boolean,
    ): ChatItem {
        val login = msg.nick.orEmpty()
        val userId = userIdOf(msg)
        val trailing = msg.trailing.orEmpty()
        val isAction = isAction(trailing)
        val raw = if (isAction) actionText(trailing) else trailing
        val reply = replyInfo(msg, channel)

        // Twitch prefixes replies with "@<display name> ", not the login. A display name in other
        // letters (Japanese, Cyrillic) would never match the login, so the display name is tried
        // first; the login is the fallback when the tag is missing.
        val stripped = reply?.let { r ->
            listOf(r.parentDisplayName, r.parentLogin)
                .firstOrNull { it.isNotEmpty() && raw.startsWith("@$it ", ignoreCase = true) }
                ?.let { it.length + 2 }
        } ?: 0
        val body = if (stripped == 0) raw else raw.substring(stripped)

        val isOwn = login.equals(selfLogin, ignoreCase = true)
        val roomId = channelId ?: msg.tag("room-id")
        val partner = partnerRoom(msg, roomId)
        val badgesTag = badgesOf(msg, partner)
        val bits = msg.tagLong("bits")?.coerceAtMost(Int.MAX_VALUE.toLong())?.toInt() ?: 0
        return ChatItem(
            id = msg.tag("id") ?: UUID.randomUUID().toString(),
            channel = channel,
            kind = if (isAction) MessageKind.Action else MessageKind.Chat,
            timestamp = timestamp(msg, historical),
            login = login,
            displayName = msg.tag("display-name") ?: login,
            color = parseColor(msg.tag("color")),
            body = MessageBody.from(
                DeferredBody(
                    channel, raw, emotesTag = msg.tag("emotes"), badgesTag = badgesTag, gifsTag = msg.tag("gifs"),
                    userId = userId, channelId = roomId,
                    ownMessage = false, strippedPrefix = stripped, badgeChannelId = partner ?: roomId,
                    reply = reply, cheered = bits > 0,
                ),
            ),
            text = body,
            isMention = !isOwn && (mentions.matches(body) || reply?.parentLogin.equals(selfLogin, ignoreCase = true)),
            badgesTag = badgesTag,
            isFirstMessage = msg.tagIs("first-msg", "1"),
            isOwn = isOwn,
            reply = reply,
            historical = historical,
            sharedId = msg.tag("source-id"),
            sourceRoomId = partner,
            bits = bits,
            powerUp = when (msg.tag("msg-id")) {
                "gigantified-emote-message" -> PowerUp.GiantEmote
                "highlighted-message" -> PowerUp.Highlighted
                "animated-message" -> PowerUp.Effect
                else -> null
            },
            rewardId = msg.tag("custom-reward-id")?.ifEmpty { null },
            userId = userId.takeIf { login.isNotEmpty() },
        )
    }

    private fun buildUserNotice(
        msg: IrcMessage,
        channel: String,
        selfLogin: String,
        channelId: String?,
        mentions: MentionMatcher,
        historical: Boolean,
    ): ChatItem {
        val body = msg.trailing.orEmpty()
        val login = msg.tag("login")
        val isOwn = login.equals(selfLogin, ignoreCase = true)
        val userId = userIdOf(msg)
        val roomId = channelId ?: msg.tag("room-id")
        val partner = partnerRoom(msg, roomId)
        val badgesTag = badgesOf(msg, partner)
        return ChatItem(
            id = msg.tag("id") ?: UUID.randomUUID().toString(),
            channel = channel,
            kind = MessageKind.UserNotice,
            timestamp = timestamp(msg, historical),
            login = login,
            displayName = msg.tag("display-name") ?: login,
            color = parseColor(msg.tag("color")),
            // A notice without a message of its own (a plain sub, a raid) shows no badges.
            body = if (body.isEmpty()) MessageBody.EMPTY else MessageBody.from(
                DeferredBody(
                    channel,
                    body,
                    emotesTag = msg.tag("emotes"),
                    badgesTag = badgesTag,
                    userId = userId,
                    channelId = roomId,
                    ownMessage = false,
                    badgeChannelId = partner ?: roomId,
                ),
            ),
            systemText = systemText(msg, msg.tag("display-name") ?: login),
            text = body,
            isMention = body.isNotEmpty() && !isOwn && mentions.matches(body),
            isOwn = isOwn,
            badgesTag = badgesTag,
            historical = historical,
            sharedId = msg.tag("source-id"),
            sourceRoomId = partner,
            watchStreak = if (msg.tagIs("msg-id", "viewermilestone") && msg.tagIs("msg-param-category", "watch-streak")) {
                msg.tag("msg-param-value")?.toIntOrNull()?.takeIf { it > 0 }
            } else null,
            userId = userId,
        )
    }

    /** What Twitch says about the notice. Only a mod's anniversary comes without the [name] it is about. */
    private fun systemText(msg: IrcMessage, name: String?): String? {
        val text = msg.tag("system-msg")
        if (text == null || name == null || !msg.tagIs("msg-id", "modiversary")) return text
        return if (text.startsWith(name, ignoreCase = true)) text else "$name $text"
    }

    /**
     * The Shared Chat partner a message was written in, if not the channel it arrived in. During a
     * session the channel's own messages carry the tag too, naming the channel itself.
     */
    private fun partnerRoom(msg: IrcMessage, roomId: String?): String? =
        msg.tag("source-room-id")?.takeIf { it != (msg.tag("room-id") ?: roomId) }

    /** The sender's, in Shared Chat too: ids are the same in every channel. */
    private fun userIdOf(msg: IrcMessage): String? = msg.tag("user-id")?.ifEmpty { null }

    /**
     * The badges where the sender wrote. In Shared Chat `badges` refers to the channel the copy
     * arrived in, not where a sub or moderator badge was earned. A [partner]'s message without
     * `source-badges` is from somebody who wears none there.
     */
    private fun badgesOf(msg: IrcMessage, partner: String?): String? =
        msg.tag(if (partner == null) "badges" else "source-badges")

    internal data class EmoteRange(val start: Int, val end: Int, val id: String, val name: String)

    /**
     * Parses the `emotes` tag ("25:0-4,12-16/1902:6-10"). Twitch counts code points, Kotlin strings
     * UTF-16 units, so an emoji before an emote shifts the positions.
     */
    internal fun twitchEmotes(text: String, tag: String?): List<EmoteRange> {
        if (tag.isNullOrEmpty()) return emptyList()
        val result = ArrayList<EmoteRange>()
        val positions = CodePoints(text)

        for (entry in tag.split('/')) {
            val colon = entry.indexOf(':')
            if (colon <= 0) continue
            val id = entry.substring(0, colon)
            for (range in entry.substring(colon + 1).split(',')) {
                val dash = range.indexOf('-')
                if (dash <= 0) continue
                val startCp = range.substring(0, dash).toIntOrNull() ?: continue
                val endCp = range.substring(dash + 1).toIntOrNull() ?: continue
                val chars = positions.chars(startCp, endCp) ?: continue
                result += EmoteRange(chars.first, chars.last + 1, id, text.substring(chars.first, chars.last + 1))
            }
        }
        result.sortBy { it.start }
        return result
    }

    internal data class GifRange(val start: Int, val end: Int, val url: String)

    /** Parses the `gifs` tag into positions in [text], counted like [twitchEmotes]. */
    internal fun twitchGifs(text: String, tag: String?): List<GifRange> {
        val entries = TwitchGifs.parse(tag)
        if (entries.isEmpty()) return emptyList()
        val positions = CodePoints(text)
        return entries.mapNotNull { e ->
            positions.chars(e.startCp, e.endCp)?.let { GifRange(it.first, it.last + 1, e.url) }
        }.sortedBy { it.start }
    }

    /** Twitch counts positions in code points, Kotlin strings in UTF-16 units. */
    private class CodePoints(private val text: String) {
        private val hasSurrogates = text.any { it.isSurrogate() }
        private val count = if (hasSurrogates) text.codePointCount(0, text.length) else text.length

        /** The chars of code points [startCp] to [endCp], or null if they are not all in the text. */
        fun chars(startCp: Int, endCp: Int): IntRange? {
            if (startCp < 0 || endCp >= count || endCp < startCp) return null
            return index(startCp) until index(endCp + 1)
        }

        private fun index(cp: Int) = if (hasSurrogates) text.offsetByCodePoints(0, cp) else cp
    }

    internal fun segments(
        channel: String,
        text: String,
        twitchRanges: List<EmoteRange>,
        channelId: String?,
        ownMessage: Boolean,
        cheered: Boolean = false,
        gifs: List<GifRange> = emptyList(),
    ): List<Segment> {
        val opts = options()
        // With emotes off, every word stays text, Twitch emotes included.
        val twitch = if (opts.enabled && EmoteProvider.Twitch in opts.providers) twitchRanges else emptyList()
        val out = ArrayList<Segment>()
        val buf = StringBuilder()
        var nextTwitch = 0
        var nextGif = 0
        var i = 0
        val len = text.length

        fun flush() {
            if (buf.isNotEmpty()) {
                out += Segment.Text(buf.toString())
                buf.setLength(0)
            }
        }

        fun addEmote(emote: Emote) {
            val last = out.lastOrNull()
            if (emote.modifier != 0 && opts.ffzEffects && last is Segment.EmoteSeg && buf.isBlank()) {
                buf.setLength(0)
                out[out.lastIndex] = last.copy(modifiers = last.modifiers + emote)
            } else if (emote.zeroWidth && opts.zeroWidth && last is Segment.EmoteSeg && buf.isBlank()) {
                buf.setLength(0)
                out[out.lastIndex] = last.copy(overlays = last.overlays + emote)
            } else {
                flush()
                out += Segment.EmoteSeg(emote)
            }
        }

        while (i < len) {
            if (text[i] == ' ') {
                buf.append(' ')
                i++
                continue
            }
            // A GIF's title is plain text, so emotes and links inside it stay part of the title.
            while (nextGif < gifs.size && gifs[nextGif].start < i) nextGif++
            val gif = gifs.getOrNull(nextGif)
            if (gif != null && gif.start == i) {
                flush()
                out += Segment.Gif(text.substring(gif.start, gif.end), gif.url)
                i = gif.end
                nextGif++
                continue
            }
            while (nextTwitch < twitch.size && twitch[nextTwitch].start < i) nextTwitch++
            val range = twitch.getOrNull(nextTwitch)
            if (range != null && range.start == i) {
                addEmote(Emote(range.name, range.id, twitchEmoteUrl(range.id), EmoteProvider.Twitch))
                i = range.end
                nextTwitch++
                continue
            }

            var end = text.indexOf(' ', i)
            if (end == -1) end = len
            val word = text.substring(i, end)
            val cheer = if (cheered) cheer(channelId, word) else null
            if (cheer != null) {
                flush()
                out += cheer
                i = end
                continue
            }
            val emote = if (!opts.enabled) null else {
                ((if (ownMessage) emotes.lookupOwnTwitch(channelId, word) else null) ?: emotes.lookup(channelId, word))
                    ?.takeIf { it.provider in opts.providers }
                    ?.takeIf { it.isChannel || it.provider !in opts.globalsOff }
                    ?.takeIf { opts.showUnlisted || !it.unlisted }
            }
            val link = if (emote == null) linkIn(word) else null
            when {
                emote != null -> addEmote(emote)
                link != null -> {
                    buf.append(word, 0, link.first)
                    flush()
                    val address = word.substring(link)
                    out += Segment.Link(address, linkTarget(address))
                    buf.append(word, link.last + 1, word.length)
                }
                word.length > 1 && word[0] == '@' -> {
                    flush()
                    out += mention(channel, word)
                }
                else -> buf.append(word)
            }
            i = end
        }
        flush()
        return out
    }

    /**
     * [word] as a cheer, if it is a known prefix followed by an amount: "Cheer100", "4Head50". The
     * amount is the trailing digits, so a prefix may contain digits of its own.
     */
    private fun cheer(channelId: String?, word: String): Segment.Cheer? {
        val digits = word.takeLastWhile { it.isDigit() }
        if (digits.isEmpty() || digits.length == word.length || digits.length > 9) return null
        val amount = digits.toInt().takeIf { it > 0 } ?: return null
        val prefix = word.dropLast(digits.length)
        val tier = cheers.lookup(channelId, prefix)?.tierFor(amount) ?: return null
        fun image(url: String) = Emote(word, "cheer:$prefix:${tier.minBits}", url, EmoteProvider.Twitch)
        return Segment.Cheer(image(tier.darkUrl), image(tier.lightUrl), amount, tier.color)
    }

    /**
     * "@name" with the mentioned user's chat color, only while they chat in this channel. Trailing
     * punctuation ("@name," / "@name?") is ignored for the lookup. Only what cannot be a login is
     * looked up as a display name, which takes longer.
     */
    private fun mention(channel: String, word: String): Segment.Mention {
        val name = word.drop(1).trimEnd { !it.isLetterOrDigit() && it != '_' }
        if (name.isEmpty()) return Segment.Mention(word)
        val login = if (name.all { it.code < 0x80 }) name else chatters.loginShownAs(channel, name)
        val chatter = login?.let { chatters.find(channel, it) }
            ?: return Segment.Mention(word)
        return Segment.Mention(word, login = login, color = chatter.color)
    }

    /**
     * The answered message for the line above a reply. Twitch sends its text without emote
     * positions, so only emotes known by name are found. Internal for tests.
     */
    internal fun quoteSegments(channel: String, text: String, channelId: String?): List<Segment> =
        if (text.isEmpty()) emptyList() else segments(channel, text, emptyList(), channelId, ownMessage = false)

    private fun replyInfo(msg: IrcMessage, channel: String): ReplyInfo? {
        val id = msg.tag("reply-parent-msg-id") ?: return null
        val login = msg.tag("reply-parent-user-login").orEmpty()
        return ReplyInfo(
            parentId = id,
            parentLogin = login,
            parentDisplayName = msg.tag("reply-parent-display-name") ?: login,
            parentBody = msg.tag("reply-parent-msg-body").orEmpty(),
            threadId = msg.tag("reply-thread-parent-msg-id") ?: id,
            parentColor = login.takeIf { it.isNotEmpty() }?.let { chatters.find(channel, it)?.color },
        )
    }

    private fun timestamp(msg: IrcMessage, historical: Boolean): Long =
        (if (historical) msg.tagLong("rm-received-ts") else null)
            ?: msg.tagLong("tmi-sent-ts")
            ?: System.currentTimeMillis()

    companion object {
        /** What the temporary id of the user's own message starts with; see [buildOwn]. */
        const val OWN_ID_PREFIX = "local-"

        private val DOMAIN = Regex("^[\\w-]+(\\.[\\w-]+)*\\.[a-zA-Z]{2,24}(/\\S*)?$")

        /** What people put around an address or behind it without meaning it as part of it. */
        private const val BEFORE_LINK = "([{<\"'"
        private const val AFTER_LINK = ",.!?:;)]}>\"'"

        /**
         * Where [word] has a link, without the brackets and punctuation around it. A bracket opened in
         * the address closes there too: Wikipedia has pages like "Kappa_(folklore)".
         */
        private fun linkIn(word: String): IntRange? {
            if ('.' !in word && "://" !in word) return null
            val start = word.indexOfFirst { it !in BEFORE_LINK }
            var end = word.length
            while (end > start + 1 && word[end - 1] in AFTER_LINK) {
                if (word[end - 1] == ')' && word.count(start, end, '(') >= word.count(start, end, ')')) break
                end--
            }
            return if (start >= 0 && isLink(word.substring(start, end))) start until end else null
        }

        private fun String.count(from: Int, until: Int, char: Char): Int = (from until until).count { this[it] == char }

        private fun isLink(address: String): Boolean =
            address.startsWith("https://", ignoreCase = true) || address.startsWith("http://", ignoreCase = true) ||
                (address.contains('.') && DOMAIN.matches(address))

        /** Whether [text] has a link among its words, without building its segments. */
        fun hasLink(text: String): Boolean =
            // Most messages have neither, and so no link.
            ('.' in text || "://" in text) && text.splitToSequence(' ').any { linkIn(it) != null }

        /**
         * Where a link word leads: "example.com" gets "https://", and "Https://" becomes
         * "https://". Android matches a link's scheme to apps case-sensitively, so no app would
         * open "Https://…", and the post and image checks would not know the site.
         */
        fun linkTarget(word: String): String {
            val scheme = listOf("https", "http").firstOrNull { word.startsWith("$it://", ignoreCase = true) }
                ?: return "https://$word"
            return scheme + word.substring(scheme.length)
        }

        /** Whether [text] is a /me line: "\u0001ACTION waves\u0001". */
        fun isAction(text: String): Boolean =
            text.length >= 9 && text.startsWith("\u0001ACTION ") && text.endsWith("\u0001")

        /** "waves" of a /me line; see [isAction]. */
        fun actionText(text: String): String = text.substring(8, text.length - 1)

        /** "#1E90FF" as an opaque ARGB color, read in place for every message. */
        fun parseColor(hex: String?): Int? {
            if (hex == null || hex.length != 7 || hex[0] != '#') return null
            var rgb = 0
            for (i in 1..6) {
                val digit = Character.digit(hex[i], 16)
                if (digit < 0) return null
                rgb = rgb shl 4 or digit
            }
            return rgb or 0xFF000000.toInt()
        }
    }
}
