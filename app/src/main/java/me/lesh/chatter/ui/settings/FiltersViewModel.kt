package me.lesh.chatter.ui.settings

import androidx.compose.runtime.Composable
import androidx.lifecycle.ViewModel
import coil3.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import me.lesh.chatter.R
import me.lesh.chatter.channels.BlockListState
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.net.HelixChannelSearch
import me.lesh.chatter.ui.PersonActions
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.channels.ChannelSearch
import me.lesh.chatter.ui.launchOnMain
import me.lesh.chatter.ui.personActions
import me.lesh.chatter.ui.screenViewModel
import me.lesh.chatter.util.runCatchingCancellable

/** The highlight rules and the block list. */
internal class FiltersViewModel(
    private val ruleStore: RuleRepository,
    val blockedUsers: StateFlow<List<HelixBlockedUser>>,
    val blockListState: StateFlow<BlockListState>,
    val person: PersonActions,
    /** The newest messages in memory, at most as many as asked for. */
    private val newestMessages: suspend (Int) -> List<ChatItem>,
    private val searchChannels: suspend (String) -> List<HelixChannelSearch>,
    private val login: () -> String,
    private val shownName: () -> String,
    private val images: () -> ImageLoader,
    private val tell: suspend (UiMessage) -> Unit,
    private val lastingScope: CoroutineScope,
) : ViewModel() {
    val rules: StateFlow<List<ChatRule>> = ruleStore.rules
    val ownLogin: String get() = login()
    val ownShownName: String get() = shownName()
    val imageLoader: ImageLoader get() = images()

    suspend fun search(query: String): ChannelSearch = when {
        ownLogin.isEmpty() -> ChannelSearch.NeedsLogin
        query.isBlank() -> ChannelSearch.Found(emptyList())
        else -> runCatchingCancellable { ChannelSearch.Found(searchChannels(query.trim())) }.getOrDefault(ChannelSearch.Failed)
    }

    /** For trying a rule on them in the editor. */
    suspend fun messagesToTryRulesOn(): List<ChatItem> = newestMessages(RULE_TRY_MESSAGES)

    fun saveRule(rule: ChatRule) {
        lastingScope.launchOnMain { if (!ruleStore.save(rule)) tell(UiMessage(R.string.list_full)) }
    }

    fun deleteRule(rule: ChatRule) {
        lastingScope.launchOnMain { ruleStore.delete(rule.id) }
    }

    fun setRuleEnabled(rule: ChatRule, enabled: Boolean) {
        lastingScope.launchOnMain { ruleStore.setEnabled(rule.id, enabled) }
    }

    private companion object {
        /** Enough to show what a rule finds in a busy chat, few enough to try on every keystroke. */
        const val RULE_TRY_MESSAGES = 300
    }
}

@Composable
internal fun filtersViewModel(tell: suspend (UiMessage) -> Unit): FiltersViewModel = screenViewModel { c ->
    FiltersViewModel(
        ruleStore = c.rules,
        blockedUsers = c.blocked.blocked,
        blockListState = c.blocked.state,
        person = c.personActions(c.scope, tell),
        newestMessages = c.chat::newestMessages,
        searchChannels = c.helix::searchChannels,
        login = { c.auth.account?.login.orEmpty() },
        shownName = { c.auth.account?.name.orEmpty() },
        images = { c.imageLoader },
        tell = tell,
        lastingScope = c.scope,
    )
}
