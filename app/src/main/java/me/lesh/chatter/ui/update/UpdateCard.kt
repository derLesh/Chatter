package me.lesh.chatter.ui.update

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R
import me.lesh.chatter.ui.changelog.ReleaseCard
import me.lesh.chatter.ui.chat.ChatHint
import me.lesh.chatter.ui.chat.openLink
import me.lesh.chatter.update.AvailableUpdate
import me.lesh.chatter.update.openPlayStorePage

/**
 * A newer Chatter is out, shown at the top of the settings. A card instead of a dialog, so it waits
 * until the user has time; the dot on the settings icon points to it. A tap tells what is new.
 */
@Composable
fun UpdateCard(update: AvailableUpdate, onWhatsNew: () -> Unit) {
    val context = LocalContext.current
    CardWithButton(
        detail = stringResource(R.string.update_whats_new, update.version),
        button = stringResource(R.string.download),
        onButton = { download(context, update) },
        onCard = onWhatsNew,
    )
}

/** Like the card for GitHub's release. Play names no version and lists what is new on its own page. */
@Composable
fun PlayUpdateCard(installed: String) = CardWithButton(
    detail = stringResource(R.string.update_installed, installed),
    button = stringResource(R.string.play_update_open),
    onButton = LocalContext.current::openPlayStorePage,
)

private val BUTTON_BESIDE_MIN_WIDTH = 250.dp

/** Over the top of the chat, where it covers no new message. Once closed, the card and its dot still tell. */
@Composable
internal fun PlayUpdateHint(shown: Boolean, onHide: () -> Unit, modifier: Modifier = Modifier) = ChatHint(
    text = if (shown) stringResource(R.string.update_waiting) else null,
    icon = painterResource(R.drawable.ic_download),
    tapLabel = stringResource(R.string.play_update_open),
    closeLabel = stringResource(R.string.play_update_hide),
    onTap = LocalContext.current::openPlayStorePage,
    onClose = onHide,
    modifier = modifier,
    showTapLabel = true,
)

@Composable
private fun CardWithButton(detail: String, button: String, onButton: () -> Unit, onCard: (() -> Unit)? = null) {
    CardSurface(onCard) {
        BoxWithConstraints(Modifier.padding(start = 20.dp, end = 16.dp, top = 12.dp, bottom = 12.dp)) {
            // Large text leaves no room beside the button.
            if (maxWidth < BUTTON_BESIDE_MIN_WIDTH * LocalDensity.current.fontScale) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    TitleAndDetail(detail, tappable = onCard != null, Modifier.fillMaxWidth())
                    CardButton(button, onButton)
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    TitleAndDetail(detail, tappable = onCard != null, Modifier.weight(1f))
                    CardButton(button, onButton)
                }
            }
        }
    }
}

@Composable
private fun CardButton(text: String, onClick: () -> Unit) {
    // With the usual padding, a German title breaks inside a word on the narrowest phones.
    Button(onClick = onClick, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(text) }
}

@Composable
private fun CardSurface(onClick: (() -> Unit)?, content: @Composable () -> Unit) {
    val color = MaterialTheme.colorScheme.secondaryContainer
    val shape = RoundedCornerShape(24.dp)
    if (onClick == null) {
        Surface(Modifier.fillMaxWidth(), shape, color, content = content)
    } else {
        Surface(onClick, Modifier.fillMaxWidth(), shape = shape, color = color, content = content)
    }
}

@Composable
private fun TitleAndDetail(detail: String, tappable: Boolean, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(painterResource(R.drawable.ic_download), contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(stringResource(R.string.update_waiting), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = if (tappable) MaterialTheme.colorScheme.primary else Color.Unspecified,
                fontWeight = if (tappable) FontWeight.Bold else null,
            )
        }
    }
}

/** What the new version changes and how to install it. Opened from [UpdateCard]. */
@Composable
fun UpdatePage(update: AvailableUpdate) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(onClick = { download(context, update) }, modifier = Modifier.fillMaxWidth()) {
            Icon(painterResource(R.drawable.ic_download), contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
            Spacer(Modifier.width(ButtonDefaults.IconSpacing))
            Text(stringResource(R.string.update_download_version, update.version))
        }
        // Reassures users new to sideloaded updates that their settings stay.
        Text(
            stringResource(R.string.update_download_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
    update.release()?.let { ReleaseCard(it) }
}

/**
 * Hands the APK to the browser, which downloads it and offers to install it, so the app needs no
 * install permission.
 */
private fun download(context: Context, update: AvailableUpdate) {
    context.openLink(update.url)
}
