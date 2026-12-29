package me.lesh.chatter.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import me.lesh.chatter.R
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.CommandParser
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.ui.Form
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.rememberFormDraft

/** Lengths offered as chips in [TimeoutSheet], in seconds: the ones the card's row does not have. */
private val QUICK_LENGTHS = listOf(1_800, 10_800, 43_200, 259_200, 604_800, CommandParser.MAX_TIMEOUT_SECONDS)

/**
 * Times the author of [item] out for a length of one's own, picked from chips or typed (`30m`,
 * `2h`, `3d`), with a reason they get to see. The message shows on top, so the mod sees what
 * they act on.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TimeoutSheet(
    item: ChatItem,
    style: ChatStyle,
    imageLoader: ImageLoader,
    onTimeout: (seconds: Int, reason: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val name = item.displayName ?: item.login.orEmpty()
    val draft = rememberFormDraft(Form.Timeout, item.id, page = item.channel)
    var typed by draft.field("length", "")
    var reason by draft.field("reason", "")
    val seconds = CommandParser.parseTimeoutLength(typed)
    val valid = seconds != null && seconds <= CommandParser.MAX_TIMEOUT_SECONDS

    FormSheet(
        title = stringResource(R.string.timeout_sheet_title, name),
        confirmLabel = if (valid) {
            stringResource(R.string.timeout_confirm, timeoutLengthLabel(seconds!!))
        } else {
            stringResource(R.string.action_timeout)
        },
        confirmEnabled = valid,
        onConfirm = { if (valid) onTimeout(seconds!!, reason.trim().ifEmpty { null }) },
        onDismiss = onDismiss,
        draft = draft,
    ) {
        item(key = "message") { QuotedMessage(item, style, imageLoader, Modifier.padding(top = 12.dp)) }
        item(key = "length") {
            OutlinedTextField(
                value = typed,
                onValueChange = { typed = it },
                singleLine = true,
                label = { Text(stringResource(R.string.timeout_length_label)) },
                supportingText = {
                    Text(
                        stringResource(
                            when {
                                typed.isBlank() -> R.string.timeout_length_hint
                                seconds == null -> R.string.timeout_length_invalid
                                !valid -> R.string.timeout_length_too_long
                                else -> R.string.timeout_length_hint
                            },
                        ),
                    )
                },
                isError = typed.isNotBlank() && !valid,
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Ascii,
                    imeAction = ImeAction.Next,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
        }
        item(key = "quick") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                QUICK_LENGTHS.forEach { length ->
                    val chosen = length == seconds
                    FilterChip(
                        selected = chosen,
                        onClick = { typed = compactLength(length) },
                        label = { Text(timeoutLengthLabel(length)) },
                        leadingIcon = if (chosen) {
                            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
                        } else null,
                    )
                }
            }
        }
        item(key = "reason") { ReasonField(reason, onChange = { reason = it }, name = name) }
    }
}

/**
 * Bans the author of [item] with a reason they get to see. Banning without one stays a single tap
 * on the card; this is the way with a reason.
 */
@Composable
fun BanSheet(
    item: ChatItem,
    style: ChatStyle,
    imageLoader: ImageLoader,
    onBan: (reason: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    val name = item.displayName ?: item.login.orEmpty()
    val draft = rememberFormDraft(Form.Ban, item.id, page = item.channel)
    var reason by draft.field("reason", "")

    FormSheet(
        title = stringResource(R.string.ban_sheet_title, name),
        text = stringResource(R.string.ban_sheet_text),
        confirmLabel = stringResource(R.string.action_ban),
        destructive = true,
        onConfirm = { onBan(reason.trim().ifEmpty { null }) },
        onDismiss = onDismiss,
        draft = draft,
    ) {
        item(key = "message") { QuotedMessage(item, style, imageLoader, Modifier.padding(top = 12.dp)) }
        item(key = "reason") { ReasonField(reason, onChange = { reason = it }, name = name) }
    }
}

/**
 * The message a mod acts on, set apart from the sheet or card around it. Text and emotes only: the
 * images and link previews are one tab away, and leaving them out keeps the quote short and loads
 * nothing for it while the moderate tab is laid out out of sight.
 */
@Composable
internal fun QuotedMessage(item: ChatItem, style: ChatStyle, imageLoader: ImageLoader, modifier: Modifier = Modifier) {
    val background = MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .padding(vertical = 4.dp),
    ) {
        MessageRow(item.copy(historical = false), style.withoutAttachments().over(background), imageLoader, onGesture = null)
    }
}

@Composable
private fun ReasonField(reason: String, onChange: (String) -> Unit, name: String, modifier: Modifier = Modifier) {
    OutlinedTextField(
        value = reason,
        // Twitch takes a reason as long as a message, 500 characters; cut so no emoji is split.
        onValueChange = { onChange(SendLimits.cut(it)) },
        singleLine = true,
        label = { Text(stringResource(R.string.mod_reason_label)) },
        supportingText = { Text(stringResource(R.string.mod_reason_hint, name)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        modifier = modifier.fillMaxWidth().padding(top = 12.dp),
    )
}

private enum class LengthUnit(val seconds: Int, val letter: Char, val plural: Int) {
    Week(604_800, 'w', R.plurals.timeout_length_weeks),
    Day(86_400, 'd', R.plurals.timeout_length_days),
    Hour(3_600, 'h', R.plurals.timeout_length_hours),
    Minute(60, 'm', R.plurals.timeout_length_minutes),
    Second(1, 's', R.plurals.timeout_length_seconds),
}

/** The largest unit [seconds] is a whole number of, so 7d reads as 1 week and 90m stays 90 min. */
private fun unitOf(seconds: Int) = LengthUnit.entries.first { seconds % it.seconds == 0 }

/** [seconds] the way the field takes it, e.g. `3d`. */
private fun compactLength(seconds: Int): String = unitOf(seconds).let { "${seconds / it.seconds}${it.letter}" }

@Composable
private fun timeoutLengthLabel(seconds: Int): String {
    val unit = unitOf(seconds)
    val count = seconds / unit.seconds
    return pluralStringResource(unit.plural, count, count)
}
