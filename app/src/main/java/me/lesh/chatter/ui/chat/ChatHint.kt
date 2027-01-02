package me.lesh.chatter.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R
import me.lesh.chatter.ui.pill.PillMaxWidth

/**
 * Over the top of the chat: something a tap goes to and the cross ends. Hidden while [text] is null.
 * With [showTapLabel] it also says what a tap does, for a hint that could pass for a mere notice.
 */
@Composable
internal fun ChatHint(
    text: String?,
    icon: Painter,
    tapLabel: String,
    closeLabel: String,
    onTap: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    showTapLabel: Boolean = false,
) {
    // Kept while the hint slides away.
    var shown by remember { mutableStateOf("") }
    text?.let { shown = it }
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn() + slideInVertically { -it },
        exit = fadeOut() + slideOutVertically { -it },
        modifier = modifier,
    ) {
        Surface(
            onClick = onTap,
            shape = CircleShape,
            color = MaterialTheme.colorScheme.secondaryContainer,
            shadowElevation = 3.dp,
            modifier = Modifier
                .padding(top = 8.dp, start = 16.dp, end = 16.dp)
                .widthIn(max = if (showTapLabel) PillMaxWidth else 280.dp)
                // The text alone would not say what a tap does.
                .semantics { onClick(label = tapLabel) { onTap(); true } },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 14.dp)) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    shown,
                    style = MaterialTheme.typography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showTapLabel) {
                    Text(
                        tapLabel,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                        // A screen reader already gets it as the name of the tap.
                        modifier = Modifier.padding(start = 16.dp).clearAndSetSemantics {},
                    )
                }
                IconButton(onClick = onClose) {
                    Icon(Icons.Default.Close, closeLabel, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

/** Offers a message whose [pictures] made way for a chat asked for from outside; hidden with none. */
@Composable
internal fun KeptPicturesHint(pictures: Int, onGoOn: () -> Unit, onDiscard: () -> Unit, modifier: Modifier = Modifier) = ChatHint(
    text = if (pictures > 0) pluralStringResource(R.plurals.picture_unsent, pictures, pictures) else null,
    icon = painterResource(R.drawable.ic_image),
    tapLabel = stringResource(R.string.picture_unsent_go_on),
    closeLabel = pluralStringResource(R.plurals.picture_unsent_discard, pictures),
    onTap = onGoOn,
    onClose = onDiscard,
    modifier = modifier,
)
