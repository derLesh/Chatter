package me.lesh.chatter.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import me.lesh.chatter.R
import me.lesh.chatter.chat.BanEvasion
import me.lesh.chatter.chat.LowTrust
import me.lesh.chatter.chat.Suspicion

private const val SEPARATOR = " · "

/** The short mark over a flagged chatter's message: the status and Twitch's main reason, e.g. "Monitored · Likely ban evader". */
@Composable
internal fun suspicionMark(suspicion: Suspicion): String = listOfNotNull(
    statusLabel(suspicion.status),
    banEvasionLabel(suspicion.banEvasion)
        ?: if (suspicion.sharedBans > 0) pluralStringResource(R.plurals.suspicion_shared_bans, suspicion.sharedBans, suspicion.sharedBans) else null,
).joinToString(SEPARATOR)

/** Everything Twitch said about a flagged chatter, for the user card; empty when nothing is left. */
@Composable
internal fun suspicionReasons(suspicion: Suspicion): String = listOfNotNull(
    statusLabel(suspicion.status),
    banEvasionLabel(suspicion.banEvasion),
    if (suspicion.sharedBans > 0) pluralStringResource(R.plurals.suspicion_shared_bans, suspicion.sharedBans, suspicion.sharedBans) else null,
    if (suspicion.markedByMod && suspicion.status != LowTrust.Off) stringResource(R.string.suspicion_by_mod) else null,
).joinToString(SEPARATOR)

@Composable
private fun statusLabel(status: LowTrust): String? = when (status) {
    LowTrust.Off -> null
    LowTrust.Monitored -> stringResource(R.string.suspicion_monitored)
    LowTrust.Restricted -> stringResource(R.string.suspicion_restricted)
}

@Composable
private fun banEvasionLabel(banEvasion: BanEvasion?): String? = when (banEvasion) {
    null -> null
    BanEvasion.Likely -> stringResource(R.string.suspicion_likely_evader)
    BanEvasion.Possible -> stringResource(R.string.suspicion_possible_evader)
}
