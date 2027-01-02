package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.settings.TapAction
import me.lesh.chatter.ui.SettingsSubPage
import kotlin.math.roundToInt

/** Message types, history and what tapping or swiping a message does. */
@Composable
internal fun MessagesPage(settings: Settings, vm: SettingsViewModel, guest: Boolean, open: (SettingsSubPage) -> Unit) {
    val smoothScrollingPaused by vm.smoothScrollingPaused.collectAsStateWithLifecycle()
    SettingsGroup(R.string.settings_group_in_chat) {
        item(R.string.settings_smooth_scrolling) {
            SwitchItem(
                R.string.settings_smooth_scrolling,
                settings.smoothScrolling,
                vm::setSmoothScrolling,
                if (settings.smoothScrolling && smoothScrollingPaused) R.string.settings_smooth_scrolling_paused else R.string.settings_smooth_scrolling_hint,
            )
        }
        item(R.string.settings_deleted_messages) {
            ChoiceItem(
                title = R.string.settings_deleted_messages,
                value = settings.deletedMessages,
                options = DELETED_MESSAGES.map { it.first },
                label = { look -> stringResource(DELETED_MESSAGES.first { it.first == look }.second) },
                onPick = vm::setDeletedMessages,
            )
        }
        // Every other look shows them in all channels already.
        if (settings.deletedMessages == DeletedMessages.Hidden) {
            item(R.string.settings_show_deleted_where_mod) {
                SwitchItem(
                    R.string.settings_show_deleted_where_mod,
                    settings.showDeletedWhereMod,
                    vm::setShowDeletedWhereMod,
                    R.string.settings_show_deleted_where_mod_hint,
                )
            }
        }
        item(R.string.settings_special_messages) {
            // Examples say what the page holds; a count alone did not.
            val on = settings.specialMessages.size
            val state = if (on == 0) stringResource(R.string.settings_off)
            else stringResource(R.string.settings_count_on, on, SpecialMessage.entries.size)
            NavItem(R.string.settings_special_messages, "${stringResource(R.string.settings_special_messages_examples)} · $state") {
                open(SettingsSubPage.SpecialMessages)
            }
        }
        item(R.string.settings_gifts_in_one_line) {
            SwitchItem(R.string.settings_gifts_in_one_line, settings.giftsInOneLine, vm::setGiftsInOneLine, R.string.settings_gifts_in_one_line_hint)
        }
        item(R.string.settings_whispers_in_chat) {
            SwitchItem(R.string.settings_whispers_in_chat, settings.whispersInChat, vm::setWhispersInChat)
        }
        item(R.string.settings_missed_mentions_button) {
            SwitchItem(
                R.string.settings_missed_mentions_button,
                settings.missedMentionsButton,
                vm::setMissedMentionsButton,
                R.string.settings_missed_mentions_button_hint,
            )
        }
    }
    SettingsGroup(R.string.settings_group_history) {
        item(R.string.settings_message_limit) {
            var limit by remember(settings.messageLimit) { mutableFloatStateOf(settings.messageLimit.toFloat()) }
            SliderItem(
                title = R.string.settings_message_limit,
                valueLabel = limit.roundToInt().toString(),
                value = limit,
                onChange = { limit = it },
                onDone = { vm.setMessageLimit(limit.roundToInt()) },
                range = 100f..2000f,
                steps = 18,
            )
        }
        item(R.string.settings_load_history) { SwitchItem(R.string.settings_load_history, settings.loadHistory, vm::setLoadHistory, R.string.settings_load_history_hint) }
    }
    SettingsGroup(R.string.settings_group_controls, note = R.string.settings_tap_hint) {
        item(R.string.settings_message_tap) {
            TapActionPicker(
                R.string.settings_message_tap,
                settings.tapOnMessage(guest),
                vm::setMessageTap,
                if (settings.swipeReplies && !guest) TapAction.entries - TapAction.Reply else TapAction.entries,
            )
        }
        item(R.string.settings_name_tap) { TapActionPicker(R.string.settings_name_tap, settings.nameTap, vm::setNameTap) }
        item(R.string.settings_swipe_to_reply) {
            SwitchItem(R.string.settings_swipe_to_reply, settings.swipeToReply, vm::setSwipeToReply, R.string.settings_swipe_to_reply_hint)
        }
        item(R.string.settings_haptics) {
            SwitchItem(R.string.settings_haptics, settings.haptics, vm::setHaptics, R.string.settings_haptics_hint)
        }
    }
    SettingsGroup(R.string.settings_group_user_card) {
        item(R.string.settings_user_card_buttons_first) {
            SwitchItem(
                R.string.settings_user_card_buttons_first,
                settings.userCardButtonsFirst,
                vm::setUserCardButtonsFirst,
                R.string.settings_user_card_buttons_first_hint,
            )
        }
        item(R.string.settings_copy_first) { SwitchItem(R.string.settings_copy_first, settings.copyFirst, vm::setCopyFirst) }
        item(R.string.settings_user_card_attachments) {
            SwitchItem(
                R.string.settings_user_card_attachments,
                settings.userCardAttachments,
                vm::setUserCardAttachments,
                R.string.settings_user_card_attachments_hint,
            )
        }
    }
}

internal val DELETED_MESSAGES = listOf(
    DeletedMessages.StruckThrough to R.string.deleted_messages_struck_through,
    DeletedMessages.GrayedOut to R.string.deleted_messages_grayed_out,
    DeletedMessages.TextReplaced to R.string.deleted_messages_text_replaced,
    DeletedMessages.Hidden to R.string.deleted_messages_hidden,
)

/** What a tap on a message or its name does. */
@Composable
private fun TapActionPicker(title: Int, selected: TapAction, onSelect: (TapAction) -> Unit, options: List<TapAction> = TapAction.entries) {
    ChoiceItem(
        title = title,
        value = selected,
        options = options,
        label = { action ->
            stringResource(
                when (action) {
                    TapAction.Reply -> R.string.tap_action_reply
                    TapAction.UserCard -> R.string.tap_action_user_card
                    TapAction.Mention -> R.string.tap_action_mention
                    TapAction.Nothing -> R.string.tap_action_nothing
                },
            )
        },
        onPick = onSelect,
    )
}
