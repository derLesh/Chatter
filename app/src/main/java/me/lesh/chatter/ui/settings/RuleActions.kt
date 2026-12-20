package me.lesh.chatter.ui.settings

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.ui.MainViewModel

// The highlight rules of the filter settings.

/** Enough to show what a rule finds in a busy chat, few enough to try on every keystroke. */
private const val RULE_TRY_MESSAGES = 300

/** The newest messages in memory, for trying a rule on them in the editor. */
suspend fun MainViewModel.messagesToTryRulesOn(): List<ChatItem> = c.chat.newestMessages(RULE_TRY_MESSAGES)

fun MainViewModel.saveRule(rule: ChatRule) {
    viewModelScope.launch { tellIfFull(c.rules.save(rule)) }
}

fun MainViewModel.deleteRule(rule: ChatRule) {
    viewModelScope.launch { c.rules.delete(rule.id) }
}

fun MainViewModel.setRuleEnabled(rule: ChatRule, enabled: Boolean) {
    viewModelScope.launch { c.rules.setEnabled(rule.id, enabled) }
}
