package me.lesh.chatter.ui

import androidx.compose.ui.text.input.TextFieldValue
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.ui.chat.PlannedTime

/**
 * Unsent input on a page: the text, the message it answers and, while it is written for later,
 * when it goes out. A time picked before typing counts too, so it waits with its page.
 * [tuckedHint] is the bot command whose hint was pulled down, so coming back finds it as it was;
 * it is not saved, and after a restart the hint shows again. [channel] is where it goes: on a
 * combined chat the one picked for this draft, which another account may pick differently meanwhile.
 */
internal data class Draft(
    val input: TextFieldValue,
    val replyTo: ChatItem?,
    val plannedTime: PlannedTime? = null,
    val tuckedHint: String? = null,
    val channel: String? = null,
) {
    val isEmpty: Boolean get() = input.text.isBlank() && replyTo == null && plannedTime == null

    /**
     * This draft once [sent] went out. Sending takes a moment, so only what the user left as it was
     * is cleared; anything written or answered since stays.
     */
    fun afterSending(sent: Draft): Draft = Draft(
        input = if (input.text == sent.input.text) TextFieldValue("") else input,
        replyTo = replyTo.takeUnless { it == sent.replyTo },
        plannedTime = plannedTime,
        tuckedHint = tuckedHint.takeUnless { input.text == sent.input.text },
        channel = channel,
    )
}
