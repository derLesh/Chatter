package me.lesh.chatter.chat

import android.content.Context
import kotlinx.coroutines.CancellationException
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.net.AnswerLostException
import me.lesh.chatter.net.Departure
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HttpException
import me.lesh.chatter.net.NotLoggedInException
import java.util.UUID

/** Result of sending a whisper; [message] is always worth showing. */
data class WhisperResult(val sent: Boolean, val message: String)

/**
 * A whisper Twitch accepted from [owner]. [id] is the one it keeps in the inbox and in the chat
 * alike. [displayName] is the recipient's when it had to be looked up, null otherwise.
 */
data class SentWhisper(
    val id: String,
    val owner: String,
    val login: String,
    val userId: String,
    val displayName: String?,
    val text: String,
    val timestamp: Long,
)

/**
 * Sends whispers through Helix. Two conditions cannot be checked beforehand: the token needs the
 * whisper scope and the account a verified phone number. Both only show up as a refusal, so every
 * failure is turned into a sentence saying what to do.
 */
class WhisperSender(
    private val context: Context,
    private val helix: HelixApi,
    private val auth: AuthRepository,
    /** Gets every whisper Twitch accepted, from wherever it was sent. */
    private val onSent: suspend (SentWhisper) -> Unit = {},
) {
    /**
     * Whispers [message] to [login]. [userId] saves the lookup where it is already known, e.g. from
     * a received whisper. It only goes out as [account], the user id it was written as. [id] and
     * [timestamp] are kept for it once Twitch accepts it; a whisper tried again keeps both.
     */
    suspend fun send(
        login: String,
        userId: String?,
        message: String,
        account: String? = auth.account?.userId,
        id: String = newId(),
        timestamp: Long = System.currentTimeMillis(),
        departure: Departure = Departure(),
    ): WhisperResult {
        val me = account ?: return failed(R.string.error_not_connected)
        val helix = helix.onlyWhile { auth.account?.userId == me }
        val text = message.trim()
        if (text.isEmpty()) return failed(R.string.whisper_error_empty)
        return try {
            val found = if (userId == null) helix.users(listOf(login)).firstOrNull() else null
            val target = userId ?: found?.id ?: return failed(R.string.cmd_error_no_user, login)
            if (target == me) return failed(R.string.whisper_error_self)
            helix.sendWhisper(me, target, text, departure)
            onSent(SentWhisper(id, me, login.lowercase(), target, found?.displayName, text, timestamp))
            WhisperResult(sent = true, message = context.getString(R.string.whisper_sent, login))
        } catch (e: HttpException) {
            WhisperResult(sent = false, message = explain(e, login))
        } catch (_: NotLoggedInException) {
            failed(R.string.notif_reply_other_account)
        } catch (e: CancellationException) {
            throw e
        } catch (_: AnswerLostException) {
            failed(R.string.chat_not_confirmed)
        } catch (e: Exception) {
            failed(R.string.cmd_error_generic, e.message ?: e.toString())
        }
    }

    private fun explain(e: HttpException, login: String): String {
        val refusal = WhisperRefusal.of(e.code, e.apiMessage)
        AppLog.w(TAG, "Twitch refused a whisper ($refusal): HTTP ${e.code} ${e.apiMessage.orEmpty()}")
        return when (refusal) {
            WhisperRefusal.NO_PHONE -> context.getString(R.string.whisper_error_phone)
            WhisperRefusal.LOGIN -> context.getString(R.string.whisper_error_login)
            WhisperRefusal.SENDER_RESTRICTED -> context.getString(R.string.whisper_error_restricted)
            WhisperRefusal.SENDER_TURNED_OFF -> context.getString(R.string.whisper_error_turned_off)
            WhisperRefusal.NOT_ACCEPTED -> context.getString(R.string.whisper_error_not_accepted, login)
            WhisperRefusal.RECIPIENT_GONE -> context.getString(R.string.whisper_error_gone, login)
            WhisperRefusal.BLOCKED_WORDS -> context.getString(R.string.whisper_error_blocked_words)
            WhisperRefusal.TOO_MANY -> context.getString(R.string.whisper_error_rate)
            WhisperRefusal.OTHER -> context.getString(R.string.whisper_error_failed)
        }
    }

    private fun failed(res: Int, vararg args: Any) =
        WhisperResult(sent = false, message = context.getString(res, *args))

    companion object {
        private const val TAG = "WhisperSender"

        /** Twitch gives a sent whisper no id, so it gets one of its own, unlike any a received one has. */
        fun newId(): String = "sent-${UUID.randomUUID()}"
    }
}

/**
 * Why Twitch refused a whisper. One status code covers several reasons, and only Twitch's message
 * in the body tells them apart: a missing phone number and an expired login are both a 401.
 */
internal enum class WhisperRefusal {
    NO_PHONE,
    LOGIN,
    SENDER_RESTRICTED,
    SENDER_TURNED_OFF,
    NOT_ACCEPTED,
    RECIPIENT_GONE,
    BLOCKED_WORDS,
    TOO_MANY,
    OTHER,
    ;

    companion object {
        fun of(code: Int, apiMessage: String?): WhisperRefusal {
            val reason = apiMessage.orEmpty().lowercase()
            return when (code) {
                401 -> if ("phone" in reason) NO_PHONE else LOGIN
                403 -> when {
                    "suspended" in reason || "restricted" in reason -> SENDER_RESTRICTED
                    "allow sending whispers" in reason -> SENDER_TURNED_OFF
                    else -> NOT_ACCEPTED
                }
                404 -> RECIPIENT_GONE
                // Whispering yourself is refused before the request, and an empty text never goes out.
                400 -> BLOCKED_WORDS
                429 -> TOO_MANY
                else -> OTHER
            }
        }
    }
}
