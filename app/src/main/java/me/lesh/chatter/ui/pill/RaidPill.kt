package me.lesh.chatter.ui.pill

import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R

/** The channels of a raid by the names they are shown under; [targetInList]: the target is open already. */
@Immutable
data class RaidOffer(val from: String, val target: String, val targetInList: Boolean)

/** Over the chat of a channel that raids another one: who raids whom, with a way there. Hidden without an [offer]. */
@Composable
fun RaidPill(offer: RaidOffer?, onGoAlong: () -> Unit, onClose: () -> Unit, modifier: Modifier = Modifier) {
    // Kept while the pill slides away.
    var shown by remember { mutableStateOf(offer) }
    offer?.let { shown = it }
    AnimatedVisibility(
        visible = offer != null,
        enter = fadeIn() + slideInVertically { it },
        exit = fadeOut() + slideOutVertically { it },
        modifier = modifier,
    ) {
        val raid = shown ?: return@AnimatedVisibility
        PillSurface(Modifier.padding(horizontal = 16.dp).widthIn(max = PillMaxWidth)) {
            OneLine(
                text = { OfferText(raid, R.string.raid_offer, raid.from) },
                shortText = { OfferText(raid, R.string.raid_offer_short) },
                button = { GoAlongButton(raid, onGoAlong) },
                iconButton = { GoAlongIconButton(raid, onGoAlong) },
                close = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, stringResource(R.string.raid_offer_close), modifier = Modifier.size(18.dp))
                    }
                },
            )
        }
    }
}

/** [text] with [before] and then the target filled in. */
@Composable
private fun OfferText(raid: RaidOffer, @StringRes text: Int, vararg before: String) {
    val resources = LocalResources.current
    val content = PillContent.filled(raid.target, PillTone.Plain) { resources.getString(text, *before, it) }
    val spoken = stringResource(R.string.raid_offer, raid.from, raid.target)
    Text(
        highlighted(content.text, content.highlight),
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        // Only on the text, or a screen reader would read the buttons out with it.
        modifier = Modifier.semantics {
            contentDescription = spoken
            liveRegion = LiveRegionMode.Polite
        },
    )
}

/** A new channel stays in the list and connected, so the button says whether it adds one or only switches. */
@Composable
private fun GoAlongButton(raid: RaidOffer, onClick: () -> Unit) {
    val spoken = spokenAction(raid)
    Button(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        modifier = Modifier.heightIn(min = 36.dp).semantics { contentDescription = spoken },
    ) {
        Text(stringResource(if (raid.targetInList) R.string.open else R.string.add), maxLines = 1)
    }
}

@Composable
private fun GoAlongIconButton(raid: RaidOffer, onClick: () -> Unit) {
    FilledIconButton(onClick = onClick, modifier = Modifier.size(36.dp)) {
        Icon(
            if (raid.targetInList) Icons.AutoMirrored.Filled.ArrowForward else Icons.Default.Add,
            spokenAction(raid),
            modifier = Modifier.size(20.dp),
        )
    }
}

@Composable
private fun spokenAction(raid: RaidOffer): String =
    stringResource(if (raid.targetInList) R.string.raid_offer_open else R.string.add_channel_named, raid.target)

/**
 * Keeps the pill on one line. Where the text does not fit, [shortText] leaves out the raiding channel,
 * whose chat is open anyway. Where that does not fit either, [iconButton] leaves it more room.
 */
@Composable
private fun OneLine(
    text: @Composable () -> Unit,
    shortText: @Composable () -> Unit,
    button: @Composable () -> Unit,
    iconButton: @Composable () -> Unit,
    close: @Composable () -> Unit,
) {
    Layout(contents = listOf(text, shortText, button, iconButton, close)) { (texts, shortTexts, buttons, iconButtons, closes), constraints ->
        val start = 16.dp.roundToPx()
        val gap = 12.dp.roundToPx()
        val end = 4.dp.roundToPx()
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val cross = closes.single().measure(loose)
        val labelled = buttons.single().measure(loose)
        val room = constraints.maxWidth - start - gap - cross.width - end
        fun Measurable.fitsBeside(neighbor: Placeable) = maxIntrinsicWidth(Constraints.Infinity) <= room - neighbor.width

        val shown = texts.single().takeIf { it.fitsBeside(labelled) } ?: shortTexts.single()
        val action = if (shown.fitsBeside(labelled)) labelled else iconButtons.single().measure(loose)
        val message = shown.measure(Constraints(maxWidth = (room - action.width).coerceAtLeast(0)))

        val height = maxOf(message.height, action.height, cross.height)
        layout(start + message.width + gap + action.width + cross.width + end, height) {
            message.placeRelative(start, (height - message.height) / 2)
            action.placeRelative(start + message.width + gap, (height - action.height) / 2)
            cross.placeRelative(start + message.width + gap + action.width, (height - cross.height) / 2)
        }
    }
}
