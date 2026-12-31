package me.lesh.chatter.chat

import me.lesh.chatter.R
import me.lesh.chatter.net.HttpException
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the chat says when Twitch refuses a command, by the answers its reference lists. */
class CommandRefusalTest {
    private fun textFor(code: Int, message: String) = refusalText(HttpException(code, """{"status":$code,"message":"$message"}"""))

    /** As for a whisper, see [WhisperRefusalTest]. */
    @Test
    fun aLoginThatIsOverAsksToLogInAgain() {
        assertEquals(R.string.cmd_error_login, textFor(401, "Invalid OAuth token"))
    }

    @Test
    fun aMissingPermissionIsNoEndedLogin() {
        assertEquals(R.string.cmd_error_scope, textFor(401, "Missing scope: moderator:manage:banned_users"))
        assertEquals(
            R.string.cmd_error_permission,
            textFor(401, "The ID in broadcaster_id must match the user ID found in the request's OAuth token."),
        )
        assertEquals(R.string.cmd_error_permission, textFor(403, "The user is not one of the broadcaster's moderators."))
    }

    @Test
    fun everythingElseIsAFailedCommand() {
        assertEquals(R.string.cmd_error_generic, textFor(400, "The user specified in the user_id field is already banned."))
        assertEquals(R.string.cmd_error_generic, refusalText(HttpException(503, "Service Unavailable")))
    }
}
