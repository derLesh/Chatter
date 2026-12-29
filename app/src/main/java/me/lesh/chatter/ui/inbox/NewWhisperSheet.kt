package me.lesh.chatter.ui.inbox

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.ImageLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.chat.KnownChatter
import me.lesh.chatter.chat.WhisperConversation
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.ui.Form
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.rememberFormDraft
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.theme.readableNameColor

/** Someone a new whisper can go to; [login] in lower case, [userId] null where not known yet. */
internal data class WhisperCandidate(
    val login: String,
    val userId: String?,
    val displayName: String,
    val color: Int?,
    /** From Twitch's answer to the typed name; others take theirs from the inbox's pictures. */
    val pictureUrl: String? = null,
)

/**
 * Starts a conversation with someone by name. The names complete from the people whispered with
 * and everyone seen in the open channels; a full username typed is looked up on Twitch, so it
 * also reaches people Chatter has not seen.
 */
@Composable
internal fun NewWhisperSheet(
    conversations: List<WhisperConversation>,
    knownChatters: suspend () -> List<KnownChatter>,
    findUser: suspend (login: String) -> Result<HelixUser?>,
    /** Profile picture URLs by lower-case login. */
    pictures: Map<String, String?>,
    requestPictures: (List<String>) -> Unit,
    nameOf: (login: String, displayName: String) -> String,
    /** By lower-case login. */
    nicknames: Map<String, String>,
    imageLoader: ImageLoader,
    onStart: (WhisperCandidate) -> Unit,
    onDismiss: () -> Unit,
) {
    val draft = rememberFormDraft(Form.NewWhisper)
    var query by draft.field("name", "")
    var chatters by remember { mutableStateOf(emptyList<KnownChatter>()) }
    // Twitch's answer for the typed name; until it comes, "no such user" would be a guess.
    var lookup by remember { mutableStateOf<Lookup?>(null) }
    val typed = query.trim().removePrefix("@")
    val known = remember(conversations, chatters) { knownCandidates(conversations, chatters) }
    val found = lookup?.takeIf { it.login.equals(typed, ignoreCase = true) }
    // Off the main thread: busy channels make thousands of people to go through per keystroke.
    val candidates by produceState(emptyList<WhisperCandidate>(), known, typed, nicknames, found) {
        value = withContext(Dispatchers.Default) { rankCandidates(known, typed, nicknames, found?.user) }
    }
    val exact = candidates.firstOrNull { it.login.equals(typed, ignoreCase = true) || it.displayName.equals(typed, ignoreCase = true) }
    val unknown = found != null && found.answered && found.user == null
    val focus = remember { FocusRequester() }

    LaunchedEffect(Unit) { chatters = knownChatters() }
    LaunchedEffect(candidates) {
        // After the same pause as the lookup: each letter typed shows other people, and asking
        // Twitch for all their pictures would cost a request per letter.
        delay(LOOKUP_DELAY_MS)
        requestPictures(candidates.filter { it.pictureUrl == null }.map { it.login })
    }
    LaunchedEffect(typed, known) {
        if (!isLogin(typed) || known.any { it.login.equals(typed, ignoreCase = true) && it.userId != null }) return@LaunchedEffect
        delay(LOOKUP_DELAY_MS)
        val answer = findUser(typed.lowercase())
        lookup = Lookup(typed, answer.getOrNull(), answered = answer.isSuccess)
    }

    // A name Twitch does not know would only fail on sending; one it could not check gets the chance.
    val start = { exact ?: WhisperCandidate(typed.lowercase(), null, typed, null) }
    val canStart = exact != null || isLogin(typed) && !unknown

    FormSheet(
        title = stringResource(R.string.new_whisper),
        confirmLabel = stringResource(R.string.action_whisper),
        onConfirm = { onStart(start()) },
        onDismiss = onDismiss,
        draft = draft,
        confirmEnabled = canStart,
        focusOnOpen = focus,
    ) { finish ->
        item(key = "field") {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                label = { Text(stringResource(R.string.new_whisper_name)) },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { if (canStart) finish { onStart(start()) } }),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).focusRequester(focus),
            )
        }
        if (typed.isNotEmpty() && (unknown || candidates.isEmpty() && !isLogin(typed))) {
            item(key = "none") {
                Text(
                    stringResource(if (unknown) R.string.error_user_unknown else R.string.new_whisper_none_found),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp),
                )
            }
        }
        items(candidates, key = { "person:${it.login}" }) { candidate ->
            CandidateRow(
                candidate = candidate,
                name = nameOf(candidate.login, candidate.displayName),
                pictureUrl = candidate.pictureUrl ?: pictures[candidate.login],
                imageLoader = imageLoader,
                onClick = { finish { onStart(candidate) } },
            )
        }
    }
}

@Composable
private fun CandidateRow(
    candidate: WhisperCandidate,
    name: String,
    pictureUrl: String?,
    imageLoader: ImageLoader,
    onClick: () -> Unit,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = stringResource(R.string.new_whisper_to, name), onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
    ) {
        PersonAvatar(name, readableNameColor(candidate.color, candidate.login, isAppInDarkTheme()), pictureUrl, imageLoader, size = 40.dp)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            // A nickname or a name in another script says little about whom a whisper goes to.
            if (!name.equals(candidate.login, ignoreCase = true)) {
                Text(
                    candidate.login,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Twitch's answer for [login]: [user] is null if there is no such account or Twitch did not [answered]. */
private data class Lookup(val login: String, val user: HelixUser?, val answered: Boolean)

/** The people whispered with, most recent first, then everyone seen in the open channels. */
internal fun knownCandidates(conversations: List<WhisperConversation>, chatters: List<KnownChatter>): List<WhisperCandidate> =
    (
        conversations.map { WhisperCandidate(it.login, it.userId, it.displayName, it.color) } +
            chatters.map { WhisperCandidate(it.login, null, it.displayName, it.color) }
        )
        .distinctBy { it.login }

/**
 * [known] matching [typed] by display name, login or nickname: those starting with it first, the
 * order within each kept. An account Twitch [found] for the typed name leads.
 */
internal fun rankCandidates(
    known: List<WhisperCandidate>,
    typed: String,
    nicknames: Map<String, String>,
    found: HelixUser?,
    limit: Int = MAX_CANDIDATES,
): List<WhisperCandidate> {
    val account = found?.let { user ->
        val seen = known.firstOrNull { it.login == user.login.lowercase() }
        WhisperCandidate(user.login.lowercase(), user.id, user.displayName, seen?.color, user.profileImageUrl.ifEmpty { null })
    }
    val room = if (account == null) limit else limit - 1
    // One pass that stops once the list is full: busy channels make thousands of people.
    val starting = ArrayList<WhisperCandidate>()
    val rest = ArrayList<WhisperCandidate>()
    for (c in known) {
        if (starting.size >= room) break
        if (c.login == account?.login) continue
        val nickname = nicknames[c.login]
        when {
            typed.isEmpty() || c.displayName.startsWith(typed, ignoreCase = true) || c.login.startsWith(typed, ignoreCase = true) ||
                nickname?.startsWith(typed, ignoreCase = true) == true -> starting += c
            rest.size < room && (
                c.displayName.contains(typed, ignoreCase = true) || c.login.contains(typed, ignoreCase = true) ||
                    nickname?.contains(typed, ignoreCase = true) == true
                ) -> rest += c
        }
    }
    val matching = (starting + rest).take(room)
    return if (account == null) matching else listOf(account) + matching
}

/** Whether [name] could be a Twitch username, which only holds letters, digits and underscores. */
internal fun isLogin(name: String): Boolean = LOGIN.matches(name)

private val LOGIN = Regex("[A-Za-z0-9_]{1,25}")
private const val MAX_CANDIDATES = 20

/** Long enough to wait for a pause in typing, short enough to be there when the name is complete. */
private const val LOOKUP_DELAY_MS = 400L
