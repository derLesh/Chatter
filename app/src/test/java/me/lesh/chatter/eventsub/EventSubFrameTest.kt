package me.lesh.chatter.eventsub

import me.lesh.chatter.chat.BanEvasion
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.Suspicion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EventSubFrameTest {
    private fun notification(type: String, event: String) = EventSubFrame.parse(
        """
        {"metadata":{"message_id":"m1","message_type":"notification","message_timestamp":"2026-11-03T20:00:00Z",
          "subscription_type":"$type","subscription_version":"2"},
         "payload":{"subscription":{"id":"s1","type":"$type"},"event":$event}}
        """
    ) as EventSubFrame.Notification

    @Test
    fun welcomeNamesTheSessionAndItsKeepalive() {
        val frame = EventSubFrame.parse(
            """
            {"metadata":{"message_id":"w","message_type":"session_welcome","message_timestamp":"2026-11-03T20:00:00Z"},
             "payload":{"session":{"id":"AQoQexAWVYKSTIu4ec_2VAxyuhAB","status":"connected","keepalive_timeout_seconds":300,"reconnect_url":null}}}
            """
        )
        assertEquals(EventSubFrame.Welcome("AQoQexAWVYKSTIu4ec_2VAxyuhAB", 300), frame)
    }

    @Test
    fun keepaliveReconnectAndRevocation() {
        assertEquals(
            EventSubFrame.Keepalive,
            EventSubFrame.parse("""{"metadata":{"message_id":"k","message_type":"session_keepalive"},"payload":{}}"""),
        )
        assertEquals(
            EventSubFrame.Reconnect("wss://eventsub.wss.twitch.tv/ws?id=abc"),
            EventSubFrame.parse(
                """{"metadata":{"message_id":"r","message_type":"session_reconnect"},
                   "payload":{"session":{"id":"x","status":"reconnecting","reconnect_url":"wss://eventsub.wss.twitch.tv/ws?id=abc"}}}"""
            ),
        )
        assertEquals(
            EventSubFrame.Revocation("sub-9"),
            EventSubFrame.parse(
                """{"metadata":{"message_id":"v","message_type":"revocation","subscription_type":"automod.message.hold"},
                   "payload":{"subscription":{"id":"sub-9","status":"authorization_revoked"}}}"""
            ),
        )
    }

    @Test
    fun brokenOrUnknownFramesAreLeftOut() {
        assertNull(EventSubFrame.parse("not json"))
        assertNull(EventSubFrame.parse("""{"metadata":{"message_type":"something_new"},"payload":{}}"""))
        assertNull(EventSubFrame.parse("""{"payload":{}}"""))
    }

    @Test
    fun anUnreadTypeStillCountsAsANotification() {
        val frame = notification("channel.cheer", """{"broadcaster_user_id":"1"}""")
        assertEquals("m1", frame.messageId)
        assertNull(frame.event)
    }

    @Test
    fun autoModHoldCarriesTheMessageAndWhy() {
        val event = notification(
            "automod.message.hold",
            """
            {"broadcaster_user_id":"1337","broadcaster_user_login":"streamer","broadcaster_user_name":"Streamer",
             "user_id":"42","user_login":"viewer","user_name":"Viewer","message_id":"held-1",
             "message":{"text":"you are bad Kappa","fragments":[
               {"type":"text","text":"you are bad ","cheermote":null,"emote":null},
               {"type":"emote","text":"Kappa","cheermote":null,"emote":{"id":"25","emote_set_id":"0"}}]},
             "reason":"automod","automod":{"category":"aggressive","level":2,"boundaries":[]},"blocked_term":null,
             "held_at":"2026-11-03T20:00:00Z"}
            """,
        ).event as EventSubEvent.AutoModHeld
        assertEquals("1337", event.channelId)
        assertEquals("held-1", event.messageId)
        assertEquals("viewer", event.login)
        assertEquals("Viewer", event.displayName)
        assertEquals("you are bad Kappa", event.text)
        assertEquals("25", event.fragments[1].emote?.id)
        assertEquals(HoldReason.AutoMod("aggressive", 2), event.reason)
        assertEquals(1_793_736_000_000L, event.heldAt)
    }

    @Test
    fun aBlockedTermIsItsOwnReason() {
        val event = notification(
            "automod.message.hold",
            """
            {"broadcaster_user_id":"1","user_id":"2","user_login":"viewer","user_name":"","message_id":"h",
             "message":{"text":"badword","fragments":[]},"reason":"blocked_term","automod":null,
             "blocked_term":{"terms_found":[]},"held_at":"2026-11-03T20:00:00Z"}
            """,
        ).event as EventSubEvent.AutoModHeld
        assertEquals(HoldReason.BlockedTerm, event.reason)
        // Without a display name the login stands in.
        assertEquals("viewer", event.displayName)
    }

    @Test
    fun autoModUpdateSaysWhoDecided() {
        val event = notification(
            "automod.message.update",
            """
            {"broadcaster_user_id":"1","user_id":"2","user_login":"viewer","message_id":"h",
             "moderator_user_id":"3","moderator_user_login":"mod","moderator_user_name":"Mod","status":"denied"}
            """,
        ).event
        assertEquals(EventSubEvent.AutoModResolved("1", "h", HoldStatus.Denied, "Mod"), event)
    }

    private fun moderation(action: String, details: String = "") = notification(
        "channel.moderate",
        """
        {"broadcaster_user_id":"1","moderator_user_id":"3","moderator_user_login":"mod","moderator_user_name":"Mod",
         "action":"$action"$details}
        """,
    ).event as EventSubEvent.Moderation?

    @Test
    fun aTimeoutLastsUntilItEndsCountedFromWhenItWasSent() {
        val event = moderation(
            "timeout",
            ""","timeout":{"user_id":"2","user_login":"viewer","user_name":"Viewer","reason":"spam","expires_at":"2026-11-03T20:10:00Z"}""",
        )
        assertEquals(EventSubEvent.Moderation("1", "Mod", ModAction.Timeout(ModTarget("viewer", "Viewer"), 600, "spam")), event)
    }

    @Test
    fun modesCarryTheirNumbers() {
        assertEquals(
            ModAction.Mode(ModAction.ChatModeKind.Slow, on = true, value = 30),
            moderation("slow", ""","slow":{"wait_time_seconds":30}""")?.action,
        )
        assertEquals(
            ModAction.Mode(ModAction.ChatModeKind.Followers, on = true, value = 10),
            moderation("followers", ""","followers":{"follow_duration_minutes":10}""")?.action,
        )
        assertEquals(ModAction.Mode(ModAction.ChatModeKind.EmoteOnly, on = false), moderation("emoteonlyoff")?.action)
    }

    @Test
    fun banWithoutAReasonAndUnbanRequests() {
        assertEquals(
            ModAction.Ban(ModTarget("viewer", "Viewer"), reason = null),
            moderation("ban", ""","ban":{"user_id":"2","user_login":"viewer","user_name":"Viewer","reason":""}""")?.action,
        )
        assertEquals(
            ModAction.UnbanRequest(ModTarget("viewer", "viewer"), approved = false),
            moderation("deny_unban_request", ""","unban_request":{"is_approved":false,"user_id":"2","user_login":"viewer","user_name":""}""")?.action,
        )
    }

    @Test
    fun aDeleteNamesTheMessageAndWhoseItWas() {
        assertEquals(
            EventSubEvent.Moderation("1", "Mod", ModAction.Delete(ModTarget("viewer", "Viewer"), "x", "hi")),
            moderation("delete", ""","delete":{"user_id":"2","user_login":"viewer","user_name":"Viewer","message_id":"x","message_body":"hi"}"""),
        )
        assertNull("no message to mark", moderation("delete", ""","delete":{"user_id":"2","user_login":"viewer","user_name":"Viewer","message_id":""}"""))
    }

    @Test
    fun sharedChatActionsBelongToTheirOwnChat() {
        assertNull(moderation("shared_chat_ban"))
        assertNull(moderation("shared_chat_delete", ""","shared_chat_delete":{"user_id":"2","user_login":"viewer","user_name":"Viewer","message_id":"x","message_body":"hi"}"""))
    }

    @Test
    fun theUsersOwnHoldAndItsEnd() {
        assertEquals(
            EventSubEvent.OwnMessageHeld("1", "h", "hello there"),
            notification(
                "channel.chat.user_message_hold",
                """{"broadcaster_user_id":"1","user_id":"2","user_login":"me","message_id":"h","message":{"text":"hello there","fragments":[]}}""",
            ).event,
        )
        assertEquals(
            EventSubEvent.OwnMessageResolved("1", "h", HoldStatus.Approved),
            notification(
                "channel.chat.user_message_update",
                """{"broadcaster_user_id":"1","user_id":"2","user_login":"me","message_id":"h","status":"approved","message":{"text":"hello there"}}""",
            ).event,
        )
    }

    @Test
    fun aChannelUpdateCarriesTitleAndCategory() {
        assertEquals(
            EventSubEvent.ChannelUpdated("1", "Ranked grind", "Valorant"),
            notification(
                "channel.update",
                """{"broadcaster_user_id":"1","title":"Ranked grind","language":"en","category_id":"516575","category_name":"Valorant","content_classification_labels":[]}""",
            ).event,
        )
    }

    @Test
    fun aSuspiciousMessageSaysWhyTwitchFlagsTheChatter() {
        val event = notification(
            "channel.suspicious_user.message",
            """
            {"broadcaster_user_id":"1337","broadcaster_user_name":"Streamer","broadcaster_user_login":"streamer",
             "user_id":"42","user_name":"NewAccount","user_login":"newaccount",
             "low_trust_status":"restricted","shared_ban_channel_ids":["100","200"],
             "types":["ban_evader","banned_in_shared_channel"],"ban_evasion_evaluation":"likely",
             "message":{"message_id":"msg-1","text":"hi Kappa","fragments":[
               {"type":"text","text":"hi ","cheermote":null,"emote":null},
               {"type":"emote","text":"Kappa","cheermote":null,"emote":{"id":"25","emote_set_id":"0"}}]}}
            """,
        ).event as EventSubEvent.SuspiciousMessage
        assertEquals("1337", event.channelId)
        assertEquals("msg-1", event.messageId)
        assertEquals("newaccount", event.login)
        assertEquals("NewAccount", event.displayName)
        assertEquals("hi Kappa", event.text)
        assertEquals("25", event.fragments[1].emote?.id)
        assertEquals(Suspicion(LowTrust.Restricted, BanEvasion.Likely, sharedBans = 2, markedByMod = false), event.suspicion)
    }

    @Test
    fun aMonitoredChatterAddedByAModWithoutSharedBans() {
        val event = notification(
            "channel.suspicious_user.message",
            """
            {"broadcaster_user_id":"1337","user_id":"42","user_name":"Viewer","user_login":"viewer",
             "low_trust_status":"active_monitoring","shared_ban_channel_ids":null,"types":["manually_added"],
             "ban_evasion_evaluation":"unknown","message":{"message_id":"msg-2","text":"hello","fragments":[]}}
            """,
        ).event as EventSubEvent.SuspiciousMessage
        assertEquals(Suspicion(LowTrust.Monitored, banEvasion = null, sharedBans = 0, markedByMod = true), event.suspicion)
    }

    @Test
    fun aStatusChangeAndItsRemoval() {
        fun update(status: String) = notification(
            "channel.suspicious_user.update",
            """
            {"broadcaster_user_id":"1337","moderator_user_id":"7","moderator_user_name":"Mod","moderator_user_login":"mod",
             "user_id":"42","user_name":"Viewer","user_login":"viewer","low_trust_status":"$status"}
            """,
        ).event
        assertEquals(EventSubEvent.LowTrustChanged("1337", "viewer", LowTrust.Monitored), update("active_monitoring"))
        assertEquals(EventSubEvent.LowTrustChanged("1337", "viewer", LowTrust.Restricted), update("restricted"))
        assertEquals(EventSubEvent.LowTrustChanged("1337", "viewer", LowTrust.Off), update("no_treatment"))
        assertNull(update("something_new"))
    }
}
