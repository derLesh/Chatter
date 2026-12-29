package me.lesh.chatter.ui.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.ui.MakesWay
import me.lesh.chatter.ui.rememberSaveableFor

/**
 * The user card of someone the user whispers with: who they are, without what belongs to a
 * channel, such as badges, their messages there and what a mod can do. Below the header, the
 * person's chat opens in Chatter through [onOpenChannel], and they get a nickname; Twitch, blocking
 * and reporting sit in the ⋮ menu, as on the [UserCardSheet].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonCardSheet(
    login: String,
    displayName: String,
    /** ARGB, or null where they never picked one. */
    color: Int?,
    style: ChatStyle,
    imageLoader: ImageLoader,
    profile: suspend () -> HelixUser?,
    blocked: Boolean,
    /** The user's private note on them, empty if there is none. */
    note: String,
    /** Their newest whisper, which a report copies for Twitch's form; empty if they sent none. */
    lastWhisper: String,
    onBlock: (HelixUser, Boolean) -> Unit,
    onBlockLogin: (String) -> Unit,
    onNickname: () -> Unit,
    onNote: () -> Unit,
    onOpenChannel: () -> Unit,
    onDismiss: () -> Unit,
) {
    var user by remember(login) { mutableStateOf<HelixUser?>(null) }
    var profileWaited by remember(login) { mutableStateOf(false) }
    var avatarOpen by remember(login) { mutableStateOf(false) }
    var reporting by rememberSaveableFor(login) { mutableStateOf(false) }
    LaunchedEffect(login) {
        // As on the user card: waits a moment, so the header does not jump once the bio arrives.
        val loading = async { profile() }
        user = withTimeoutOrNull(PROFILE_WAIT_MS) { loading.await() }
        profileWaited = true
        if (user == null) user = loading.await()
    }
    // A form opened from the card makes way by itself; the card would stay over the whisper.
    MakesWay(onDismiss)
    if (!profileWaited) return

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        // The banner reaches up to the sheet's edge; the header draws the handle on it.
        dragHandle = null,
    ) {
        Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
            val uriHandler = LocalUriHandler.current
            val menu = listOf(
                listOf(
                    ButtonAction(R.string.action_open_on_twitch, ImageVector.vectorResource(R.drawable.ic_open_in_new)) {
                        uriHandler.openUri("https://www.twitch.tv/$login")
                    },
                ),
                listOfNotNull(
                    // Blocking needs the profile's Twitch id; reporting works without it.
                    user?.let { user ->
                        ButtonAction(
                            label = if (blocked) R.string.action_unblock else R.string.action_block,
                            icon = if (blocked) Icons.Default.Check else Icons.Default.Clear,
                            danger = !blocked,
                        ) { onBlock(user, !blocked); onDismiss() }
                    },
                    ButtonAction(R.string.action_report, ImageVector.vectorResource(R.drawable.ic_report_flag), danger = true) {
                        reporting = true
                    },
                ),
            )
            Header(
                login, displayName, color, badges = emptyList(), user, style, imageLoader, menu,
                onAvatar = { avatarOpen = true },
                onBadgeHidden = { _, _ -> },
            )
            user?.description?.let { Bio(it) }
            NoteRow(note, onNote)
            ConnectedButtons(
                listOf(
                    ButtonAction(R.string.action_open_channel, ImageVector.vectorResource(R.drawable.ic_channel)) {
                        onOpenChannel()
                        onDismiss()
                    },
                    ButtonAction(R.string.nickname_title, Icons.Default.Edit, onClick = onNickname),
                ),
                tonal = true,
                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp),
            )
        }
    }

    if (avatarOpen) AvatarDialog(user, displayName, imageLoader, onDismiss = { avatarOpen = false })

    if (reporting) {
        ReportSheet(
            displayName = displayName,
            login = login,
            message = lastWhisper,
            alreadyBlocked = blocked,
            onBlock = { onBlockLogin(login) },
            onDismiss = { reporting = false; onDismiss() },
        )
    }
}
