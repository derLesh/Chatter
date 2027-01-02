package me.lesh.chatter.ui.pill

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
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
        val resources = LocalResources.current
        PillSurface(Modifier.padding(horizontal = 16.dp).widthIn(max = PillMaxWidth)) {
            OfferLayout(
                text = {
                    PillText(
                        PillContent.filled(raid.target, PillTone.Plain) { resources.getString(R.string.raid_offer, raid.from, it) },
                        // Only the text, or a screen reader would read the buttons out with it.
                        Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                },
                action = { GoAlongButton(raid, onGoAlong) },
                close = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, stringResource(R.string.raid_offer_close), modifier = Modifier.size(18.dp))
                    }
                },
            )
        }
    }
}

/** A new channel stays in the list and connected, so the button says whether it adds one or only switches. */
@Composable
private fun GoAlongButton(raid: RaidOffer, onClick: () -> Unit) {
    val spoken = stringResource(if (raid.targetInList) R.string.raid_offer_open else R.string.add_channel_named, raid.target)
    Button(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
        modifier = Modifier.heightIn(min = 36.dp).semantics { contentDescription = spoken },
    ) {
        Text(stringResource(if (raid.targetInList) R.string.open else R.string.add))
    }
}

/** All in one row if the text fits on one line there. If not, [action] goes below, which leaves the text nearly the whole width. */
@Composable
private fun OfferLayout(text: @Composable () -> Unit, action: @Composable () -> Unit, close: @Composable () -> Unit) {
    Layout(contents = listOf(text, action, close)) { (texts, actions, closes), constraints ->
        val start = 16.dp.roundToPx()
        val gap = 12.dp.roundToPx()
        val end = 4.dp.roundToPx()
        val bottom = 8.dp.roundToPx()
        val loose = Constraints(maxWidth = constraints.maxWidth)
        val cross = closes.single().measure(loose)
        val button = actions.single().measure(loose.copy(maxWidth = constraints.maxWidth - 2 * gap))
        val textRoom = constraints.maxWidth - start - cross.width - end
        val oneRowRoom = textRoom - gap - button.width
        val oneRow = texts.single().maxIntrinsicWidth(Constraints.Infinity) <= oneRowRoom
        val message = texts.single().measure(loose.copy(maxWidth = if (oneRow) oneRowRoom else textRoom))

        val textRow = maxOf(message.height, cross.height, if (oneRow) button.height else 0)
        // Into the room the text keeps free below itself, or the button would hang too low.
        val below = textRow - end
        val width = if (oneRow) start + message.width + gap + button.width + cross.width + end else constraints.maxWidth
        layout(width, if (oneRow) textRow else below + button.height + bottom) {
            message.placeRelative(start, (textRow - message.height) / 2)
            cross.placeRelative(width - end - cross.width, if (oneRow) (textRow - cross.height) / 2 else 0)
            if (oneRow) {
                button.placeRelative(start + message.width + gap, (textRow - button.height) / 2)
            } else {
                button.placeRelative(width - gap - button.width, below)
            }
        }
    }
}
