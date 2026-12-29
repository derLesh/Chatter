package me.lesh.chatter.ui.channels

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.ImageLoader
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.ui.ChannelActions
import me.lesh.chatter.ui.theme.LiveRed

/** The chat window while no channel is open: the way to add one, and a few followed channels to start with. */
@Composable
internal fun NoChannels(
    followed: FollowedChannelOffers,
    actions: ChannelActions,
    imageLoader: ImageLoader,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(followed, lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) { followed.keepOffering() }
    }
    val offers by followed.offers.collectAsStateWithLifecycle()
    val selected by followed.selectedLogins.collectAsStateWithLifecycle()
    NoChannelsContent(
        offers = offers,
        selected = selected,
        imageLoader = imageLoader,
        onAdd = onAdd,
        onAddOffer = { actions.add(it.channel.login, it.channel) },
        onToggle = { followed.toggle(it.channel.login) },
        onAddSelected = { actions.addAll(followed.selectedChannels()) },
        modifier = modifier,
    )
}

/**
 * The [offers] never move what was there before them: they come below it, or next to it in a window
 * too low for both, where the place for them is kept while they load.
 */
@Composable
internal fun NoChannelsContent(
    offers: List<ChannelOffer>?,
    selected: Set<String>,
    imageLoader: ImageLoader,
    onAdd: () -> Unit,
    onAddOffer: (ChannelOffer) -> Unit,
    onToggle: (ChannelOffer) -> Unit,
    onAddSelected: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val intro = @Composable { Intro(selected.size, onAdd, onAddSelected) }
    val list = @Composable {
        AnimatedVisibility(visible = !offers.isNullOrEmpty(), enter = fadeIn(), exit = ExitTransition.None) {
            Offers(offers.orEmpty(), selected, imageLoader, onAddOffer, onToggle)
        }
    }
    BoxWithConstraints(modifier) {
        val sideBySide = offers?.isEmpty() != true && maxHeight < 480.dp && maxWidth >= 600.dp
        if (sideBySide) Row(Modifier.fillMaxSize()) {
            CenteredPane(Modifier.weight(1f)) { intro() }
            CenteredPane(Modifier.weight(1f)) { list() }
        } else CenteredWithMoreBelow(maxHeight, Modifier.fillMaxSize().verticalScroll(rememberScrollState()), centered = intro) {
            // Room to scroll the last one out from under the pill that offers to undo a removal.
            Box(Modifier.padding(bottom = 64.dp)) { list() }
        }
    }
}

@Composable
private fun CenteredPane(modifier: Modifier, content: @Composable () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = modifier.fillMaxHeight().verticalScroll(rememberScrollState()),
    ) { content() }
}

/** Keeps [centered] in the middle of [windowHeight] however much there is [below] it. */
@Composable
private fun CenteredWithMoreBelow(
    windowHeight: Dp,
    modifier: Modifier,
    centered: @Composable () -> Unit,
    below: @Composable () -> Unit,
) {
    Layout(content = {
        Box { centered() }
        Box { below() }
    }, modifier = modifier) { (first, second), constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val middle = first.measure(loose)
        val rest = second.measure(loose)
        val height = windowHeight.roundToPx()
        val top = ((height - middle.height) / 2).coerceAtLeast(0)
        layout(constraints.maxWidth, maxOf(height, top + middle.height + rest.height)) {
            middle.place((constraints.maxWidth - middle.width) / 2, top)
            rest.place((constraints.maxWidth - rest.width) / 2, top + middle.height)
        }
    }
}

@Composable
private fun Intro(selectedCount: Int, onAdd: () -> Unit, onAddSelected: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
        Text(stringResource(R.string.no_channels_title), textAlign = TextAlign.Center, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.no_channels_text),
            textAlign = TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = if (selectedCount == 0) onAdd else onAddSelected,
            // So TalkBack says it when a tick further down changes what the button does.
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                if (selectedCount == 0) stringResource(R.string.add_channel)
                else pluralStringResource(R.plurals.no_channels_add_selected, selectedCount, selectedCount),
            )
        }
    }
}

@Composable
private fun Offers(
    offers: List<ChannelOffer>,
    selected: Set<String>,
    imageLoader: ImageLoader,
    onAdd: (ChannelOffer) -> Unit,
    onToggle: (ChannelOffer) -> Unit,
) {
    Column(Modifier.widthIn(max = 400.dp).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            stringResource(R.string.no_channels_followed),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp).semantics { heading() },
        )
        for (offer in offers) OfferRow(
            offer,
            selected = offer.channel.login in selected,
            // Once one is ticked, a tap that opened another right away would lose the ticks.
            selecting = selected.isNotEmpty(),
            imageLoader,
            onAdd = { onAdd(offer) },
            onToggle = { onToggle(offer) },
        )
    }
}

@Composable
private fun OfferRow(
    offer: ChannelOffer,
    selected: Boolean,
    selecting: Boolean,
    imageLoader: ImageLoader,
    onAdd: () -> Unit,
    onToggle: () -> Unit,
) {
    val channel = offer.channel
    val select = stringResource(R.string.no_channels_select, channel.displayName)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(12.dp))
                .then(
                    if (selecting) Modifier.toggleable(selected, role = Role.Checkbox, onValueChange = { onToggle() })
                    else Modifier.clickable(onClickLabel = stringResource(R.string.add_channel_named, channel.displayName), onClick = onAdd),
                )
                .heightIn(min = 60.dp)
                .padding(horizontal = 12.dp, vertical = 8.dp),
        ) {
            ChannelAvatar(ChannelInfo(channel.login, avatarUrl = channel.thumbnailUrl, isLive = channel.isLive), imageLoader, 40.dp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(channel.displayName, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (channel.isLive) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.live), color = LiveRed, style = MaterialTheme.typography.labelMedium)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        offer.category,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Checkbox(checked = selected, onCheckedChange = { onToggle() }, modifier = Modifier.semantics { contentDescription = select })
    }
}
