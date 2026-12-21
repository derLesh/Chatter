package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.lesh.chatter.AppContainer
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.util.runCatchingCancellable

/** What the user keeps on another person, from their card in the chat or in a whisper conversation. */
internal class PersonActions(
    private val scope: CoroutineScope,
    private val usersByLogin: suspend (List<String>) -> List<HelixUser>,
    /** False when Twitch refused. */
    private val changeBlock: suspend (user: HelixBlockedUser, blocked: Boolean) -> Boolean,
    /** False when the list is full. */
    private val keepNickname: suspend (login: String, nickname: String) -> Boolean,
    /** False when the list is full. */
    private val keepNote: suspend (login: String, note: String) -> Boolean,
    private val tell: suspend (UiMessage) -> Unit,
) {
    /** [login]'s Twitch account; null if there is none, a failure if Twitch did not answer. */
    suspend fun find(login: String): Result<HelixUser?> =
        runCatchingCancellable { usersByLogin(listOf(login)).firstOrNull() }

    /** Null also if Twitch is unreachable. */
    suspend fun profileOf(login: String): HelixUser? = find(login).getOrNull()

    /**
     * Blocks or unblocks on Twitch. Needs the Twitch id from the profile, so it is offered once
     * that loaded.
     */
    fun setBlocked(user: HelixUser, blocked: Boolean) {
        scope.launch { block(user, blocked) }
    }

    fun unblock(user: HelixBlockedUser) {
        scope.launch { change(user, blocked = false) }
    }

    /** Blocks someone by typed name; Twitch only takes ids, so the login is looked up first. */
    fun blockByLogin(login: String) {
        scope.launch {
            val user = profileOf(login.trim().removePrefix("@").lowercase())
            if (user == null) tell(UiMessage(R.string.error_user_unknown)) else block(user, blocked = true)
        }
    }

    private suspend fun block(user: HelixUser, blocked: Boolean) =
        change(HelixBlockedUser(user.id, user.login, user.displayName), blocked)

    private suspend fun change(user: HelixBlockedUser, blocked: Boolean) {
        if (!changeBlock(user, blocked)) tell(UiMessage(R.string.error_block_failed))
    }

    /** Sets a nickname for a chatter in every channel. Blank clears it. */
    fun setNickname(login: String, nickname: String) {
        scope.launch { if (!keepNickname(login, nickname)) tell(UiMessage(R.string.list_full)) }
    }

    /** Keeps a private note on a chatter for every channel. Blank removes it. */
    fun setNote(login: String, note: String) {
        scope.launch { if (!keepNote(login, note)) tell(UiMessage(R.string.list_full)) }
    }
}

internal fun AppContainer.personActions(scope: CoroutineScope, tell: suspend (UiMessage) -> Unit) = PersonActions(
    scope = scope,
    usersByLogin = helix::users,
    changeBlock = blocked::setBlocked,
    keepNickname = nicknames::set,
    keepNote = notes::set,
    tell = tell,
)
