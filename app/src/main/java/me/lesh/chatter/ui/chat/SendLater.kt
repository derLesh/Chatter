package me.lesh.chatter.ui.chat

import android.content.Context
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.chat.ScheduledMessages
import me.lesh.chatter.ui.FormSheet
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * When the message being written goes out: [In] counts from when Send is tapped, [At] is a set
 * moment, in ms since the epoch.
 */
sealed interface PlannedTime {
    data class In(val minutes: Int) : PlannedTime
    data class At(val time: Long) : PlannedTime

    fun sendAt(now: Long): Long = when (this) {
        is In -> now + minutes * 60_000L
        is At -> time
    }
}

/**
 * Sending later on [page], the page the input belongs to. [waiting] are the planned messages of the
 * channel the input sends to, [leftBehind] those that failed in a channel removed since;
 * [plannedTime] is when the input goes out while it is written for later, set by [onPlanTime].
 * [onSendPlanned] plans it, and is false when that time has passed.
 */
class SendLater(
    val page: String?,
    val waiting: List<ScheduledMessage>,
    val leftBehind: List<ScheduledMessage>,
    val plannedTime: PlannedTime?,
    val onPlanTime: (PlannedTime?) -> Unit,
    val onSendPlanned: () -> Boolean,
    val onTakeBack: (ScheduledMessage) -> Unit,
    val onDrop: (ScheduledMessage) -> Unit,
)

/**
 * The messages that failed in a channel no longer among [channels]: no chat of their own shows them.
 * Null [channels] are not read yet, and nothing counts as removed.
 */
internal fun List<ScheduledMessage>.leftBehind(channels: List<String>?): List<ScheduledMessage> =
    if (channels == null) emptyList() else filter { it.failed && it.channel !in channels }

/**
 * Picks when the message being written goes out: a tap on "in 5 min" takes that at once, a time
 * of day takes the button at the bottom.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SendLaterSheet(onPick: (PlannedTime) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val zone = remember { ZoneId.systemDefault() }
    // Moves on with each minute, so "Today at 10:00" turns into "Tomorrow" before the button plans that.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000 - now % 60_000)
            now = System.currentTimeMillis()
        }
    }
    // The next full hour: a round time is what people plan for most.
    val start = remember { Instant.ofEpochMilli(now).atZone(zone).plusHours(1) }
    val time = rememberTimePickerState(start.hour, 0, is24Hour = DateFormat.is24HourFormat(context))
    val sendAt = ScheduledMessages.nextAt(time.hour, time.minute, now, zone)
    val at = Instant.ofEpochMilli(sendAt).atZone(zone)
    val clock = clockFormat(context, "hm").format(at)
    FormSheet(
        title = stringResource(R.string.send_later),
        confirmLabel = stringResource(R.string.send_later_confirm, clock),
        onConfirm = { onPick(PlannedTime.At(sendAt)) },
        onDismiss = onDismiss,
    ) { finish ->
        item(key = "soon") {
            SheetHeading(stringResource(R.string.send_later_soon))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .bleed(SHEET_PADDING)
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = SHEET_PADDING),
            ) {
                SOON_MINUTES.forEach { minutes ->
                    AssistChip(
                        onClick = { finish { onPick(PlannedTime.In(minutes)) } },
                        label = {
                            Text(
                                if (minutes < 60) stringResource(R.string.send_later_in_minutes, minutes)
                                else stringResource(R.string.send_later_in_hours, minutes / 60),
                            )
                        },
                    )
                }
            }
        }
        item(key = "at") {
            SheetHeading(stringResource(R.string.send_later_at))
            // Centred like every other Material time picker.
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                TimeInput(state = time)
                val today = at.toLocalDate() == Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
                Text(
                    stringResource(if (today) R.string.send_later_today else R.string.send_later_tomorrow, clock),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SheetHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(top = 20.dp, bottom = 12.dp).semantics { heading() },
    )
}

/**
 * One planned message above the input: when it goes out, or that it did not. A tap takes it back
 * into the input, or, while something else is typed there, says so in its place for a moment:
 * the snackbar would be under the keyboard. One going out right now can do neither.
 * [removedChannel] names the channel of a failed message that is not one of the chat on screen.
 */
@Composable
internal fun ScheduledBar(
    message: ScheduledMessage,
    canTakeBack: Boolean,
    onTakeBack: () -> Unit,
    onDrop: () -> Unit,
    removedChannel: String? = null,
) {
    var explaining by remember { mutableStateOf(false) }
    if (explaining) {
        LaunchedEffect(Unit) {
            delay(2_500)
            explaining = false
        }
    }
    val blocked = stringResource(R.string.scheduled_edit_blocked)
    val label = when {
        explaining && !canTakeBack -> blocked
        removedChannel != null -> stringResource(R.string.scheduled_failed_in, removedChannel, message.text)
        message.failed -> stringResource(R.string.scheduled_failed, message.text)
        message.sending -> stringResource(R.string.scheduled_sending, message.text)
        else -> stringResource(R.string.scheduled_at, sendTime(message.sendAt), message.text)
    }
    val content = if (message.failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .background(if (message.failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(enabled = !message.sending, onClickLabel = stringResource(R.string.scheduled_edit)) { if (canTakeBack) onTakeBack() else explaining = true }
            .semantics {
                if (!canTakeBack) stateDescription = blocked
                // TalkBack reads the reason out where it appears, as the eye finds it there.
                if (explaining) liveRegion = LiveRegionMode.Polite
            }
            .padding(start = 12.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_schedule_send),
            contentDescription = null,
            tint = if (message.failed) content else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = content,
            // A long channel name would leave no room for the message.
            maxLines = if (removedChannel == null) 1 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onDrop, enabled = !message.sending) {
            if (!message.sending) Icon(Icons.Default.Close, contentDescription = stringResource(R.string.scheduled_drop, message.text), tint = content)
        }
    }
}

/**
 * Above the input while writing a message for later: when it will go out. A tap picks another
 * time, the X makes it a message that goes out right away.
 */
@Composable
internal fun PlannedTimeBar(time: PlannedTime, onChange: () -> Unit, onStop: () -> Unit) {
    val label = when (time) {
        is PlannedTime.In ->
            if (time.minutes < 60) stringResource(R.string.send_later_planned_in_minutes, time.minutes)
            else stringResource(R.string.send_later_planned_in_hours, time.minutes / 60)
        is PlannedTime.At -> stringResource(R.string.send_later_planned_at, plannedClock(time.time))
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        // A card like the reply's, so it reads on top of the chat.
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(onClickLabel = stringResource(R.string.send_later_change), onClick = onChange)
            .padding(start = 12.dp),
    ) {
        Icon(
            painterResource(R.drawable.ic_schedule_send),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        IconButton(onClick = onStop) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.send_later_stop))
        }
    }
}

/** The time alone today, with the date on any other day; to the minute, as it was picked. */
@Composable
private fun plannedClock(sendAt: Long): String {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(sendAt).atZone(zone)
    return clockFormat(context, if (at.toLocalDate() == LocalDate.now(zone)) "hm" else "dMMMhm").format(at)
}

/** The time alone today, with the date on any other day; to the second, as it goes out to the millisecond. */
@Composable
private fun sendTime(sendAt: Long): String {
    val context = LocalContext.current
    val zone = ZoneId.systemDefault()
    val at = Instant.ofEpochMilli(sendAt).atZone(zone)
    return clockFormat(context, if (at.toLocalDate() == LocalDate.now(zone)) "hms" else "dMMMhms").format(at)
}

/** [skeleton] on the 12 or 24 hour clock the phone is set to, like the time picker; its "h" is the hour. */
internal fun clockFormat(context: Context, skeleton: String): DateTimeFormatter {
    val hour = if (DateFormat.is24HourFormat(context)) "H" else "h"
    return DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(Locale.getDefault(), skeleton.replace("h", hour)))
}

private val SOON_MINUTES = listOf(1, 5, 10, 30, 60)

/** FormSheet's side padding. */
private val SHEET_PADDING = 20.dp

/** Spreads into [padding] on both sides, so a row that scrolls runs to the screen's edge instead of being cut short. */
private fun Modifier.bleed(padding: Dp) = layout { measurable, constraints ->
    val extra = padding.roundToPx() * 2
    val placeable = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-extra / 2, 0) }
}
