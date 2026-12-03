package me.lesh.chatter.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.lesh.chatter.R

/** Marks a feature that is not finished, wherever it shows up. */
@Composable
fun BetaBadge(modifier: Modifier = Modifier) =
    TitleBadge(R.string.beta, MaterialTheme.colorScheme.tertiary, MaterialTheme.colorScheme.onTertiary, modifier)

/** Marks a settings category that came with an update and was not opened yet. */
@Composable
fun NewBadge(modifier: Modifier = Modifier) =
    TitleBadge(R.string.badge_new, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, modifier)

@Composable
private fun TitleBadge(text: Int, container: Color, content: Color, modifier: Modifier) {
    Surface(shape = CircleShape, color = container, contentColor = content, modifier = modifier) {
        Text(
            stringResource(text).uppercase(),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp),
        )
    }
}

/** The title of a settings row with a [badge] after it. */
@Composable
fun BadgedTitle(title: String, fontWeight: FontWeight? = null, badge: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        // A long title wraps instead of squeezing the badge into a column of letters.
        Text(title, Modifier.weight(1f, fill = false), fontWeight = fontWeight)
        Spacer(Modifier.width(8.dp))
        badge()
    }
}
