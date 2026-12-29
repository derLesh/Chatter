package me.lesh.chatter.ui.pill

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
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
        Pill(
            content = PillContent.filled(raid.target, PillTone.Plain) { resources.getString(R.string.raid_offer, raid.from, it) },
            modifier = Modifier.padding(horizontal = 16.dp).semantics { liveRegion = LiveRegionMode.Polite },
            action = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // A new channel stays in the list and connected, so the button says which it is.
                    TextButton(onClick = onGoAlong) { Text(stringResource(if (raid.targetInList) R.string.open else R.string.add)) }
                    IconButton(onClick = onClose) {
                        Icon(Icons.Default.Close, stringResource(R.string.raid_offer_close), modifier = Modifier.size(18.dp))
                    }
                }
            },
        )
    }
}
