package me.lesh.chatter.ui.mod

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import me.lesh.chatter.R
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.chat.UnbanRequest
import me.lesh.chatter.net.AppJson
import me.lesh.chatter.ui.Form
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.pill.showPill
import me.lesh.chatter.ui.pillOf
import me.lesh.chatter.ui.rememberFormDraft
import me.lesh.chatter.ui.screenViewModel
import java.util.Locale

/** The open unban requests of [channel], over the chat; asked for again each time it opens. */
@Composable
fun UnbanRequestsScreen(channel: String, onBack: () -> Unit) {
    val vm = screenViewModel(key = channel) { c ->
        val requests = c.chat.unbanRequests
        val openedAs = c.auth.account?.userId
        UnbanRequestsViewModel(
            channel = channel,
            channelInfo = c.channels.info,
            pending = requests.pending,
            loginAllows = { requests.allowed },
            load = { requests.load(channel) },
            resolve = { request, approve, answer -> requests.resolve(channel, request, approve, answer, openedAs) },
            lastingScope = c.scope,
        )
    }
    val snackbar = remember { SnackbarHostState() }
    // Not context.resources, which does not follow a language change.
    val resources = LocalResources.current
    LaunchedEffect(vm, resources) {
        vm.messages.collect { launch { snackbar.showPill(pillOf(it, resources)) } }
    }
    val requests by vm.requests.collectAsStateWithLifecycle()
    UnbanRequestsPage(
        channelName = vm.channelName.collectAsStateWithLifecycle().value,
        requests = requests.list,
        loading = requests.loading,
        allowed = vm.allowed,
        onAnswer = vm::answer,
        onBack = onBack,
        snackbar = snackbar,
    )
}

/** What the user is about to do with a request, asked in a sheet. */
@Serializable
private data class PendingAnswer(val request: UnbanRequest, val approve: Boolean)

/** Keeps the sheet and the answer typed in it open through a turn of the phone. */
private val PendingAnswerSaver = Saver<PendingAnswer?, String>(
    save = { pending -> pending?.let { AppJson.encodeToString(it) } },
    restore = { AppJson.decodeFromString<PendingAnswer>(it) },
)

/**
 * [requests] waiting in [channelName], oldest first, each with what the chatter wrote and, for the
 * broadcaster, when and why they were banned. Null when Twitch did not list them, or not yet while
 * [loading]. Unbanning or turning one down asks first and takes an answer the chatter sees. Without
 * [allowed] the login is too old, and the page says how to fix that.
 */
@Composable
internal fun UnbanRequestsPage(
    channelName: String,
    requests: List<UnbanRequest>?,
    loading: Boolean,
    allowed: Boolean,
    onAnswer: (UnbanRequest, approve: Boolean, answer: String?) -> Unit,
    onBack: () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    now: Long = System.currentTimeMillis(),
) {
    var asking by rememberSaveable(stateSaver = PendingAnswerSaver) { mutableStateOf(null) }
    asking?.let { pending ->
        AnswerSheet(pending, onConfirm = { answer -> onAnswer(pending.request, pending.approve, answer) }, onDismiss = { asking = null })
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { MessagePillHost(snackbar) },
        topBar = {
            ChatPageBar(R.string.unban_requests_title, channelName, onBack)
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when {
                !allowed -> EmptyPage(R.drawable.ic_lock_open, stringResource(R.string.unban_requests_scopes))
                requests == null && loading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                requests == null -> EmptyPage(R.drawable.ic_lock_open, stringResource(R.string.unban_requests_failed))
                requests.isEmpty() -> EmptyPage(
                    R.drawable.ic_lock_open,
                    stringResource(R.string.unban_requests_empty_hint, channelName),
                    title = stringResource(R.string.unban_requests_empty),
                )
                else -> LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    items(requests, key = { it.id }) { request ->
                        RequestCard(
                            request,
                            now,
                            onUnban = { asking = PendingAnswer(request, approve = true) },
                            onDeny = { asking = PendingAnswer(request, approve = false) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RequestCard(request: UnbanRequest, now: Long, onUnban: () -> Unit, onDeny: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(request.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(
            withTime(R.string.unban_requests_asked, request.askedAt, now),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (request.text.isNotBlank()) {
            Text(request.text, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 8.dp))
        }
        request.bannedAt?.let { bannedAt ->
            val banned = withTime(R.string.unban_requests_banned, bannedAt, now)
            Text(
                request.banReason?.let { stringResource(R.string.mod_reason, "$banned.", it) } ?: banned,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        ) {
            val deny = stringResource(R.string.unban_requests_deny_one, request.name)
            val unban = stringResource(R.string.unban_requests_unban_one, request.name)
            TextButton(onClick = onDeny, modifier = Modifier.semantics { contentDescription = deny }) {
                Text(stringResource(R.string.unban_requests_deny))
            }
            FilledTonalButton(onClick = onUnban, modifier = Modifier.semantics { contentDescription = unban }) {
                Text(stringResource(R.string.unban_requests_unban))
            }
        }
    }
}

@Composable
private fun AnswerSheet(pending: PendingAnswer, onConfirm: (String?) -> Unit, onDismiss: () -> Unit) {
    val name = pending.request.name
    val draft = rememberFormDraft(Form.UnbanAnswer, "${pending.request.id}/${pending.approve}")
    var answer by draft.field("answer", "")
    FormSheet(
        title = stringResource(if (pending.approve) R.string.unban_requests_unban_title else R.string.unban_requests_deny_title, name),
        text = if (pending.approve) null else stringResource(R.string.unban_requests_deny_text, name),
        confirmLabel = stringResource(if (pending.approve) R.string.unban_requests_unban else R.string.unban_requests_deny),
        onConfirm = { onConfirm(answer.trim().ifEmpty { null }) },
        onDismiss = onDismiss,
        draft = draft,
    ) {
        item(key = "answer") {
            OutlinedTextField(
                value = answer,
                // Twitch takes an answer as long as a message.
                onValueChange = { answer = SendLimits.cut(it) },
                label = { Text(stringResource(R.string.unban_requests_answer)) },
                supportingText = { Text(stringResource(R.string.unban_requests_answer_hint, name)) },
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
            )
        }
    }
}

/** The bar of a page about one chat: what it shows, over the chat's name. */
@Composable
internal fun ChatPageBar(title: Int, subtitle: String, onBack: () -> Unit, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(
        title = {
            Column {
                Text(stringResource(title))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
        },
        actions = actions,
    )
}

/** What a page of the mod tools shows instead of its list. */
@Composable
internal fun EmptyPage(icon: Int, text: String?, title: String? = null) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                ImageVector.vectorResource(icon),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(40.dp),
            )
            title?.let { Text(it, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center) }
            text?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** [res] with how long ago [at] was. */
@Composable
private fun withTime(res: Int, at: Long, now: Long): String {
    // By a phone whose clock is behind Twitch's, a new request comes from the future.
    val past = at.coerceAtMost(now)
    val ago = DateUtils.getRelativeTimeSpanString(past, now, DateUtils.MINUTE_IN_MILLIS).toString()
    return fillInTime(stringResource(res), ago, age = now - past, LocalLocale.current.platformLocale)
}

/**
 * [template] with [ago] in it. Android writes that as the start of a sentence ("Yesterday", "Vor 3
 * Stunden"), so it is lowercased where the text puts something before it. From an [age] of a week on
 * it is a date, which keeps its capital: "Oct 31".
 */
internal fun fillInTime(template: String, ago: String, age: Long, locale: Locale): String {
    val lowercased = !template.startsWith(TIME) && age < DateUtils.WEEK_IN_MILLIS
    return template.replace(TIME, if (lowercased) ago.replaceFirstChar { it.lowercase(locale) } else ago)
}

private const val TIME = "%1\$s"
