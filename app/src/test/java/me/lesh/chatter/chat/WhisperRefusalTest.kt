package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** Twitch's status code and message pick the reason a whisper was refused, worded as in its docs. */
class WhisperRefusalTest {
    @Test
    fun aMissingPhoneNumberIsNotALoginProblem() {
        assertEquals(
            WhisperRefusal.NO_PHONE,
            WhisperRefusal.of(401, "The user in the from_user_id query parameter must have a verified phone number."),
        )
        assertEquals(WhisperRefusal.LOGIN, WhisperRefusal.of(401, "Missing scope: user:manage:whispers"))
        assertEquals(WhisperRefusal.LOGIN, WhisperRefusal.of(401, "Invalid OAuth token"))
        assertEquals(WhisperRefusal.LOGIN, WhisperRefusal.of(401, null))
    }

    @Test
    fun aRestrictedSenderIsToldApartFromARecipientWhoRefuses() {
        assertEquals(WhisperRefusal.SENDER_RESTRICTED, WhisperRefusal.of(403, "Suspended users may not send whisper messages."))
        assertEquals(WhisperRefusal.SENDER_RESTRICTED, WhisperRefusal.of(403, "The sender is restricted from sending whispers."))
        assertEquals(
            WhisperRefusal.NOT_ACCEPTED,
            WhisperRefusal.of(403, "The user that you're sending the whisper to doesn't accept whispers from the sender."),
        )
        assertEquals(WhisperRefusal.NOT_ACCEPTED, WhisperRefusal.of(403, null))
        assertEquals(
            WhisperRefusal.SENDER_TURNED_OFF,
            WhisperRefusal.of(403, "The account that's sending the message doesn't allow sending whispers."),
        )
    }

    @Test
    fun everyOtherCodeHasAReasonOfItsOwn() {
        assertEquals(WhisperRefusal.RECIPIENT_GONE, WhisperRefusal.of(404, "Whisper messages may not be sent to suspended users."))
        assertEquals(WhisperRefusal.BLOCKED_WORDS, WhisperRefusal.of(400, "The message contains words that Twitch's moderation settings block."))
        assertEquals(WhisperRefusal.TOO_MANY, WhisperRefusal.of(429, null))
        assertEquals(WhisperRefusal.OTHER, WhisperRefusal.of(503, "Service Unavailable"))
    }
}
