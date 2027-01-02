package me.lesh.chatter.ui.chat

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.lesh.chatter.R
import me.lesh.chatter.chat.AutoModHold
import me.lesh.chatter.eventsub.HoldReason

/** The mark over a message AutoMod holds: why, while it is open; who decided, once it is not. */
@Composable
internal fun AutoModMark(hold: AutoModHold, style: ChatStyle, rowStyle: ChatStyle) {
    LineMark(R.drawable.ic_shield, autoModText(hold), if (hold.undecided) rowStyle.warning else style.secondaryText, style)
}

/** A line over a message that says what is special about it. */
@Composable
internal fun LineMark(icon: Int, text: String, color: Color, style: ChatStyle) {
    val labelSize = (style.fontSize - 2).sp
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(
            ImageVector.vectorResource(icon),
            contentDescription = null,
            tint = color,
            modifier = Modifier.size(with(LocalDensity.current) { labelSize.toDp() }),
        )
        Text(
            text = text,
            color = color,
            fontSize = labelSize,
            fontWeight = FontWeight.Medium,
        )
    }
}

/** Deny and allow, under a held message that is still open. */
@Composable
internal fun AutoModButtons(modifier: Modifier = Modifier, onDecide: (allow: Boolean) -> Unit) {
    ConnectedButtons(
        listOf(
            ButtonAction(R.string.automod_deny, danger = true) { onDecide(false) },
            ButtonAction(R.string.automod_allow) { onDecide(true) },
        ),
        tonal = true,
        compact = true,
        modifier = modifier.padding(top = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun autoModText(hold: AutoModHold): String {
    val by = hold.decidedBy
    return when (hold.state) {
        AutoModHold.State.Pending, AutoModHold.State.Deciding -> heldText(hold.reason)
        AutoModHold.State.Allowed -> if (by != null) stringResource(R.string.automod_allowed_by, by) else stringResource(R.string.automod_allowed)
        AutoModHold.State.Denied -> if (by != null) stringResource(R.string.automod_denied_by, by) else stringResource(R.string.automod_denied)
        AutoModHold.State.Expired -> stringResource(R.string.automod_expired)
    }
}

@Composable
private fun heldText(reason: HoldReason): String {
    val why = when (reason) {
        HoldReason.BlockedTerm -> stringResource(R.string.automod_blocked_term)
        HoldReason.BlockedLink -> stringResource(R.string.automod_blocked_link)
        is HoldReason.AutoMod -> categoryText(reason)
        HoldReason.Other -> return stringResource(R.string.automod_holds_message)
    }
    return stringResource(R.string.automod_holds, why)
}

@Composable
private fun categoryText(reason: HoldReason.AutoMod): String {
    val category = AUTOMOD_CATEGORIES[reason.category]?.let { stringResource(it) }
        ?: reason.category.replace('_', ' ')
    return severityText(reason.level)?.let { stringResource(it, category) } ?: category
}

/** In words, as Twitch counts down: level 1 is worse than level 4. */
@StringRes
internal fun severityText(level: Int): Int? = when (level) {
    1 -> R.string.automod_severity_very_high
    2 -> R.string.automod_severity_high
    3 -> R.string.automod_severity_medium
    4 -> R.string.automod_severity_low
    else -> null
}

/** Twitch's AutoMod categories; it has named some of them in two ways. */
private val AUTOMOD_CATEGORIES = mapOf(
    "aggressive" to R.string.automod_aggression,
    "aggression" to R.string.automod_aggression,
    "bullying" to R.string.automod_bullying,
    "disability" to R.string.automod_disability,
    "sexuality" to R.string.automod_sexuality,
    "sexuality_sex_or_gender" to R.string.automod_sexuality,
    "misogyny" to R.string.automod_misogyny,
    "race_ethnicity_or_religion" to R.string.automod_race,
    "racism" to R.string.automod_race,
    "sex_based_terms" to R.string.automod_sex_terms,
    "swearing" to R.string.automod_swearing,
    "profanity" to R.string.automod_swearing,
    // Learned from the channel's earlier decisions rather than from a list of words.
    "smartdetection" to R.string.automod_smart_detection,
    "smart_detection" to R.string.automod_smart_detection,
)
