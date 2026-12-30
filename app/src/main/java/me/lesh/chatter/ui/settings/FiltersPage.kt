package me.lesh.chatter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.channels.BlockListState
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.RuleAction
import me.lesh.chatter.chat.RuleEngine
import me.lesh.chatter.chat.RuleTarget
import me.lesh.chatter.net.HelixBlockedUser
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.SettingsSubPage

@Composable
internal fun WordLists(settings: Settings, open: (SettingsSubPage) -> Unit) {
    SettingsGroup(R.string.settings_group_words) {
        item(R.string.settings_keywords) {
            CountedListItem(
                title = R.string.settings_keywords,
                summary = R.string.settings_keywords_summary,
                count = settings.mentionKeywords.size,
                countLabel = R.plurals.keywords_count,
                onClick = { open(SettingsSubPage.MentionKeywords) },
            )
        }
        item(R.string.settings_mute_keywords) {
            CountedListItem(
                title = R.string.settings_mute_keywords,
                summary = R.string.settings_mute_keywords_summary,
                count = settings.muteKeywords.size,
                countLabel = R.plurals.keywords_count,
                onClick = { open(SettingsSubPage.MuteKeywords) },
            )
        }
    }
}

/** Word lists cover simple matches. Rules can also match a sender, their role or a channel. */
@Composable
internal fun FiltersPage(settings: Settings, vm: SettingsViewModel, filters: FiltersViewModel, open: (SettingsSubPage) -> Unit) {
    val blocked by filters.blockedUsers.collectAsStateWithLifecycle()
    val blockList by filters.blockListState.collectAsStateWithLifecycle()
    val rules by filters.rules.collectAsStateWithLifecycle()
    WordLists(settings, open)
    RulesAndBlockedUsers(rules.size, blocked.size, blockList, open)
    SettingsGroup(R.string.settings_group_mentions) {
        item(R.string.settings_highlight_color) { HighlightColorPicker(settings.highlightColor, vm::setHighlightColor) }
    }
}

@Composable
internal fun RulesAndBlockedUsers(ruleCount: Int, blockedCount: Int, blockList: BlockListState, open: (SettingsSubPage) -> Unit) {
    SettingsGroup(R.string.settings_group_filters) {
        item(R.string.settings_rules) {
            CountedListItem(
                title = R.string.settings_rules,
                summary = R.string.settings_rules_summary,
                count = ruleCount,
                countLabel = R.plurals.settings_rules_count,
                onClick = { open(SettingsSubPage.Rules) },
            )
        }
        item(R.string.settings_blocked_users) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_blocked_users)) },
                supportingContent = {
                    Text(
                        if (blockedCount == 0 || blockList != BlockListState.Known) stringResource(withoutBlocked(blockList))
                        else pluralStringResource(R.plurals.settings_blocked_count, blockedCount, blockedCount),
                    )
                },
                trailingContent = { NavChevron() },
                colors = transparentItem(),
                modifier = Modifier.tileClickable { open(SettingsSubPage.BlockedUsers) },
            )
        }
    }
}

/** What stands in place of the blocked users, or above those blocked before the list was there. */
private fun withoutBlocked(blockList: BlockListState): Int = when (blockList) {
    BlockListState.Loading -> R.string.settings_blocked_loading
    BlockListState.Missing -> R.string.settings_blocked_missing
    BlockListState.Known -> R.string.settings_blocked_none
}

/**
 * The Twitch block list: everyone here is hidden until unblocked. Unblocking asks for confirmation.
 */
@Composable
internal fun BlockedUsersPage(vm: FiltersViewModel) {
    val blocked by vm.blockedUsers.collectAsStateWithLifecycle()
    val blockList by vm.blockListState.collectAsStateWithLifecycle()
    var unblockTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    var showBlock by rememberSaveable { mutableStateOf(false) }

    SettingsLazyList {
        group {
            // On top, so it is in reach without scrolling past everyone already blocked.
            // Blocking from the chat needs no trip here, so the row says how.
            tile("add") { AddItem(R.string.block_user_title, R.string.settings_report_user_summary) { showBlock = true } }
            if (blocked.isEmpty() || blockList != BlockListState.Known) tile("none") {
                ListItem(
                    headlineContent = { Text(stringResource(withoutBlocked(blockList))) },
                    supportingContent = { Text(stringResource(R.string.settings_blocked_hint)) },
                    colors = transparentItem(),
                )
            }
            tiles("user", blocked, key = { it.userId }) { user ->
                BlockedUserItem(user, onUnblock = { unblockTargetId = user.userId })
            }
        }
    }

    blocked.firstOrNull { it.userId == unblockTargetId }?.let { user ->
        ConfirmUnblockSheet(
            name = user.displayName.ifEmpty { user.userLogin },
            onConfirm = { vm.person.unblock(user) },
            onDismiss = { unblockTargetId = null },
        )
    }
    if (showBlock) {
        BlockUserSheet(
            search = vm.searchChannels,
            alreadyBlocked = blocked.mapTo(HashSet()) { it.userLogin.lowercase() },
            imageLoader = vm.imageLoader,
            onBlock = vm.person::blockByLogin,
            onDismiss = { showBlock = false },
        )
    }
}

@Composable
internal fun BlockedUserItem(user: HelixBlockedUser, onUnblock: () -> Unit) {
    val name = user.displayName.ifEmpty { user.userLogin }
    ListItem(
        headlineContent = { Text(name) },
        supportingContent = { Text("@" + user.userLogin) },
        trailingContent = {
            val label = stringResource(R.string.settings_blocked_unblock, name)
            OutlinedButton(onClick = onUnblock, modifier = Modifier.semantics { contentDescription = label }) {
                Text(stringResource(R.string.action_unblock))
            }
        },
        colors = transparentItem(),
    )
}

/**
 * The user's highlight rules, listed in the order they apply, since a hide beats everything below.
 * [edit] opens a rule in the editor, or a new one for null.
 */
@Composable
internal fun RulesPage(vm: FiltersViewModel, edit: (ChatRule?) -> Unit) {
    val rules by vm.rules.collectAsStateWithLifecycle()
    SettingsLazyList {
        group {
            if (rules.isEmpty()) tile("none") {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.rules_empty)) },
                    supportingContent = { Text(stringResource(R.string.rules_empty_hint)) },
                    colors = transparentItem(),
                )
            }
            tiles("rule", rules, key = { it.id }) { rule ->
                RuleItem(rule, onEnabled = { vm.setRuleEnabled(rule, it) }, onDelete = { vm.deleteRule(rule) }, onClick = { edit(rule) })
            }
            tile("add") { AddItem(R.string.rule_new) { edit(null) } }
        }
    }
}

@Composable
private fun RuleItem(rule: ChatRule, onEnabled: (Boolean) -> Unit, onDelete: () -> Unit, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    // Compiles the pattern, too much to do again on every draw of the row.
    val usable = remember(rule.regex, rule.pattern) { !(rule.regex && RuleEngine.skips(rule.pattern)) }
    val name = rule.role?.let { stringResource(it.label) } ?: rule.pattern
    ListItem(
        headlineContent = { Text(name, fontFamily = if (rule.regex) FontFamily.Monospace else null) },
        supportingContent = {
            Column {
                Text(ruleSummary(rule))
                if (!usable) {
                    Text(stringResource(R.string.rule_unusable), color = scheme.error)
                }
            }
        },
        leadingContent = {
            Box(
                Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(rule.color?.let { Color(it) } ?: scheme.surfaceContainerHighest),
            )
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                // Off and greyed out while unusable; tapping the rule opens it to fix.
                SettingsSwitch(
                    checked = rule.enabled && usable,
                    onCheckedChange = onEnabled,
                    modifier = Modifier.semantics { contentDescription = name },
                    enabled = usable,
                )
                IconButton(onClick = onDelete) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.rule_delete, name))
                }
            }
        },
        colors = transparentItem(),
        modifier = Modifier.tileClickable(onClick = onClick),
    )
}

/** "Message - Highlight - #forsen": what a rule does, in one line. */
@Composable
private fun ruleSummary(rule: ChatRule): String {
    val target = stringResource(
        when (rule.target) {
            RuleTarget.Message -> R.string.rule_target_message
            RuleTarget.Author -> R.string.rule_target_author
            RuleTarget.Any -> R.string.rule_target_any
            RuleTarget.Role -> R.string.rule_target_role
        },
    )
    val action = stringResource(
        when (rule.action) {
            RuleAction.Highlight -> R.string.rule_action_highlight
            RuleAction.Notify -> R.string.rule_action_notify
            RuleAction.Hide -> R.string.rule_action_hide
            RuleAction.Silence -> R.string.rule_action_silence
            RuleAction.Unmention -> R.string.rule_action_unmention
        },
    )
    return listOfNotNull(target, action, rule.channel?.let { "#$it" }).joinToString(" · ")
}
