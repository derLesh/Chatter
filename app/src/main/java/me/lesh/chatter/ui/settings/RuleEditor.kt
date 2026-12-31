package me.lesh.chatter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.lesh.chatter.R
import me.lesh.chatter.chat.AuthorRole
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatRule
import me.lesh.chatter.chat.ChatSnapshot
import me.lesh.chatter.chat.PatternProblem
import me.lesh.chatter.chat.RuleAction
import me.lesh.chatter.chat.RuleEngine
import me.lesh.chatter.chat.RuleOutcome
import me.lesh.chatter.chat.RulePreview
import me.lesh.chatter.chat.RuleRepository
import me.lesh.chatter.chat.RuleResult
import me.lesh.chatter.chat.RuleTarget
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.ui.KeepAppWhileOpen
import java.util.UUID

/** Colors a rule can use; the first means "use the mention color". */
private val RULE_COLORS = listOf(
    null,
    0xFFFF9800.toInt(), 0xFFFFC107.toInt(), 0xFF4CAF50.toInt(), 0xFF00BCD4.toInt(),
    0xFF2196F3.toInt(), 0xFF9C27B0.toInt(), 0xFFE91E63.toInt(), 0xFFF44336.toInt(),
)

/** Keeps a rule being edited through a turn of the phone. */
private val RuleSaver = Saver<ChatRule, String>(
    save = { AppJson.encodeToString(it) },
    restore = { AppJson.decodeFromString(it) },
)

/**
 * Edits one rule on a page of its own: what to look for, where, and what to do. A new rule
 * ([rule] null) starts from [ChatRule]'s defaults; an existing one keeps its id. Back leaves
 * without saving. The rule can be tried on a made-up message, among [savedRules] and with what else
 * [chat] hides or makes a mention, and on [loadedMessages].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RuleEditorPage(
    rule: ChatRule?,
    savedRules: List<ChatRule>,
    chat: ChatSnapshot,
    loadedMessages: suspend () -> List<ChatItem>,
    onSave: (ChatRule) -> Unit,
    onBack: () -> Unit,
) {
    var draft by rememberSaveable(stateSaver = RuleSaver) {
        mutableStateOf(rule ?: ChatRule(id = UUID.randomUUID().toString(), pattern = ""))
    }
    KeepAppWhileOpen()
    val toSave = remember(draft) { draft.forSaving() }
    val problem = remember(toSave.pattern, toSave.regex) {
        if (toSave.regex) RuleEngine.problem(toSave.pattern) else null
    }
    // One from before there was a limit keeps its length.
    val maxPattern = remember { maxOf(RuleRepository.MAX_PATTERN, draft.pattern.length) }
    // A switched-off rule may keep a pattern still being worked on.
    val canSave = toSave.isComplete && !(draft.enabled && problem != null)
    val focus = remember { FocusRequester() }
    // A rule by role has no field to focus. A new one is one already when the phone was turned.
    LaunchedEffect(Unit) { if (rule == null && draft.target != RuleTarget.Role) focus.requestFocus() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (rule == null) R.string.rule_new else R.string.rule_edit)) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
                actions = {
                    TextButton(onClick = { onSave(toSave) }, enabled = canSave) {
                        Text(stringResource(R.string.save))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .consumeWindowInsets(padding)
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            Label(R.string.rule_target)
            ChipRow(
                entries = listOf(
                    RuleTarget.Message to R.string.rule_target_message,
                    RuleTarget.Author to R.string.rule_target_author,
                    RuleTarget.Any to R.string.rule_target_any,
                    RuleTarget.Role to R.string.rule_target_role,
                ),
                selected = draft.target,
                onSelect = { draft = draft.copy(target = it) },
            )

            if (draft.target == RuleTarget.Role) {
                Label(R.string.rule_target_role)
                ChipRow(
                    entries = AuthorRole.entries.map { it to it.label },
                    selected = draft.role,
                    onSelect = { draft = draft.copy(role = it) },
                )
            } else {
                OutlinedTextField(
                    value = draft.pattern,
                    onValueChange = { draft = draft.copy(pattern = it.take(maxPattern)) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.rule_pattern)) },
                    isError = problem != null,
                    supportingText = {
                        Text(
                            stringResource(
                                when {
                                    problem == PatternProblem.Broken -> R.string.rule_pattern_broken_hint
                                    problem == PatternProblem.Unsupported -> R.string.rule_pattern_unsupported_hint
                                    draft.regex -> R.string.rule_pattern_regex_hint
                                    else -> R.string.rule_pattern_hint
                                },
                            ),
                        )
                    },
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.None,
                        imeAction = ImeAction.Done,
                    ),
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).focusRequester(focus),
                )

                SwitchRow(R.string.rule_regex, R.string.rule_regex_hint, draft.regex) { draft = draft.copy(regex = it) }
            }

            // Silence and unmention share a chip; the switch below picks one.
            val silences = draft.action == RuleAction.Silence || draft.action == RuleAction.Unmention
            Label(R.string.rule_action)
            ChipRow(
                entries = listOf(
                    RuleAction.Highlight to R.string.rule_action_highlight,
                    RuleAction.Notify to R.string.rule_action_notify,
                    RuleAction.Unmention to R.string.rule_action_dont_notify,
                    RuleAction.Hide to R.string.rule_action_hide,
                ),
                selected = if (silences) RuleAction.Unmention else draft.action,
                onSelect = { if (!(silences && it == RuleAction.Unmention)) draft = draft.copy(action = it) },
            )
            if (silences) {
                SwitchRow(R.string.rule_keep_mention, R.string.rule_keep_mention_hint, draft.action == RuleAction.Silence) {
                    draft = draft.copy(action = if (it) RuleAction.Silence else RuleAction.Unmention)
                }
            }

            if (draft.action == RuleAction.Hide && draft.target != RuleTarget.Message) {
                Text(
                    stringResource(R.string.rule_hide_whispers),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }

            // Hidden messages are never drawn, and a silencing rule adds no highlight of its own.
            if (draft.action == RuleAction.Highlight || draft.action == RuleAction.Notify) {
                Label(R.string.rule_color)
                ColorRow(draft.color) { draft = draft.copy(color = it) }
            }

            OutlinedTextField(
                value = draft.channel.orEmpty(),
                onValueChange = { draft = draft.copy(channel = ChatRule.channelLogin(it)) },
                singleLine = true,
                label = { Text(stringResource(R.string.rule_channel)) },
                supportingText = { Text(stringResource(R.string.rule_channel_hint)) },
                keyboardOptions = KeyboardOptions(
                    capitalization = KeyboardCapitalization.None,
                    imeAction = ImeAction.Done,
                ),
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
            RuleTry(toSave, savedRules, chat, loadedMessages)
            Spacer(Modifier.height(16.dp))
        }
    }
}

/**
 * Trimmed, and without what the chosen target and action do not use, such as a pattern in a rule by
 * role or a color the rule list would show for nothing.
 */
private fun ChatRule.forSaving() = copy(
    pattern = if (target == RuleTarget.Role) "" else pattern.trim(),
    regex = regex && target != RuleTarget.Role,
    role = role.takeIf { target == RuleTarget.Role },
    color = color.takeIf { action == RuleAction.Highlight || action == RuleAction.Notify },
)

internal val AuthorRole.label: Int
    get() = when (this) {
        AuthorRole.Broadcaster -> R.string.role_broadcaster
        AuthorRole.Moderator -> R.string.role_moderator
        AuthorRole.Vip -> R.string.role_vip
        AuthorRole.Subscriber -> R.string.badge_kind_subscriber
        AuthorRole.Founder -> R.string.badge_kind_founder
        AuthorRole.Staff -> R.string.role_staff
    }

@Composable
private fun SwitchRow(title: Int, hint: Int, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 8.dp)
            .toggleable(checked, role = Role.Switch, onValueChange = onCheckedChange),
    ) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(title))
            Text(
                stringResource(hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        SettingsSwitch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun Label(res: Int) {
    Spacer(Modifier.height(16.dp))
    Text(
        stringResource(res),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun <T> ChipRow(entries: List<Pair<T, Int>>, selected: T, onSelect: (T) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()),
    ) {
        entries.forEach { (value, label) ->
            FilterChip(
                selected = value == selected,
                onClick = { onSelect(value) },
                label = { Text(stringResource(label)) },
            )
        }
    }
}

@Composable
private fun ColorRow(selected: Int?, onSelect: (Int?) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()),
    ) {
        RULE_COLORS.forEach { option ->
            val color = option?.let { Color(it) } ?: scheme.surfaceContainerHighest
            val name = option?.let { colorName(it) } ?: stringResource(R.string.settings_highlight_color)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(color)
                    .then(if (option == selected) Modifier.border(3.dp, scheme.onSurface, CircleShape) else Modifier)
                    .selectable(option == selected, role = Role.RadioButton, onClick = { onSelect(option) })
                    .semantics { contentDescription = name },
            ) {
                if (option == selected) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = if (color.luminance() > 0.5f) Color.Black else Color.White,
                    )
                }
            }
        }
    }
}

/**
 * A made-up message to try [rule] on, and the loaded messages the rule finds. Nothing is sent,
 * changed or notified.
 */
@Composable
private fun RuleTry(
    rule: ChatRule,
    savedRules: List<ChatRule>,
    chat: ChatSnapshot,
    loadedMessages: suspend () -> List<ChatItem>,
) {
    var text by rememberSaveable { mutableStateOf("") }
    var author by rememberSaveable { mutableStateOf("") }
    var authorRole by rememberSaveable { mutableStateOf<AuthorRole?>(null) }
    var inRuleChannel by rememberSaveable { mutableStateOf(true) }
    val ruleChannel = rule.channel

    Label(R.string.rule_try)
    Text(
        stringResource(R.string.rule_try_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    OutlinedTextField(
        value = text,
        onValueChange = { text = it },
        singleLine = true,
        label = { Text(stringResource(R.string.rule_target_message)) },
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    OutlinedTextField(
        value = author,
        onValueChange = { author = it },
        singleLine = true,
        label = { Text(stringResource(R.string.rule_target_author)) },
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None),
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
    )
    val byRole = rule.target == RuleTarget.Role || savedRules.any { it.enabled && it.target == RuleTarget.Role }
    if (byRole) {
        ChipRow(
            entries = listOf(null to R.string.rule_try_no_role) + AuthorRole.entries.map { it to it.label },
            selected = authorRole,
            onSelect = { authorRole = it },
        )
    }
    if (ruleChannel != null) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
            FilterChip(
                selected = inRuleChannel,
                onClick = { inRuleChannel = true },
                label = { Text(stringResource(R.string.rule_try_in_channel, ruleChannel)) },
            )
            FilterChip(
                selected = !inRuleChannel,
                onClick = { inRuleChannel = false },
                label = { Text(stringResource(R.string.rule_try_other_channel)) },
            )
        }
    }

    // A channel no rule can be limited to stands for "another channel".
    val channel = if (ruleChannel != null && inRuleChannel) ruleChannel else ""
    val triedRole = authorRole.takeIf { byRole }
    if (rule.isComplete && (text.isNotBlank() || author.isNotBlank() || triedRole != null)) {
        val preview = remember(rule, savedRules, chat, channel, author, text, triedRole) {
            RulePreview.of(rule, savedRules, channel, author, text, chat, triedRole)
        }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    when (preview.outcome) {
                        is RuleOutcome.Unusable -> stringResource(R.string.rule_try_unusable)
                        RuleOutcome.NoMatch -> stringResource(R.string.rule_try_no_match)
                        RuleOutcome.OtherChannel -> stringResource(R.string.rule_try_other, ruleChannel.orEmpty())
                        RuleOutcome.OwnMessage -> stringResource(R.string.rule_try_own)
                        RuleOutcome.Matches -> stringResource(R.string.rule_try_matches)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    stringResource(
                        when (preview.result) {
                            RuleResult.Shown -> R.string.rule_try_shown
                            RuleResult.Highlighted -> R.string.rule_try_highlighted
                            RuleResult.Notifies -> R.string.rule_try_notifies
                            RuleResult.Silent -> R.string.rule_try_silent
                            RuleResult.Hidden -> R.string.rule_try_hidden
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    val loaded by produceState(emptyList<ChatItem>()) { value = loadedMessages() }
    // Tried off the main thread: a regex over a few hundred messages on every keystroke.
    val found by produceState<List<ChatItem>?>(null, rule, loaded) {
        value = if (!rule.isComplete || loaded.isEmpty()) null
        else withContext(Dispatchers.Default) { RulePreview.matchesIn(rule, loaded) }
    }
    found?.let { matches ->
        Text(
            pluralStringResource(R.plurals.rule_try_found, matches.size, matches.size),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
        matches.takeLast(FOUND_SHOWN).forEach { item ->
            Text(
                "${item.displayName ?: item.login}: ${item.text}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** How many of the loaded messages a rule finds are listed under the count. */
private const val FOUND_SHOWN = 3
