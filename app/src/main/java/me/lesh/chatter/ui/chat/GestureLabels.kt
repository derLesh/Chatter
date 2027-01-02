package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.TapAction

/**
 * What TalkBack says touching a message does. The words are looked up once per screen, so a row
 * only picks from them. A null word is for what the screen does not offer.
 */
@Immutable
data class GestureLabels(
    private val tap: TapAction,
    private val hold: TapAction,
    private val reply: String,
    private val mention: String? = null,
    private val userCard: String? = null,
    private val conversation: String? = null,
    val hideBadge: String? = null,
) {
    fun tapOn(item: ChatItem, deleted: DeletedMessages): String? = labelOf(tap, item, deleted)

    fun holdOn(item: ChatItem, deleted: DeletedMessages): String? = labelOf(hold, item, deleted)

    fun tapOnReplyLine(item: ChatItem, deleted: DeletedMessages): String? = conversation ?: tapOn(item, deleted)

    /**
     * A message that cannot be answered or mentioned opens the user card instead, and a whisper
     * its conversation.
     */
    private fun labelOf(action: TapAction, item: ChatItem, deleted: DeletedMessages): String? = when {
        item.whisper != null && conversation != null -> conversation.takeIf { action != TapAction.Nothing }
        else -> when (action) {
            TapAction.Reply -> if (deleted.canAnswer(item)) reply else userCard
            TapAction.Mention -> if (item.login != null || item.displayName != null) mention else userCard
            TapAction.UserCard -> userCard
            TapAction.Nothing -> null
        }
    }
}

/** The labels of the chat, where a tap does what the settings say and a hold opens the user card. */
@Composable
fun rememberChatGestureLabels(settings: Settings, guest: Boolean): GestureLabels {
    val tap = when (val set = settings.tapOnMessage(guest)) {
        TapAction.Reply -> if (guest || settings.readOnly) TapAction.UserCard else TapAction.Reply
        TapAction.Mention -> if (settings.readOnly) TapAction.UserCard else TapAction.Mention
        else -> set
    }
    val reply = stringResource(R.string.tap_action_reply)
    val mention = stringResource(R.string.tap_action_mention)
    val userCard = stringResource(R.string.tap_action_user_card)
    val conversation = stringResource(R.string.thread_open)
    val hideBadge = stringResource(R.string.badge_hide)
    return remember(tap, reply, mention, userCard, conversation, hideBadge) {
        GestureLabels(tap, hold = TapAction.UserCard, reply, mention, userCard, conversation, hideBadge)
    }
}

/**
 * Whether this touch answers in a bubble or an open conversation, where a message has nothing else
 * to do: every one, but no tap while [swiping] does.
 */
fun MessageGesture.answers(swiping: Boolean): Boolean = when (this) {
    MessageGesture.Hold, MessageGesture.Swipe -> true
    MessageGesture.Tap, MessageGesture.NameTap, MessageGesture.Thread -> !swiping
    MessageGesture.Allow, MessageGesture.Deny -> false
}

/** The labels of a bubble or an open conversation, if [canAnswer]; see [answers]. */
@Composable
fun rememberAnswerGestureLabels(canAnswer: Boolean, swiping: Boolean): GestureLabels {
    val reply = stringResource(R.string.tap_action_reply)
    return remember(canAnswer, swiping, reply) {
        fun actionOf(touch: MessageGesture) = if (canAnswer && touch.answers(swiping)) TapAction.Reply else TapAction.Nothing
        GestureLabels(tap = actionOf(MessageGesture.Tap), hold = actionOf(MessageGesture.Hold), reply)
    }
}
