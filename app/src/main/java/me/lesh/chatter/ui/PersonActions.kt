package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import me.lesh.chatter.AppContainer
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthRepository
import me.lesh.chatter.net.HelixApi
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixUser
import me.lesh.chatter.util.runCatchingCancellable

/** A block of [user] that Twitch took, asked through [api]. */
internal class TakenBlock(
    val user: HelixBlockedUser,
    val api: HelixApi,
    /** It came with a report, which opens Twitch over the chat at the same moment. */
    val reporting: Boolean,
)

/** What the user keeps on another person, from their card in the chat or in a whisper conversation. */
internal class PersonActions(
    private val scope: CoroutineScope,
    private val usersByLogin: suspend (List<String>) -> List<HelixUser>,
    /** Twitch for the account active now and no later one; null without a login. */
    private val asActiveAccount: () -> HelixApi?,
    /** False when Twitch refused. */
    private val changeBlock: suspend (user: HelixBlockedUser, blocked: Boolean, api: HelixApi) -> Boolean,
    /** False when the list is full. */
    private val keepNickname: suspend (login: String, nickname: String) -> Boolean,
    /** False when the list is full. */
    private val keepNote: suspend (login: String, note: String) -> Boolean,
    private val tell: suspend (UiMessage) -> Unit,
    /** Gets every block Twitch took, and does nothing where no screen offers to undo one. */
    private val offerUndo: suspend (TakenBlock) -> Unit = {},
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
        val api = asActiveAccount()
        scope.launchOnMain { block(user, blocked, api) }
    }

    fun unblock(user: HelixBlockedUser) {
        val api = asActiveAccount()
        scope.launchOnMain { change(user, blocked = false, api) }
    }

    /** As the account that blocked: after a switch it fails rather than unblocking for the next one. */
    fun undo(block: TakenBlock) {
        scope.launchOnMain { change(block.user, blocked = false, block.api) }
    }

    /**
     * Blocks someone by name; Twitch only takes ids, so the login is looked up first. [reporting]:
     * see [TakenBlock.reporting].
     */
    fun blockByLogin(login: String, reporting: Boolean = false) {
        val api = asActiveAccount()
        scope.launchOnMain {
            find(login.trim().removePrefix("@").lowercase()).fold(
                { user -> if (user == null) tell(UiMessage(R.string.error_user_unknown)) else block(user, blocked = true, api, reporting) },
                { tell(UiMessage(R.string.error_block_failed)) },
            )
        }
    }

    private suspend fun block(user: HelixUser, blocked: Boolean, api: HelixApi?, reporting: Boolean = false) =
        change(HelixBlockedUser(user.id, user.login, user.displayName), blocked, api, reporting)

    private suspend fun change(user: HelixBlockedUser, blocked: Boolean, api: HelixApi?, reporting: Boolean = false) {
        if (api == null || !changeBlock(user, blocked, api)) tell(UiMessage(R.string.error_block_failed))
        else if (blocked) offerUndo(TakenBlock(user, api, reporting))
    }

    /** Sets a nickname for a chatter in every channel. Blank clears it. */
    fun setNickname(login: String, nickname: String) {
        scope.launchOnMain { if (!keepNickname(login, nickname)) tell(UiMessage(R.string.list_full)) }
    }

    /** Keeps a private note on a chatter for every channel. Blank removes it. */
    fun setNote(login: String, note: String) {
        scope.launchOnMain { if (!keepNote(login, note)) tell(UiMessage(R.string.list_full)) }
    }
}

internal fun AppContainer.personActions(
    scope: CoroutineScope,
    tell: suspend (UiMessage) -> Unit,
    offerUndo: suspend (TakenBlock) -> Unit = {},
) = PersonActions(
    scope = scope,
    usersByLogin = helix::users,
    asActiveAccount = { helix.onlyForActiveAccount(auth) },
    changeBlock = blocked::setBlocked,
    keepNickname = nicknames::set,
    keepNote = notes::set,
    tell = tell,
    offerUndo = offerUndo,
)

/** As the account active now; a switch before a request makes it fail instead of using the next account. */
internal fun HelixApi.onlyForActiveAccount(auth: AuthRepository): HelixApi? {
    val userId = auth.account?.userId ?: return null
    return onlyWhile { auth.account?.userId == userId }
}
