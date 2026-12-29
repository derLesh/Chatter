package me.lesh.chatter.eventsub

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.lesh.chatter.chat.BanEvasion
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.Suspicion
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.net.HelixFragment
import java.time.Instant

/** Something EventSub reported, as the chat uses it. */
sealed interface EventSubEvent {
    /** AutoMod held a message back until a mod allows or denies it. */
    data class AutoModHeld(
        val channelId: String,
        val messageId: String,
        val userId: String,
        val login: String,
        val displayName: String,
        val text: String,
        val fragments: List<HelixFragment>,
        val reason: HoldReason,
        /** Epoch millis. */
        val heldAt: Long,
    ) : EventSubEvent

    /** A held message was allowed, denied or left to expire; [moderator] is who decided. */
    data class AutoModResolved(
        val channelId: String,
        val messageId: String,
        val status: HoldStatus,
        val moderator: String?,
    ) : EventSubEvent

    /** AutoMod held a message the user wrote; a mod decides on it. */
    data class OwnMessageHeld(val channelId: String, val messageId: String, val text: String) : EventSubEvent

    /** A mod decided on the user's held message, or it expired. */
    data class OwnMessageResolved(val channelId: String, val messageId: String, val status: HoldStatus) : EventSubEvent

    /** The channel's title or category changed, or something else about the stream. */
    data class ChannelUpdated(val channelId: String, val title: String, val category: String) : EventSubEvent

    /** The channel sent its viewers to another one. Twitch says so when they are sent, not when the countdown starts. */
    data class Raided(val channelId: String, val channelName: String, val targetLogin: String, val targetName: String) : EventSubEvent

    /** A mod did [action]; [moderator] is their display name. */
    data class Moderation(
        val channelId: String,
        val moderator: String,
        val action: ModAction,
    ) : EventSubEvent

    /**
     * A message from a monitored or restricted chatter, where the user moderates. A restricted
     * chatter's messages reach the mods this way only; IRC never carries them.
     */
    data class SuspiciousMessage(
        val channelId: String,
        val messageId: String,
        val userId: String,
        val login: String,
        val displayName: String,
        val text: String,
        val fragments: List<HelixFragment>,
        val suspicion: Suspicion,
    ) : EventSubEvent

    /** A mod set a chatter to monitored or restricted, or back. Twitch's own flags do not come this way. */
    data class LowTrustChanged(val channelId: String, val login: String, val status: LowTrust) : EventSubEvent

    /** A banned chatter asked to be unbanned. [createdAt] is epoch millis. */
    data class UnbanRequested(
        val channelId: String,
        val requestId: String,
        val userId: String,
        val login: String,
        val displayName: String,
        val text: String,
        val createdAt: Long,
    ) : EventSubEvent

    /** An unban request was approved, denied, or taken back by the chatter. */
    data class UnbanRequestResolved(val channelId: String, val requestId: String) : EventSubEvent

    /** Someone whispered [toUserId]. Whispers belong to no channel. */
    data class Whispered(
        val whisperId: String,
        val fromUserId: String,
        val fromLogin: String,
        val fromDisplayName: String,
        val toUserId: String,
        val text: String,
    ) : EventSubEvent
}

/** Why AutoMod held a message. */
sealed interface HoldReason {
    /** Twitch's own filter; [level] runs from 1, the most severe, to 4. 0 stands for none. */
    data class AutoMod(val category: String, val level: Int) : HoldReason

    /** A word on the channel's list of blocked terms. */
    data object BlockedTerm : HoldReason

    data object BlockedLink : HoldReason

    /** Twitch names no reason, or one Chatter does not know. */
    data object Other : HoldReason
}

enum class HoldStatus { Approved, Denied, Expired, Invalid }

/** One frame from the EventSub socket. */
internal sealed interface EventSubFrame {
    data class Welcome(val sessionId: String, val keepaliveSeconds: Int?) : EventSubFrame

    data object Keepalive : EventSubFrame

    /** Twitch moves the session to [url]; the subscriptions move with it. */
    data class Reconnect(val url: String) : EventSubFrame

    /** [event] is null for a type Chatter does not read. */
    data class Notification(val messageId: String, val event: EventSubEvent?) : EventSubFrame

    /** Twitch ended a subscription, e.g. because the user is no longer a mod there. */
    data class Revocation(val subscriptionId: String) : EventSubFrame

    companion object {
        /** Null for anything that is not a frame Twitch documents. */
        fun parse(text: String): EventSubFrame? {
            val root = runCatching { AppJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
            val metadata = root.obj("metadata") ?: return null
            val payload = root.obj("payload") ?: return null
            return when (metadata.str("message_type")) {
                "session_welcome" -> payload.obj("session")?.let { session ->
                    session.str("id")?.let { Welcome(it, session["keepalive_timeout_seconds"]?.jsonPrimitive?.intOrNull) }
                }
                "session_keepalive" -> Keepalive
                "session_reconnect" -> payload.obj("session")?.str("reconnect_url")?.let(::Reconnect)
                "notification" -> {
                    val id = metadata.str("message_id") ?: return null
                    val event = payload.obj("event")
                    val sentAt = time(metadata.str("message_timestamp"))
                    Notification(id, event?.let { parseEvent(metadata.str("subscription_type"), it, sentAt) })
                }
                "revocation" -> payload.obj("subscription")?.str("id")?.let(::Revocation)
                else -> null
            }
        }

        /** The event of a notification of [type], sent at [sentAt]; internal for tests. */
        internal fun parseEvent(type: String?, e: JsonObject, sentAt: Long? = null): EventSubEvent? {
            if (type == "user.whisper.message") return whispered(e)
            if (type == EventSubPlan.RAID_TYPE) return raided(e)
            val channelId = e.str("broadcaster_user_id") ?: return null
            return when (type) {
                "automod.message.hold" -> autoModHeld(channelId, e)
                "automod.message.update" -> {
                    val messageId = e.str("message_id") ?: return null
                    val status = holdStatus(e.str("status")) ?: return null
                    EventSubEvent.AutoModResolved(channelId, messageId, status, e.str("moderator_user_name"))
                }
                "channel.chat.user_message_hold" -> {
                    val messageId = e.str("message_id") ?: return null
                    EventSubEvent.OwnMessageHeld(channelId, messageId, e.obj("message")?.str("text").orEmpty())
                }
                "channel.chat.user_message_update" -> {
                    val messageId = e.str("message_id") ?: return null
                    val status = holdStatus(e.str("status")) ?: return null
                    EventSubEvent.OwnMessageResolved(channelId, messageId, status)
                }
                "channel.update" -> EventSubEvent.ChannelUpdated(channelId, e.str("title").orEmpty(), e.str("category_name").orEmpty())
                "channel.moderate" -> ModAction.parse(e, sentAt ?: System.currentTimeMillis())?.let { action ->
                    val moderator = e.str("moderator_user_name")?.ifEmpty { null } ?: e.str("moderator_user_login") ?: return null
                    EventSubEvent.Moderation(channelId, moderator, action)
                }
                "channel.suspicious_user.message" -> suspiciousMessage(channelId, e)
                "channel.unban_request.create" -> unbanRequested(channelId, e, sentAt)
                "channel.unban_request.resolve" -> e.str("id")?.let { EventSubEvent.UnbanRequestResolved(channelId, it) }
                "channel.suspicious_user.update" -> {
                    val login = e.str("user_login") ?: return null
                    val status = lowTrust(e.str("low_trust_status")) ?: return null
                    EventSubEvent.LowTrustChanged(channelId, login, status)
                }
                else -> null
            }
        }

        private fun autoModHeld(channelId: String, e: JsonObject): EventSubEvent.AutoModHeld? {
            val message = e.obj("message") ?: return null
            val reason = when (e.str("reason")) {
                "blocked_term" -> HoldReason.BlockedTerm
                "blocked_link" -> HoldReason.BlockedLink
                else -> e.obj("automod")?.let {
                    HoldReason.AutoMod(it.str("category").orEmpty(), it["level"]?.jsonPrimitive?.intOrNull ?: 0)
                } ?: HoldReason.Other
            }
            val login = e.str("user_login") ?: return null
            return EventSubEvent.AutoModHeld(
                channelId = channelId,
                messageId = e.str("message_id") ?: return null,
                userId = e.str("user_id").orEmpty(),
                login = login,
                displayName = e.str("user_name")?.ifEmpty { null } ?: login,
                text = message.str("text").orEmpty(),
                fragments = fragments(message),
                reason = reason,
                heldAt = time(e.str("held_at")) ?: System.currentTimeMillis(),
            )
        }

        private fun whispered(e: JsonObject): EventSubEvent.Whispered? {
            val login = e.str("from_user_login") ?: return null
            return EventSubEvent.Whispered(
                whisperId = e.str("whisper_id") ?: return null,
                fromUserId = e.str("from_user_id") ?: return null,
                fromLogin = login,
                fromDisplayName = e.str("from_user_name")?.ifEmpty { null } ?: login,
                toUserId = e.str("to_user_id") ?: return null,
                text = e.obj("whisper")?.str("text") ?: return null,
            )
        }

        private fun raided(e: JsonObject): EventSubEvent.Raided? {
            val login = e.str("from_broadcaster_user_login") ?: return null
            val target = e.str("to_broadcaster_user_login") ?: return null
            return EventSubEvent.Raided(
                channelId = e.str("from_broadcaster_user_id") ?: return null,
                channelName = e.str("from_broadcaster_user_name")?.ifEmpty { null } ?: login,
                targetLogin = target.lowercase(),
                targetName = e.str("to_broadcaster_user_name")?.ifEmpty { null } ?: target,
            )
        }

        private fun unbanRequested(channelId: String, e: JsonObject, sentAt: Long?): EventSubEvent.UnbanRequested? {
            val login = e.str("user_login") ?: return null
            return EventSubEvent.UnbanRequested(
                channelId = channelId,
                requestId = e.str("id") ?: return null,
                userId = e.str("user_id").orEmpty(),
                login = login,
                displayName = e.str("user_name")?.ifEmpty { null } ?: login,
                text = e.str("text").orEmpty(),
                createdAt = time(e.str("created_at")) ?: sentAt ?: System.currentTimeMillis(),
            )
        }

        private fun suspiciousMessage(channelId: String, e: JsonObject): EventSubEvent.SuspiciousMessage? {
            val message = e.obj("message") ?: return null
            val login = e.str("user_login") ?: return null
            val types = (e["types"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val banEvasion = when (e.str("ban_evasion_evaluation")) {
                "likely" -> BanEvasion.Likely
                "possible" -> BanEvasion.Possible
                else -> null
            }
            return EventSubEvent.SuspiciousMessage(
                channelId = channelId,
                messageId = message.str("message_id") ?: return null,
                userId = e.str("user_id").orEmpty(),
                login = login,
                displayName = e.str("user_name")?.ifEmpty { null } ?: login,
                text = message.str("text").orEmpty(),
                fragments = fragments(message),
                suspicion = Suspicion(
                    // Twitch sends these for monitored and restricted chatters only.
                    status = lowTrust(e.str("low_trust_status")) ?: LowTrust.Monitored,
                    banEvasion = banEvasion,
                    sharedBans = (e["shared_ban_channel_ids"] as? JsonArray)?.size ?: 0,
                    markedByMod = "manually_added" in types,
                ),
            )
        }

        private fun lowTrust(status: String?): LowTrust? = when (status) {
            "active_monitoring" -> LowTrust.Monitored
            "restricted" -> LowTrust.Restricted
            "no_treatment" -> LowTrust.Off
            else -> null
        }

        private fun holdStatus(status: String?): HoldStatus? = when (status) {
            "approved" -> HoldStatus.Approved
            "denied" -> HoldStatus.Denied
            "expired" -> HoldStatus.Expired
            "invalid" -> HoldStatus.Invalid
            else -> null
        }

        internal fun fragments(message: JsonObject): List<HelixFragment> =
            (message["fragments"] as? JsonArray)?.mapNotNull {
                runCatching { AppJson.decodeFromJsonElement<HelixFragment>(it) }.getOrNull()
            }.orEmpty()

        internal fun time(rfc3339: String?): Long? =
            rfc3339?.takeIf { it.isNotEmpty() }?.let { runCatching { Instant.parse(it).toEpochMilli() }.getOrNull() }
    }
}

internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

internal fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
