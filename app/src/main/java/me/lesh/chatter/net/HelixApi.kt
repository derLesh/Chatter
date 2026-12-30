package me.lesh.chatter.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.debug.LogNote
import me.lesh.chatter.emotes.TwitchCheermoteApi
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException

/**
 * Helix answers nobody without a login, so a guest's request is never sent. A separate type so it
 * is not reported as Twitch being unreachable.
 */
class NotLoggedInException : IOException("Twitch's API needs a login")

/** Twitch emotes the user can type, as the emote repository needs them. */
interface TwitchEmoteApi {
    suspend fun userEmotes(userId: String): List<HelixEmote>
    suspend fun channelEmotes(channelId: String): List<HelixEmote>
    suspend fun isFollowing(userId: String, channelId: String): Boolean
    /** Names and avatars of the channels the emotes belong to. */
    suspend fun usersById(ids: List<String>): List<HelixUser>
}

/** Twitch badges, as the badge repository needs them. */
interface TwitchBadgeApi {
    suspend fun globalBadges(): List<HelixBadgeSet>
    suspend fun channelBadges(channelId: String): List<HelixBadgeSet>
}

/** Who is live, as the live alerts need it. */
interface LiveStreamsApi {
    suspend fun liveStreams(logins: List<String>): List<HelixStream>

    /** The live streams of the channels [userId] follows. */
    suspend fun followedStreams(userId: String): List<HelixStream>
}

/** Who a user follows, a few at a time, as the empty chat window needs it. The two lists need user:read:follows. */
interface FollowsApi {
    /** The followed channels that are live, the most watched first; at most 100. */
    suspend fun mostWatchedFollowed(userId: String, count: Int): List<HelixStream>

    /** The followed channels, the last one followed first; at most 100. */
    suspend fun lastFollowed(userId: String, count: Int): List<HelixFollowedChannel>

    suspend fun usersById(ids: List<String>): List<HelixUser>
}

/** EventSub subscriptions, as the EventSub socket needs them. */
interface EventSubApi {
    /** Subscribes [sessionId] and returns the subscription's id. */
    suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String): String

    suspend fun unsubscribe(subscriptionId: String)

    /** The id of the subscription [sessionId] already has for [type] and [condition], if Twitch lists one. */
    suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String): String?
}

/** Client for the parts of the Twitch Helix API the app uses. */
class HelixApi(
    private val http: OkHttpClient,
    /** Another token for the account of the one Twitch refused, null when there is none; see [asLoggedIn]. */
    private val renew: suspend (refused: String) -> String? = { null },
    /** A currently valid access token, refreshed if needed. */
    private val token: suspend () -> String?,
) : TwitchEmoteApi, TwitchBadgeApi, TwitchCheermoteApi, EventSubApi, LiveStreamsApi, FollowsApi {
    /**
     * The same API for something done as one account: once [stillLoggedIn] says no, its requests
     * throw [NotLoggedInException] instead of going out with the next account's token. Checked after
     * the token was read, so a switch in between is noticed.
     */
    fun onlyWhile(stillLoggedIn: () -> Boolean) = HelixApi(
        http,
        renew = { refused -> renew(refused).also { if (!stillLoggedIn()) throw NotLoggedInException() } },
    ) { token().takeIf { stillLoggedIn() } }

    /**
     * Runs [request] with the headers of the login. When Twitch refuses the token, which can be over
     * before the phone's clock says so, it runs once more with another one. Twitch did nothing with a
     * request it refused that way, so nothing is sent twice.
     */
    private suspend inline fun <T> asLoggedIn(request: (headers: Map<String, String>) -> T): T {
        val token = token() ?: throw NotLoggedInException()
        return try {
            request(headers(token))
        } catch (e: HttpException) {
            if (!e.refusesToken) throw e
            request(headers(renew(token) ?: throw e))
        }
    }

    private fun headers(token: String) = mapOf(
        "Client-Id" to BuildConfig.TWITCH_CLIENT_ID,
        "Authorization" to "Bearer $token",
    )

    private suspend inline fun <reified T> get(url: String, note: LogNote? = null): T = asLoggedIn { http.getJson(url, it, note) }

    private suspend fun send(
        method: String,
        url: String,
        json: String? = null,
        note: LogNote? = null,
        repeatable: Boolean = method != "POST",
        departure: Departure = Departure(),
    ): String = asLoggedIn { http.send(method, url, it, json, note, repeatable, departure) }

    private fun url(path: String, vararg params: Pair<String, String?>): String =
        "https://api.twitch.tv/helix/$path".toHttpUrl().newBuilder().apply {
            params.forEach { (k, v) -> if (v != null) addQueryParameter(k, v) }
        }.build().toString()

    /** Every page of a list Twitch hands out in pages, following its cursor. */
    private suspend inline fun <reified T> allPages(path: String, vararg params: Pair<String, String?>): List<T> {
        val all = ArrayList<T>()
        var cursor: String? = null
        var number = 1
        do {
            val note = if (number > 1) LogNote("page $number") else null
            val page = get<HelixPagedList<T>>(url(path, *params, "after" to cursor), note)
            number++
            all += page.data
            cursor = page.pagination?.cursor
        } while (!cursor.isNullOrEmpty())
        return all
    }

    suspend fun validate(accessToken: String): ValidateResponse =
        http.getJson("https://id.twitch.tv/oauth2/validate", mapOf("Authorization" to "OAuth $accessToken"))

    /** The user [accessToken] belongs to, asked with that token rather than the logged-in one. */
    suspend fun userOf(accessToken: String): HelixUser? = http.getJson<HelixList<HelixUser>>(
        "https://api.twitch.tv/helix/users",
        headers(accessToken),
    ).data.firstOrNull()

    /** Without those of [logins] that cannot be one: Twitch refuses the whole request for a name like "다니엘". */
    suspend fun users(logins: List<String>): List<HelixUser> = logins.filter(LOGIN::matches).chunked(100).flatMap { batch ->
        val u = "https://api.twitch.tv/helix/users".toHttpUrl().newBuilder()
            .apply { batch.forEach { addQueryParameter("login", it) } }.build().toString()
        get<HelixList<HelixUser>>(u).data
    }

    /** Like [users], for channels only known by id, e.g. Shared Chat partners. */
    override suspend fun usersById(ids: List<String>): List<HelixUser> = ids.chunked(100).flatMap { batch ->
        val u = "https://api.twitch.tv/helix/users".toHttpUrl().newBuilder()
            .apply { batch.forEach { addQueryParameter("id", it) } }.build().toString()
        get<HelixList<HelixUser>>(u).data
    }

    /** The Shared Chat session of [broadcasterId], or null if it is not sharing its chat. */
    suspend fun sharedChatSession(broadcasterId: String): HelixSharedChatSession? =
        get<HelixList<HelixSharedChatSession>>(url("shared_chat/session", "broadcaster_id" to broadcasterId))
            .data.firstOrNull()

    override suspend fun liveStreams(logins: List<String>): List<HelixStream> = logins.chunked(100).flatMap { batch ->
        val u = "https://api.twitch.tv/helix/streams".toHttpUrl().newBuilder()
            .addQueryParameter("first", "100")
            .apply { batch.forEach { addQueryParameter("user_login", it) } }.build().toString()
        get<HelixList<HelixStream>>(u).data
    }

    /** Paginated; needs user:read:follows. */
    override suspend fun followedStreams(userId: String): List<HelixStream> =
        allPages("streams/followed", "user_id" to userId, "first" to "100")

    /** Every channel [userId] follows. Paginated; needs user:read:follows. */
    suspend fun followedChannels(userId: String): List<HelixFollowedChannel> =
        allPages("channels/followed", "user_id" to userId, "first" to "100")

    override suspend fun mostWatchedFollowed(userId: String, count: Int): List<HelixStream> =
        get<HelixList<HelixStream>>(url("streams/followed", "user_id" to userId, "first" to "$count")).data

    override suspend fun lastFollowed(userId: String, count: Int): List<HelixFollowedChannel> =
        get<HelixList<HelixFollowedChannel>>(url("channels/followed", "user_id" to userId, "first" to "$count")).data

    suspend fun searchChannels(query: String): List<HelixChannelSearch> =
        get<HelixList<HelixChannelSearch>>(url("search/channels", "query" to query, "first" to "10")).data

    /** Up to [first] categories whose name, or another name of theirs, starts with [query]; in no useful order. */
    suspend fun searchCategories(query: String, first: Int): List<HelixCategory> =
        get<HelixList<HelixCategory>>(url("search/categories", "query" to query, "first" to first.toString())).data

    /** The title and category [broadcasterId] set, live or not; null if there is no such channel. */
    suspend fun channelInfo(broadcasterId: String): HelixChannelInfo? =
        get<HelixList<HelixChannelInfo>>(url("channels", "broadcaster_id" to broadcasterId)).data.firstOrNull()

    /** The category [id], with its cover; null if Twitch has none by that id. */
    suspend fun category(id: String): HelixCategory? =
        get<HelixList<HelixCategory>>(url("games", "id" to id)).data.firstOrNull()

    /**
     * Sets the title, category, tags and language of the user's own channel; Twitch refuses
     * everybody else, mods too. Null leaves a field as it is; a [categoryId] of "0" takes the
     * category away, and [tags] replace all tags. Needs channel:manage:broadcast.
     */
    suspend fun updateChannel(
        broadcasterId: String,
        title: String?,
        categoryId: String?,
        tags: List<String>? = null,
        language: String? = null,
    ) {
        send("PATCH", url("channels", "broadcaster_id" to broadcasterId), channelUpdate(title, categoryId, tags, language).toString())
    }

    override suspend fun globalBadges(): List<HelixBadgeSet> =
        get<HelixList<HelixBadgeSet>>(url("chat/badges/global")).data

    override suspend fun channelBadges(channelId: String): List<HelixBadgeSet> =
        get<HelixList<HelixBadgeSet>>(url("chat/badges", "broadcaster_id" to channelId)).data

    override suspend fun cheermotes(channelId: String): List<HelixCheermote> =
        get<HelixList<HelixCheermote>>(url("bits/cheermotes", "broadcaster_id" to channelId)).data

    /** Every emote the user may use anywhere (subs, follower, globals, ...). Paginated. */
    override suspend fun userEmotes(userId: String): List<HelixEmote> =
        allPages("chat/emotes/user", "user_id" to userId)

    suspend fun globalEmotes(): List<HelixEmote> =
        get<HelixList<HelixEmote>>(url("chat/emotes/global")).data

    /** All Twitch emotes of a channel (sub tiers, bits, follower). */
    override suspend fun channelEmotes(channelId: String): List<HelixEmote> =
        get<HelixList<HelixEmote>>(url("chat/emotes", "broadcaster_id" to channelId)).data

    /**
     * Who is in a channel's chat. Twitch only answers where the user is moderator or broadcaster;
     * stops after [limit], since big channels have far more chatters than are worth keeping.
     */
    suspend fun chatters(channelId: String, moderatorId: String, limit: Int = 1000): HelixChatters {
        val all = ArrayList<HelixChatter>()
        var cursor: String? = null
        var total = 0
        do {
            val page = get<HelixChatterPage>(
                url(
                    "chat/chatters",
                    "broadcaster_id" to channelId,
                    "moderator_id" to moderatorId,
                    "first" to "1000",
                    "after" to cursor,
                ),
            )
            all += page.data
            total = page.total
            cursor = page.pagination?.cursor
        } while (!cursor.isNullOrEmpty() && all.size < limit)
        return HelixChatters(all, maxOf(total, all.size))
    }

    /** The users the logged-in user blocked on Twitch. Paginated. */
    suspend fun blockedUsers(userId: String): List<HelixBlockedUser> =
        allPages("users/blocks", "broadcaster_id" to userId, "first" to "100")

    suspend fun setBlocked(targetUserId: String, blocked: Boolean) {
        send(
            if (blocked) "PUT" else "DELETE",
            url("users/blocks", "target_user_id" to targetUserId),
        )
    }

    /** How many channels [userId] follows; Twitch sends the total with the first page. */
    suspend fun followedCount(userId: String): Int =
        get<HelixTotal>(url("channels/followed", "user_id" to userId, "first" to "1")).total

    /**
     * How many follow [broadcasterId]. Without being its mod Twitch sends only the total, which is
     * all this asks for.
     */
    suspend fun followerCount(broadcasterId: String): Long =
        get<HelixTotal>(url("channels/followers", "broadcaster_id" to broadcasterId, "first" to "1")).total.toLong()

    /** The clip with the slug [id], or null if it is deleted. */
    suspend fun clip(id: String): HelixClip? =
        get<HelixList<HelixClip>>(url("clips", "id" to id)).data.firstOrNull()

    /** The past broadcast, highlight or upload [id], or null if it is deleted or private. */
    suspend fun video(id: String): HelixVideo? =
        get<HelixList<HelixVideo>>(url("videos", "id" to id)).data.firstOrNull()

    override suspend fun isFollowing(userId: String, channelId: String): Boolean =
        get<HelixList<JsonObject>>(url("channels/followed", "user_id" to userId, "broadcaster_id" to channelId))
            .data.isNotEmpty()

    // ---- Moderation (Twitch removed the IRC slash commands)
    // ----------------------------------------

    /** [durationSeconds] null = permanent ban. */
    suspend fun ban(channelId: String, modId: String, userId: String, durationSeconds: Int?, reason: String?) {
        val body = buildJsonObject {
            putJsonObject("data") {
                put("user_id", userId)
                durationSeconds?.let { put("duration", it) }
                if (!reason.isNullOrBlank()) put("reason", reason)
            }
        }
        send("POST", url("moderation/bans", "broadcaster_id" to channelId, "moderator_id" to modId), body.toString())
    }

    suspend fun unban(channelId: String, modId: String, userId: String) {
        send("DELETE", url("moderation/bans", "broadcaster_id" to channelId, "moderator_id" to modId, "user_id" to userId))
    }

    /** [userId] can write again once they confirm the warning. Twitch wants a [reason], up to 500 characters. */
    suspend fun warn(channelId: String, modId: String, userId: String, reason: String) {
        val body = buildJsonObject {
            putJsonObject("data") {
                put("user_id", userId)
                put("reason", reason)
            }
        }
        send("POST", url("moderation/warnings", "broadcaster_id" to channelId, "moderator_id" to modId), body.toString())
    }

    /** The unban requests of a channel no mod answered yet, oldest first as Twitch lists them. */
    suspend fun pendingUnbanRequests(channelId: String, modId: String): List<HelixUnbanRequest> =
        allPages("moderation/unban_requests", "broadcaster_id" to channelId, "moderator_id" to modId, "status" to "pending", "first" to "100")

    /**
     * Approves or denies an unban request; [answer] is shown to the chatter. Twitch also reports success
     * when it couldn't unban them and leaves the request open. That fails here.
     */
    suspend fun resolveUnbanRequest(channelId: String, modId: String, requestId: String, approve: Boolean, answer: String?) {
        val resolved = send(
            "PATCH",
            url(
                "moderation/unban_requests",
                "broadcaster_id" to channelId,
                "moderator_id" to modId,
                "unban_request_id" to requestId,
                "status" to if (approve) "approved" else "denied",
                "resolution_text" to answer?.takeIf { it.isNotBlank() },
            ),
        )
        if (approve && leftPending(resolved)) throw IOException("Twitch left the approved request pending")
    }

    /** An answer that can't be read counts as resolved: Twitch reported success. */
    private fun leftPending(answer: String): Boolean = try {
        AppJson.decodeFromString<HelixList<HelixResolvedUnban>>(answer).data.firstOrNull()?.status == "pending"
    } catch (_: SerializationException) {
        false
    }

    /** When and why [userIds] were banned. Twitch answers the broadcaster only, not the mods. */
    suspend fun bans(broadcasterId: String, userIds: List<String>): List<HelixBan> = userIds.chunked(100).flatMap { batch ->
        get<HelixList<HelixBan>>(
            url("moderation/banned", "broadcaster_id" to broadcasterId, *batch.map { "user_id" to it }.toTypedArray()),
        ).data
    }

    /** Shield Mode applies the stricter settings the broadcaster chose for an attack, or Twitch's own. */
    suspend fun setShieldMode(channelId: String, modId: String, on: Boolean) {
        val body = buildJsonObject { put("is_active", on) }
        send("PUT", url("moderation/shield_mode", "broadcaster_id" to channelId, "moderator_id" to modId), body.toString())
    }

    /** Flags [userId]'s messages for the mods or, [restricted], shows them to the mods alone. */
    suspend fun markSuspicious(channelId: String, modId: String, userId: String, restricted: Boolean) {
        val body = buildJsonObject {
            put("user_id", userId)
            put("status", if (restricted) "RESTRICTED" else "ACTIVE_MONITORING")
        }
        send("POST", url("moderation/suspicious_users", "broadcaster_id" to channelId, "moderator_id" to modId), body.toString())
    }

    /** Takes either mark of [markSuspicious] away: Twitch keeps one per chatter. */
    suspend fun unmarkSuspicious(channelId: String, modId: String, userId: String) {
        send(
            "DELETE",
            url("moderation/suspicious_users", "broadcaster_id" to channelId, "moderator_id" to modId, "user_id" to userId),
        )
    }

    /** Deletes one message, or clears the whole chat when [messageId] is null. */
    suspend fun deleteMessages(channelId: String, modId: String, messageId: String?) {
        send("DELETE", url("moderation/chat", "broadcaster_id" to channelId, "moderator_id" to modId, "message_id" to messageId))
    }

    /** The channel point rewards of the user's own channel. Twitch answers no one else. */
    suspend fun customRewards(broadcasterId: String): List<HelixReward> =
        get<HelixList<HelixReward>>(url("channel_points/custom_rewards", "broadcaster_id" to broadcasterId)).data

    /** The message pinned in a chat, or null. Twitch only answers the broadcaster and moderators. */
    suspend fun pinnedMessage(channelId: String, modId: String): HelixPinnedMessage? =
        get<HelixList<HelixPinnedMessage>>(url("chat/pins", "broadcaster_id" to channelId, "moderator_id" to modId))
            .data.firstOrNull()

    /** [durationSeconds] from 30 to 1800; null keeps it pinned until the stream ends. */
    suspend fun pinMessage(channelId: String, modId: String, messageId: String, durationSeconds: Int?) {
        send(
            "PUT",
            url(
                "chat/pins",
                "broadcaster_id" to channelId,
                "moderator_id" to modId,
                "message_id" to messageId,
                "duration_seconds" to durationSeconds?.toString(),
            ),
        )
    }

    suspend fun unpinMessage(channelId: String, modId: String, messageId: String) {
        send("DELETE", url("chat/pins", "broadcaster_id" to channelId, "moderator_id" to modId, "message_id" to messageId))
    }

    /**
     * How many seconds Twitch holds back messages from everyone but mods in a chat; 0 when off.
     * Twitch only tells it when asked as one of the chat's mods.
     */
    suspend fun nonModChatDelay(channelId: String, modId: String): Int =
        get<HelixList<HelixChatSettings>>(url("chat/settings", "broadcaster_id" to channelId, "moderator_id" to modId))
            .data.firstOrNull()?.nonModDelaySeconds ?: 0

    suspend fun updateChatSettings(channelId: String, modId: String, settings: JsonObject) {
        send("PATCH", url("chat/settings", "broadcaster_id" to channelId, "moderator_id" to modId), settings.toString())
    }

    suspend fun setModerator(channelId: String, userId: String, add: Boolean) {
        send(if (add) "POST" else "DELETE", url("moderation/moderators", "broadcaster_id" to channelId, "user_id" to userId))
    }

    suspend fun setVip(channelId: String, userId: String, add: Boolean) {
        send(if (add) "POST" else "DELETE", url("channels/vips", "broadcaster_id" to channelId, "user_id" to userId))
    }

    /** [color] is "blue", "green", "orange" or "purple"; null takes the channel's own. */
    suspend fun announce(channelId: String, modId: String, message: String, color: String? = null) {
        val body = buildJsonObject {
            put("message", message)
            color?.let { put("color", it) }
        }
        send("POST", url("chat/announcements", "broadcaster_id" to channelId, "moderator_id" to modId), body.toString())
    }

    suspend fun shoutout(channelId: String, modId: String, targetId: String) {
        send("POST", url("chat/shoutouts", "from_broadcaster_id" to channelId, "to_broadcaster_id" to targetId, "moderator_id" to modId))
    }

    suspend fun startRaid(channelId: String, targetId: String) {
        send("POST", url("raids", "from_broadcaster_id" to channelId, "to_broadcaster_id" to targetId))
    }

    suspend fun cancelRaid(channelId: String) {
        send("DELETE", url("raids", "broadcaster_id" to channelId))
    }

    /** The mods of the user's own channel; Twitch lists no other channel's. Paginated. */
    suspend fun moderators(broadcasterId: String): List<HelixRoleHolder> =
        allPages("moderation/moderators", "broadcaster_id" to broadcasterId, "first" to "100")

    /** The channels [userId] moderates, without their own. Paginated; needs user:read:moderated_channels. */
    suspend fun moderatedChannels(userId: String): List<HelixModeratedChannel> =
        allPages("moderation/channels", "user_id" to userId, "first" to "100")

    /** The VIPs of the user's own channel; Twitch lists no other channel's. Paginated. */
    suspend fun vips(broadcasterId: String): List<HelixRoleHolder> =
        allPages("channels/vips", "broadcaster_id" to broadcasterId, "first" to "100")

    /**
     * Runs an ad break of about [seconds] in the user's own channel, while it is live. Twitch refuses
     * everybody else, its editors and mods too.
     */
    suspend fun startCommercial(broadcasterId: String, seconds: Int): HelixCommercial? {
        val body = buildJsonObject {
            put("broadcaster_id", broadcasterId)
            put("length", seconds)
        }
        val answer = send("POST", url("channels/commercial"), body.toString())
        return AppJson.decodeFromString<HelixList<HelixCommercial>>(answer).data.firstOrNull()
    }

    /**
     * Starts a clip of the live stream of [broadcasterId]. Twitch makes it in the background, which
     * takes a few seconds, and may still fail.
     */
    suspend fun createClip(broadcasterId: String): HelixNewClip? {
        val answer = send("POST", url("clips", "broadcaster_id" to broadcasterId))
        return AppJson.decodeFromString<HelixList<HelixNewClip>>(answer).data.firstOrNull()
    }

    /**
     * Marks this moment of the live stream of [broadcasterId], to find it for a highlight later: the
     * user's own channel, or one they are an editor of. [description] takes up to 140 characters.
     */
    suspend fun createMarker(broadcasterId: String, description: String?): HelixMarker? {
        val body = buildJsonObject {
            put("user_id", broadcasterId)
            description?.let { put("description", it) }
        }
        val answer = send("POST", url("streams/markers"), body.toString())
        return AppJson.decodeFromString<HelixList<HelixMarker>>(answer).data.firstOrNull()
    }

    /**
     * Whispers can only be sent through Helix, and only by accounts with a verified phone number; a
     * 403 usually means that.
     */
    suspend fun sendWhisper(fromUserId: String, toUserId: String, message: String, departure: Departure = Departure()) {
        val body = buildJsonObject { put("message", message) }
        val url = url("whispers", "from_user_id" to fromUserId, "to_user_id" to toUserId)
        send("POST", url, body.toString(), departure = departure)
    }

    /** [color] is a named Twitch color (e.g. "blue_violet") or "#RRGGBB" (Turbo/Prime only). */
    suspend fun setChatColor(userId: String, color: String) {
        send("PUT", url("chat/color", "user_id" to userId, "color" to color))
    }

    /** Lets a message AutoMod held into the chat, or throws it away. */
    suspend fun resolveHeldMessage(modId: String, messageId: String, allow: Boolean) {
        val body = buildJsonObject {
            put("user_id", modId)
            put("msg_id", messageId)
            put("action", if (allow) "ALLOW" else "DENY")
        }
        send("POST", url("moderation/automod/message"), body.toString())
    }

    override suspend fun subscribe(type: String, version: String, condition: Map<String, String>, sessionId: String): String {
        val body = buildJsonObject {
            put("type", type)
            put("version", version)
            putJsonObject("condition") { condition.forEach { (k, v) -> put(k, v) } }
            putJsonObject("transport") {
                put("method", "websocket")
                put("session_id", sessionId)
            }
        }
        val note = LogNote(type, channelId = condition["broadcaster_user_id"])
        // Twitch refuses a second one with a 409, which counts as subscribed.
        val answer = send("POST", url("eventsub/subscriptions"), body.toString(), note, repeatable = true)
        return AppJson.decodeFromString<HelixList<HelixSubscription>>(answer).data.firstOrNull()?.id.orEmpty()
    }

    override suspend fun unsubscribe(subscriptionId: String) {
        send("DELETE", url("eventsub/subscriptions", "id" to subscriptionId))
    }

    override suspend fun findSubscription(type: String, condition: Map<String, String>, sessionId: String): String? =
        // Twitch takes one filter per request and refuses type and status together.
        allPages<HelixSubscription>("eventsub/subscriptions", "type" to type)
            .firstOrNull { it.status == "enabled" && it.transport.sessionId == sessionId && it.condition == condition }?.id

    companion object {
        private val LOGIN = Regex("[A-Za-z0-9_]{1,25}")

        /** The body of [updateChannel]: only what is not null, and empty [tags] as an empty list. */
        internal fun channelUpdate(title: String?, categoryId: String?, tags: List<String>?, language: String?): JsonObject =
            buildJsonObject {
                title?.let { put("title", it) }
                categoryId?.let { put("game_id", it) }
                tags?.let { put("tags", JsonArray(it.map(::JsonPrimitive))) }
                language?.let { put("broadcaster_language", it) }
            }
    }
}

@Serializable
data class HelixSubscription(
    val id: String = "",
    val status: String = "",
    val condition: Map<String, String> = emptyMap(),
    val transport: HelixTransport = HelixTransport(),
)

@Serializable
data class HelixTransport(@SerialName("session_id") val sessionId: String? = null)

@Serializable
data class ValidateResponse(
    val login: String,
    @SerialName("user_id") val userId: String,
    @SerialName("client_id") val clientId: String = "",
    val scopes: List<String> = emptyList(),
    @SerialName("expires_in") val expiresIn: Long = 0,
)

@Serializable
data class HelixList<T>(val data: List<T> = emptyList())

@Serializable
data class HelixPagedList<T>(val data: List<T> = emptyList(), val pagination: Pagination? = null)

/** A list whose length is all that matters; its entries are not parsed. */
@Serializable
data class HelixTotal(val total: Int = 0)

@Serializable
data class Pagination(val cursor: String? = null)

@Serializable
data class HelixUser(
    val id: String,
    val login: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("profile_image_url") val profileImageUrl: String = "",
    @SerialName("created_at") val createdAt: String = "",
    val description: String = "",
    /** "partner", "affiliate" or "". */
    @SerialName("broadcaster_type") val broadcasterType: String = "",
)

@Serializable
data class HelixSharedChatSession(
    @SerialName("host_broadcaster_id") val hostId: String = "",
    val participants: List<HelixSharedChatParticipant> = emptyList(),
)

@Serializable
data class HelixSharedChatParticipant(@SerialName("broadcaster_id") val broadcasterId: String)

@Serializable
data class HelixStream(
    /** The stream's own: the channel's next one has another. */
    val id: String = "",
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_login") val userLogin: String,
    @SerialName("user_name") val userName: String = "",
    @SerialName("viewer_count") val viewerCount: Int = 0,
    val title: String = "",
    @SerialName("game_name") val gameName: String = "",
)

@Serializable
data class HelixClip(
    val id: String,
    @SerialName("broadcaster_id") val broadcasterId: String = "",
    @SerialName("broadcaster_name") val broadcasterName: String = "",
    val title: String = "",
    @SerialName("view_count") val viewCount: Long = 0,
    /** ISO 8601, like "2026-11-15T12:00:00Z". */
    @SerialName("created_at") val createdAt: String = "",
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    /** Seconds, with a fraction. */
    val duration: Double = 0.0,
)

@Serializable
data class HelixVideo(
    val id: String,
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_name") val userName: String = "",
    val title: String = "",
    @SerialName("view_count") val viewCount: Long = 0,
    @SerialName("created_at") val createdAt: String = "",
    /** With `%{width}` and `%{height}` to fill in; empty while a stream is still being recorded. */
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
    /** Like "3h8m33s". */
    val duration: String = "",
    /** "archive" for a past broadcast, "highlight" or "upload". */
    val type: String = "",
)

@Serializable
data class HelixFollowedChannel(
    @SerialName("broadcaster_login") val login: String,
    @SerialName("broadcaster_name") val displayName: String = "",
    @SerialName("broadcaster_id") val id: String = "",
)

@Serializable
data class HelixChannelSearch(
    val id: String,
    @SerialName("broadcaster_login") val login: String,
    @SerialName("display_name") val displayName: String,
    @SerialName("is_live") val isLive: Boolean = false,
    @SerialName("thumbnail_url") val thumbnailUrl: String = "",
)

@Serializable
data class HelixCategory(
    val id: String,
    val name: String,
    /**
     * The cover: 52 by 72 pixels from a search, a template with `{width}` and `{height}` from
     * [HelixApi.category]; see [boxArt].
     */
    @SerialName("box_art_url") val boxArtUrl: String = "",
)

/** [HelixCategory.boxArtUrl] at [width] by [height] pixels, whichever form Twitch sent it in. */
fun boxArt(url: String, width: Int, height: Int): String =
    url.replace("{width}", width.toString()).replace("{height}", height.toString())

@Serializable
data class HelixChannelInfo(
    val title: String = "",
    /** Empty without a category. */
    @SerialName("game_id") val categoryId: String = "",
    @SerialName("game_name") val categoryName: String = "",
    val tags: List<String> = emptyList(),
    /** An ISO 639-1 code like "de", a few with a region like "zh-hk", or "other". */
    @SerialName("broadcaster_language") val language: String = "",
)

@Serializable
data class HelixBadgeSet(
    @SerialName("set_id") val setId: String,
    val versions: List<HelixBadgeVersion> = emptyList(),
)

@Serializable
data class HelixBadgeVersion(
    val id: String,
    val title: String = "",
    @SerialName("image_url_1x") val url1x: String = "",
    @SerialName("image_url_2x") val url2x: String = "",
    @SerialName("image_url_4x") val url4x: String = "",
)

@Serializable
data class HelixCheermote(
    val prefix: String = "",
    val tiers: List<HelixCheermoteTier> = emptyList(),
)

@Serializable
data class HelixCheermoteTier(
    @SerialName("min_bits") val minBits: Int = 0,
    /** "#9c3ee8". */
    val color: String = "",
    /** Theme ("dark", "light"), then "animated" or "static", then scale ("1" to "4") to URL. */
    val images: Map<String, Map<String, Map<String, String>>> = emptyMap(),
)

@Serializable
data class HelixChatter(
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
)

/** One page of a channel's chatter list; [total] counts everyone, past the pages not fetched. */
@Serializable
data class HelixChatterPage(
    val data: List<HelixChatter> = emptyList(),
    val pagination: Pagination? = null,
    val total: Int = 0,
)

/** The chatters fetched, and how many there are in all. */
data class HelixChatters(val users: List<HelixChatter>, val total: Int)

/** A banned chatter's request to be unbanned. */
@Serializable
data class HelixUnbanRequest(
    val id: String,
    @SerialName("user_id") val userId: String = "",
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
    val text: String = "",
    /** RFC 3339. */
    @SerialName("created_at") val createdAt: String? = null,
)

@Serializable
private data class HelixResolvedUnban(val status: String? = null)

/** A ban, as the broadcaster sees it. */
@Serializable
data class HelixBan(
    @SerialName("user_id") val userId: String,
    /** RFC 3339. */
    @SerialName("created_at") val createdAt: String? = null,
    /** RFC 3339; empty for a ban without end. */
    @SerialName("expires_at") val expiresAt: String? = null,
    val reason: String = "",
)

/** A mod or VIP of a channel. */
@Serializable
data class HelixRoleHolder(
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("user_name") val userName: String = "",
)

@Serializable
data class HelixModeratedChannel(
    @SerialName("broadcaster_id") val broadcasterId: String,
    @SerialName("broadcaster_login") val broadcasterLogin: String,
    @SerialName("broadcaster_name") val broadcasterName: String = "",
)

@Serializable
data class HelixCommercial(
    /** Seconds; Twitch may run a shorter break than asked for. */
    val length: Int = 0,
    /** Seconds until the next break can start. */
    @SerialName("retry_after") val retryAfter: Int = 0,
)

/** A clip Twitch is still making. [id] is its slug, as in clips.twitch.tv/<id>. */
@Serializable
data class HelixNewClip(val id: String)

@Serializable
data class HelixMarker(
    /** How far into the stream, in seconds. */
    @SerialName("position_seconds") val positionSeconds: Int = 0,
)

@Serializable
data class HelixBlockedUser(
    @SerialName("user_id") val userId: String,
    @SerialName("user_login") val userLogin: String = "",
    @SerialName("display_name") val displayName: String = "",
)

@Serializable
data class HelixEmote(
    val id: String,
    val name: String,
    @SerialName("emote_type") val emoteType: String = "",
    @SerialName("owner_id") val ownerId: String = "",
    val format: List<String> = emptyList(),
)

@Serializable
data class HelixReward(val id: String, val title: String = "")

@Serializable
data class HelixChatSettings(
    @SerialName("non_moderator_chat_delay") val nonModDelay: Boolean = false,
    /** Null while the delay is off. */
    @SerialName("non_moderator_chat_delay_duration") val nonModDelayDuration: Int? = null,
) {
    val nonModDelaySeconds: Int get() = if (nonModDelay) nonModDelayDuration ?: 0 else 0
}

@Serializable
data class HelixPinnedMessage(
    @SerialName("message_id") val messageId: String,
    @SerialName("sender_user_id") val senderId: String = "",
    @SerialName("sender_user_login") val senderLogin: String = "",
    @SerialName("sender_user_name") val senderName: String = "",
    @SerialName("pinned_by_user_name") val pinnedByName: String = "",
    val message: HelixPinnedText = HelixPinnedText(),
    /** RFC 3339. */
    @SerialName("starts_at") val startsAt: String? = null,
    /** RFC 3339; null or empty while it stays until the stream ends. */
    @SerialName("ends_at") val endsAt: String? = null,
)

@Serializable
data class HelixPinnedText(
    val text: String = "",
    /** The text cut into pieces that together are [text] again. */
    val fragments: List<HelixFragment> = emptyList(),
)

@Serializable
data class HelixFragment(
    /** "text", "emote", "cheermote" or "mention". */
    val type: String = "text",
    val text: String = "",
    val emote: HelixFragmentEmote? = null,
)

@Serializable
data class HelixFragmentEmote(val id: String)
