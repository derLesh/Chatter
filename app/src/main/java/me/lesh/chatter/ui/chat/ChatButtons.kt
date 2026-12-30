package me.lesh.chatter.ui.chat

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Badge
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.ui.channels.formatCount

/**
 * The buttons over the bottom of the chat: back to the newest message in the middle, the missed
 * mentions at the end. That one keeps its place when the other appears, which the first tap on it
 * causes, so the next tap lands on it again.
 */
@Composable
internal fun ChatButtons(
    leftNewest: Boolean,
    newMessages: Int,
    onNewest: () -> Unit,
    missedMentions: Int,
    onMissedMention: () -> Unit,
) {
    // A mention that arrives at the bottom counts as missed until it is drawn a moment later.
    var missed by remember { mutableIntStateOf(0) }
    LaunchedEffect(missedMentions) {
        if (missedMentions > missed) delay(DRAWN_BY_MS)
        missed = missedMentions
    }
    // Kept while the button leaves.
    var lastMissed by remember { mutableIntStateOf(0) }
    if (missed > 0) lastMissed = missed

    val newest = remember { MutableTransitionState(false) }.apply { targetState = leftNewest }
    val mentions = remember { MutableTransitionState(false) }.apply { targetState = missed > 0 }
    // Without a button the pills above take its place.
    if (newest.isGone && mentions.isGone) return
    Layout(
        modifier = Modifier.padding(horizontal = 16.dp),
        content = {
            Box { ChatButton(newest) { NewMessagesButton(newMessages, onNewest) } }
            Box { ChatButton(mentions) { MissedMentionsButton(lastMissed, onMissedMention) } }
        },
    ) { (newestButton, mentionsButton), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = mentionsButton.measure(loose)
        val middle = newestButton.measure(loose)
        val gap = 12.dp.roundToPx()
        val room = if (end.width == 0) constraints.maxWidth else constraints.maxWidth - end.width - gap
        val centered = (constraints.maxWidth - middle.width) / 2
        if (middle.width <= room) {
            val height = maxOf(end.height, middle.height)
            layout(constraints.maxWidth, height) {
                middle.placeRelative(minOf(centered, room - middle.width), height - middle.height)
                end.placeRelative(constraints.maxWidth - end.width, height - end.height)
            }
        } else {
            // With very large text one above the other: squeezed in beside it, the text would be cut off.
            layout(constraints.maxWidth, middle.height + gap + end.height) {
                middle.placeRelative(centered, 0)
                end.placeRelative(constraints.maxWidth - end.width, middle.height + gap)
            }
        }
    }
}

private const val DRAWN_BY_MS = 300L

private val MutableTransitionState<Boolean>.isGone get() = isIdle && !currentState

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ChatButton(visible: MutableTransitionState<Boolean>, button: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visibleState = visible,
        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
        exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
    ) { button() }
}

@Composable
private fun newMessagesText(count: Int): String =
    if (count > 0) pluralStringResource(R.plurals.new_messages_count, count, formatCount(count)) else stringResource(R.string.more_messages)

/** [count], changing at once after a pause but no more than every few seconds: a screen reader can read out each change. */
@Composable
private fun rarely(count: Int): Int {
    val newest by rememberUpdatedState(count)
    var shown by remember { mutableIntStateOf(count) }
    LaunchedEffect(Unit) {
        snapshotFlow { newest }.collect {
            // What it began with is no change, and the first message is said at once.
            if (it == shown) return@collect
            shown = it
            delay(SPOKEN_EVERY_MS)
        }
    }
    return shown
}

private const val SPOKEN_EVERY_MS = 10_000L

/** Back to the newest message. Counts what arrived since the user left it, growing with the number. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun NewMessagesButton(count: Int, onClick: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    ExtendedFloatingActionButton(
        onClick = onClick,
        // The button keeps its text from screen readers.
        icon = { Icon(Icons.Default.KeyboardArrowDown, contentDescription = newMessagesText(rarely(count))) },
        text = {
            // The new number rolls in from below, like a counter.
            AnimatedContent(
                targetState = count,
                transitionSpec = {
                    (slideInVertically(motion.fastSpatialSpec()) { it } + fadeIn(motion.fastEffectsSpec()))
                        .togetherWith(slideOutVertically(motion.fastSpatialSpec()) { -it } + fadeOut(motion.fastEffectsSpec()))
                        .using(SizeTransform(clip = false) { _, _ -> motion.fastSpatialSpec() })
                },
                label = "new-messages",
            ) { n ->
                Text(newMessagesText(n))
            }
        },
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary,
    )
}

/** Goes through the [count] mentions that were never on screen, the oldest first. */
@Composable
private fun MissedMentionsButton(count: Int, onClick: () -> Unit) {
    Box {
        FloatingActionButton(onClick = onClick, shape = CircleShape) {
            Icon(
                ImageVector.vectorResource(R.drawable.ic_alternate_email),
                contentDescription = pluralStringResource(R.plurals.missed_mentions_open, count, formatCount(count)),
            )
        }
        // Unlike in a BadgedBox it grows inwards and up: the edge of the screen is right beside the button,
        // and large text would cover the icon.
        Badge(
            Modifier
                .align(Alignment.TopEnd)
                .layout { measurable, constraints ->
                    val number = measurable.measure(constraints)
                    val onTheButton = 12.dp.roundToPx()
                    layout(number.width, onTheButton) { number.place(0, onTheButton - number.height) }
                }
                // The button's own label says the number.
                .clearAndSetSemantics {},
        ) { Text(formatCount(count)) }
    }
}
