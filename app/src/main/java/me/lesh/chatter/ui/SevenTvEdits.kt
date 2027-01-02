package me.lesh.chatter.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.auth.SevenTvLogin
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.emotes.ChannelEmoteSet
import me.lesh.chatter.emotes.EmoteAccess
import me.lesh.chatter.emotes.EmoteButton
import me.lesh.chatter.emotes.EmoteEditOutcome
import me.lesh.chatter.emotes.EmoteSetChoice
import me.lesh.chatter.emotes.SevenTvEditor
import me.lesh.chatter.net.SevenTvLoginStart
import me.lesh.chatter.ui.pill.PillTone
import java.io.IOException

/**
 * A change to a channel's 7TV emotes, made again once the 7TV login is done if it needed one.
 * [account] is the Twitch account it was tapped for; an emote's name is the one it has in the channel.
 */
sealed interface PendingEmoteEdit {
    val channel: String
    val account: String?

    /**
     * To [set], or to the channel's active set for null: [channel]'s, or [sourceRoomId]'s for a
     * Shared Chat message. [quiet]: from a linked emote's card, whose button shows it got added.
     */
    data class Add(
        override val channel: String,
        val sourceRoomId: String?,
        val set: EmoteSetChoice?,
        val emoteId: String,
        val name: String,
        override val account: String?,
        val quiet: Boolean,
    ) : PendingEmoteEdit

    /** In [setId], the channel's active set when the card asked. */
    data class Rename(
        override val channel: String,
        val setId: String,
        val emoteId: String,
        val name: String,
        val newName: String,
        override val account: String?,
    ) : PendingEmoteEdit

    /** Out of [setId], the channel's active set when the card asked. */
    data class Remove(
        override val channel: String,
        val setId: String,
        val emoteId: String,
        val name: String,
        override val account: String?,
    ) : PendingEmoteEdit

    /** Makes [set] the channel's active set, from the channel settings. */
    data class SwitchSet(override val channel: String, val set: ChannelEmoteSet, override val account: String?) : PendingEmoteEdit
}

/** 7TV's login page, opened for the Twitch account [account]; [then] is made once it is done. */
data class SevenTvLoginPage(val start: SevenTvLoginStart, val account: String, val then: PendingEmoteEdit?)

/**
 * Changing 7TV emotes from their cards and the channel settings, and the 7TV login a change may
 * need first: the sheet asking for it, the login page, and the change made once the login is done.
 * Every change and login stays with the Twitch account it was started for.
 */
class SevenTvEdits(
    private val editor: SevenTvEditor,
    /** The active Twitch account; null for a guest. */
    private val activeAccount: StateFlow<String?>,
    /** Changes with 7TV's live update of any channel's emotes. */
    emoteVersion: Flow<Int>,
    private val scope: CoroutineScope,
    /** Shows one message in the pill. */
    private val tell: suspend (UiMessage) -> Unit,
) {
    private val _askLogin = MutableStateFlow<PendingEmoteEdit?>(null)
    /** The change that needs the 7TV login, while the sheet asking for it is up. */
    val askLogin: StateFlow<PendingEmoteEdit?> = _askLogin

    private val _loginPage = MutableStateFlow<SevenTvLoginPage?>(null)
    /** 7TV's login page while it is open. */
    val loginPage: StateFlow<SevenTvLoginPage?> = _loginPage

    val loggedIn: StateFlow<Boolean> get() = editor.loggedIn

    private val _switchedSets = MutableSharedFlow<PendingEmoteEdit.SwitchSet>()
    /** Each switch as 7TV took it; one that needed the login comes long after the channel settings were saved. */
    val switchedSets: SharedFlow<PendingEmoteEdit.SwitchSet> = _switchedSets

    private var loginStarting: Job? = null
    private val changesMade = MutableStateFlow(0)

    /**
     * Changes whenever what [button] and [access] say may have changed: a change or login here,
     * another account, or 7TV's live update of any channel's emotes.
     */
    val revision: Flow<Any> = combine(changesMade, activeAccount, emoteVersion) { made, account, emotes ->
        Triple(made, account, emotes)
    }

    /** What a linked emote's card offers. [sourceRoomId]: the Shared Chat partner the link was written in; its emotes are meant then. */
    suspend fun button(channel: String, sourceRoomId: String?, emoteId: String): EmoteButton =
        editor.button(channel, sourceRoomId, emoteId)

    /** Adds an emote from its link's card, or asks for the 7TV login first. Returns once 7TV has answered. */
    suspend fun addLinked(channel: String, sourceRoomId: String?, emoteId: String, name: String) {
        val add = PendingEmoteEdit.Add(channel, sourceRoomId, null, emoteId, name, activeAccount.value, quiet = true)
        // The card may scroll away meanwhile, which only ends the wait.
        scope.launch { edit(add) }.join()
    }

    /**
     * What the emote card may offer for the emote shown as [shownName]; null if the user may not
     * change [channel]'s 7TV emotes. [fresh] asks 7TV rather than its cache, once when the card opens.
     */
    suspend fun access(channel: String, emoteId: String, shownName: String, fresh: Boolean): EmoteAccess? =
        editor.access(channel, emoteId, shownName, fresh)

    /** [channel]'s emote sets; null if 7TV could not be asked. */
    suspend fun sets(channel: String, emoteId: String, name: String): List<EmoteSetChoice>? = editor.sets(channel, emoteId, name)

    // The emote card's changes. They run here rather than on the card, which closes as they start.

    /** Adds the emote to [set], or to the channel's active set for null. */
    fun add(channel: String, set: EmoteSetChoice?, emoteId: String, name: String) {
        scope.launch { edit(PendingEmoteEdit.Add(channel, null, set, emoteId, name, activeAccount.value, quiet = false)) }
    }

    /** In [setId], the active set the card was shown for; [EmoteAccess.activeSetId]. The same for [remove]. */
    fun rename(channel: String, setId: String, emoteId: String, name: String, newName: String) {
        scope.launch { edit(PendingEmoteEdit.Rename(channel, setId, emoteId, name, newName, activeAccount.value)) }
    }

    fun remove(channel: String, setId: String, emoteId: String, name: String) {
        scope.launch { edit(PendingEmoteEdit.Remove(channel, setId, emoteId, name, activeAccount.value)) }
    }

    /** Makes [edit] as the account it names, and says how it went; one that needs the login asks for it. */
    suspend fun edit(edit: PendingEmoteEdit): EmoteEditOutcome {
        val outcome = when (edit) {
            is PendingEmoteEdit.Add ->
                editor.add(edit.channel, edit.sourceRoomId, edit.set?.id, edit.set?.active == true, edit.emoteId, edit.name, edit.account)
            is PendingEmoteEdit.Rename -> editor.rename(edit.channel, edit.setId, edit.emoteId, edit.name, edit.newName, edit.account)
            is PendingEmoteEdit.Remove -> editor.remove(edit.channel, edit.setId, edit.emoteId, edit.name, edit.account)
            is PendingEmoteEdit.SwitchSet -> editor.activateSet(edit.channel, edit.set.id, edit.account)
        }
        when (outcome) {
            EmoteEditOutcome.Done -> {
                changesMade.update { it + 1 }
                if (edit is PendingEmoteEdit.SwitchSet) _switchedSets.emit(edit)
                val done = when (edit) {
                    is PendingEmoteEdit.Add -> when {
                        edit.quiet -> null
                        edit.set != null && !edit.set.active -> UiMessage(R.string.seventv_added_to_set, edit.set.name, tone = PillTone.Success)
                        else -> UiMessage(R.string.seventv_added_to_channel, edit.name, tone = PillTone.Success)
                    }
                    is PendingEmoteEdit.Rename -> UiMessage(R.string.seventv_renamed_to, edit.newName, tone = PillTone.Success)
                    is PendingEmoteEdit.Remove -> UiMessage(R.string.seventv_removed_from_channel, edit.name, tone = PillTone.Success)
                    is PendingEmoteEdit.SwitchSet -> UiMessage(R.string.seventv_set_activated, edit.set.name, tone = PillTone.Success)
                }
                done?.let { tell(it) }
            }
            EmoteEditOutcome.NameTaken -> tell(
                when (edit) {
                    is PendingEmoteEdit.Rename -> UiMessage(R.string.seventv_name_taken, edit.newName)
                    is PendingEmoteEdit.Add if edit.set != null && !edit.set.active -> UiMessage(R.string.seventv_name_taken_in_set, edit.set.name)
                    is PendingEmoteEdit.Add -> UiMessage(R.string.seventv_name_taken, edit.name)
                    is PendingEmoteEdit.Remove -> UiMessage(R.string.seventv_name_taken, edit.name)
                    // Switching adds no name, so 7TV has no reason to say this.
                    is PendingEmoteEdit.SwitchSet -> UiMessage(R.string.seventv_switch_failed, edit.set.name)
                },
            )
            EmoteEditOutcome.Failed -> tell(
                when (edit) {
                    is PendingEmoteEdit.Add -> UiMessage(R.string.seventv_add_failed, edit.name)
                    is PendingEmoteEdit.Rename -> UiMessage(R.string.seventv_rename_failed, edit.name)
                    is PendingEmoteEdit.Remove -> UiMessage(R.string.seventv_remove_failed, edit.name)
                    is PendingEmoteEdit.SwitchSet -> UiMessage(R.string.seventv_switch_failed, edit.set.name)
                },
            )
            EmoteEditOutcome.SetSwitched -> tell(UiMessage(R.string.seventv_set_switched, tone = PillTone.Warning))
            // The channel settings say beforehand that saving logs in; asking again would only be another tap.
            EmoteEditOutcome.NeedsLogin -> if (edit is PendingEmoteEdit.SwitchSet) openLogin(edit) else _askLogin.value = edit
        }
        return outcome
    }

    fun dismissLoginQuestion() {
        _askLogin.value = null
    }

    /**
     * Opens 7TV's login page for the active account; [then] is made once it is done. A second tap
     * while one is starting or open does nothing, so the page and its verifier stay one pair.
     */
    fun openLogin(then: PendingEmoteEdit? = null) {
        _askLogin.value = null
        val account = activeAccount.value ?: return
        if (_loginPage.value != null || loginStarting?.isActive == true) return
        loginStarting = scope.launch {
            try {
                val start = editor.startLogin()
                if (activeAccount.value == account) _loginPage.value = SevenTvLoginPage(start, account, then)
            } catch (e: IOException) {
                AppLog.w("SevenTv", "Could not start the 7TV login: ${e.message}")
                tell(UiMessage(R.string.seventv_login_failed))
            }
        }
    }

    /** Finishes the login with 7TV's callback [url] from the login page. */
    fun finishLogin(url: String) {
        val page = _loginPage.value ?: return
        _loginPage.value = null
        val code = SevenTvLogin.code(url)
        scope.launch {
            if (code == null || !editor.finishLogin(page.start, code, page.account)) {
                tell(UiMessage(R.string.seventv_login_failed))
                return@launch
            }
            changesMade.update { it + 1 }
            page.then?.takeIf { it.account == page.account }?.let { edit(it) }
        }
    }

    fun closeLogin() {
        _loginPage.value = null
    }

    fun logout() = editor.logout()
}
