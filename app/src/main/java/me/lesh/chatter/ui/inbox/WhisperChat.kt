package me.lesh.chatter.ui.inbox

import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import me.lesh.chatter.R
import me.lesh.chatter.chat.InboxWhisper
import me.lesh.chatter.chat.Segment
import me.lesh.chatter.ui.chat.ChatStyle
import me.lesh.chatter.ui.chat.MessageText
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.pill.MessagePillHost
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import me.lesh.chatter.ui.theme.isAppInDarkTheme

/** Who a whisper conversation is with; enough to open one before anything was exchanged. */
data class WhisperTarget(val login: String, val userId: String?, val displayName: String)

/**
 * One whisper conversation, laid out like a messaging app: their whispers on the left, the user's
 * on the right, the newest at the bottom beside the [input], which gets the background to sit on.
 * Twitch keeps no whisper history to load, so it holds what Chatter received and sent. Their
 * picture and name on top open their user card through [onOpenUser]. [jumpTo] is the id of a
 * whisper to scroll to and flash, as one the search found; [onJumped] follows once it did.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WhisperChat(
    name: String,
    nameColor: Color,
    pictureUrl: String?,
    imageLoader: ImageLoader,
    /** Newest first. */
    messages: List<InboxWhisper>,
    /** The text of [messages] with its emotes, by id; one not drawn yet shows as plain text. */
    drawn: Map<String, List<Segment>>,
    style: ChatStyle,
    snackbar: SnackbarHostState,
    jumpTo: String?,
    onJumped: () -> Unit,
    onBack: () -> Unit,
    onOpenUser: () -> Unit,
    onDelete: () -> Unit,
    input: @Composable (background: Color) -> Unit,
) {
    var deleting by rememberSaveable { mutableStateOf(false) }
    val background = chatBackground()
    Scaffold(
        containerColor = background,
        snackbarHost = { MessagePillHost(snackbar) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = background),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .clip(RoundedCornerShape(24.dp))
                            .clickable(onClickLabel = stringResource(R.string.tap_action_user_card), onClick = onOpenUser)
                            .padding(4.dp),
                    ) {
                        PersonAvatar(name, nameColor, pictureUrl, imageLoader, size = 36.dp)
                        Text(
                            name,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 12.dp, end = 8.dp),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back))
                    }
                },
                actions = {
                    if (messages.isNotEmpty()) {
                        IconButton(onClick = { deleting = true }) {
                            Icon(Icons.Outlined.Delete, stringResource(R.string.whisper_delete))
                        }
                    }
                },
            )
        },
        bottomBar = { input(background) },
    ) { padding ->
        if (messages.isEmpty()) {
            Box(Modifier.padding(padding)) {
                EmptyTab(
                    title = stringResource(R.string.whisper_chat_empty, name),
                    hint = stringResource(R.string.whisper_chat_empty_hint),
                ) { PersonAvatar(name, nameColor, pictureUrl, imageLoader, size = EMPTY_PICTURE_SIZE) }
            }
        } else {
            Bubbles(messages, drawn, style, imageLoader, jumpTo, onJumped, Modifier.padding(padding))
        }
    }

    if (deleting) {
        FormSheet(
            title = stringResource(R.string.whisper_delete_title, name),
            text = stringResource(R.string.inbox_clear_text),
            confirmLabel = stringResource(R.string.inbox_clear_confirm),
            onConfirm = onDelete,
            onDismiss = { deleting = false },
            destructive = true,
        )
    }
}

/**
 * The messages from the bottom up. Whispers from one side within a few minutes form a group: they
 * sit close, round off only on the outside and show the time once, under the last one.
 */
@Composable
private fun Bubbles(
    messages: List<InboxWhisper>,
    drawn: Map<String, List<Segment>>,
    style: ChatStyle,
    imageLoader: ImageLoader,
    jumpTo: String?,
    onJumped: () -> Unit,
    modifier: Modifier,
) {
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var flashing by remember { mutableStateOf<String?>(null) }
    val flash = remember { Animatable(0f) }
    val currentOnJumped by rememberUpdatedState(onJumped)
    LaunchedEffect(jumpTo) {
        val target = jumpTo ?: return@LaunchedEffect
        val index = messages.indexOfFirst { it.id == target }
        currentOnJumped()
        if (index < 0) return@LaunchedEffect
        // reverseLayout puts the target at the bottom; half a screen back puts it in the middle.
        list.scrollToItem(index)
        val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == index }?.size ?: 0
        list.scrollBy(-((list.layoutInfo.viewportSize.height - row) / 2).coerceAtLeast(0).toFloat())
        // Its own coroutine: clearing jumpTo restarts this effect, which must not cut the flash short.
        scope.launch {
            flashing = target
            flash.snapTo(0f)
            flash.animateTo(1f, tween(FLASH_IN_MS))
            flash.animateTo(0f, tween(FLASH_OUT_MS))
            flashing = null
        }
    }
    val flashColor = style.mentionBackground.copy(alpha = FLASH_ALPHA)
    val zone = remember { ZoneId.systemDefault() }
    val today = LocalDate.now(zone)
    fun dayOf(w: InboxWhisper) = Instant.ofEpochMilli(w.timestamp).atZone(zone).toLocalDate()
    fun joined(older: InboxWhisper?, newer: InboxWhisper?) = older != null && newer != null &&
        older.outgoing == newer.outgoing && dayOf(older) == dayOf(newer) &&
        newer.timestamp - older.timestamp < GROUP_GAP_MS

    LazyColumn(
        state = list,
        reverseLayout = true,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
        modifier = modifier.fillMaxSize(),
    ) {
        itemsIndexed(messages, key = { _, w -> w.id }) { i, whisper ->
            val newer = messages.getOrNull(i - 1)
            val older = messages.getOrNull(i + 1)
            val firstOfDay = older == null || dayOf(older) != dayOf(whisper)
            val joinsOlder = joined(older, whisper)
            val joinsNewer = joined(whisper, newer)
            Column(
                Modifier
                    .animateItem()
                    .padding(top = if (joinsOlder) 2.dp else 10.dp)
                    .then(
                        if (whisper.id == flashing) Modifier.drawBehind { drawRoundRect(flashColor, cornerRadius = CornerRadius(12.dp.toPx()), alpha = flash.value) }
                        else Modifier,
                    ),
            ) {
                if (firstOfDay) {
                    Text(
                        dayLabel(dayOf(whisper), today),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 12.dp),
                    )
                }
                Bubble(whisper, drawn[whisper.id], style, imageLoader, joinsOlder = joinsOlder, joinsNewer = joinsNewer)
            }
        }
        // Last in a reversed list, so it sits above the oldest whisper.
        item(key = "history-note", contentType = "note") {
            WhisperHistoryNote(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp))
        }
    }
}

/** Twitch keeps no whisper history, so a conversation can miss what came while Chatter was offline. */
@Composable
internal fun WhisperHistoryNote(modifier: Modifier = Modifier) {
    Row(
        horizontalArrangement = Arrangement.Center,
        modifier = modifier.padding(horizontal = 16.dp),
    ) {
        Icon(
            Icons.Outlined.Info,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 1.dp, end = 8.dp).size(16.dp),
        )
        Text(
            stringResource(R.string.whisper_history_note),
            style = MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Paragraph),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = 320.dp),
        )
    }
}

@Composable
private fun Bubble(
    whisper: InboxWhisper,
    segments: List<Segment>?,
    style: ChatStyle,
    imageLoader: ImageLoader,
    joinsOlder: Boolean,
    joinsNewer: Boolean,
) {
    val mine = whisper.outgoing
    val colors = MaterialTheme.colorScheme
    val top = if (joinsOlder) JOINED_CORNER else BUBBLE_CORNER
    val bottom = if (joinsNewer) JOINED_CORNER else BUBBLE_CORNER
    // Only the corners on the sender's side join up, like in a messaging app.
    val shape = if (mine) {
        RoundedCornerShape(topStart = BUBBLE_CORNER, topEnd = top, bottomEnd = bottom, bottomStart = BUBBLE_CORNER)
    } else {
        RoundedCornerShape(topStart = top, topEnd = BUBBLE_CORNER, bottomEnd = BUBBLE_CORNER, bottomStart = bottom)
    }
    val context = LocalContext.current
    Column(
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = if (mine) BUBBLE_INSET else 0.dp, end = if (mine) 0.dp else BUBBLE_INSET),
    ) {
        Surface(color = if (mine) ownBubbleColor() else colors.surfaceContainerHighest, shape = shape) {
            val textColor = if (mine) colors.onPrimaryContainer else colors.onSurface
            val padding = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
            if (segments == null) {
                Text(whisper.text, style = MaterialTheme.typography.bodyLarge, color = textColor, modifier = padding)
            } else {
                MessageText(segments, style, imageLoader, MaterialTheme.typography.bodyLarge, textColor, padding)
            }
        }
        if (!joinsNewer) {
            Text(
                remember(whisper.timestamp) { DateFormat.getTimeFormat(context).format(Date(whisper.timestamp)) },
                style = MaterialTheme.typography.labelSmall,
                color = colors.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, start = 6.dp, end = 6.dp),
            )
        }
    }
}

/**
 * White in light themes, where the grey of their bubbles would hardly stand off the usual light
 * grey; the usual background in dark ones, pure black included.
 */
@Composable
private fun chatBackground(): Color =
    if (isAppInDarkTheme()) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerLowest

/** In light themes the accent container is a loud cyan or pink next to the greys, so it is toned down. */
@Composable
private fun ownBubbleColor(): Color {
    val colors = MaterialTheme.colorScheme
    return if (isAppInDarkTheme()) colors.primaryContainer else lerp(colors.surfaceContainerHighest, colors.primaryContainer, 0.6f)
}

private const val FLASH_IN_MS = 150
private const val FLASH_OUT_MS = 1_200
private const val FLASH_ALPHA = 0.5f

/** Longer apart than this, two whispers from one side start a new group. */
private const val GROUP_GAP_MS = 5 * 60_000L
private val BUBBLE_CORNER = 20.dp
private val JOINED_CORNER = 4.dp

/** Room left on the other side, so a long whisper still reads as one side's. */
private val BUBBLE_INSET = 56.dp
