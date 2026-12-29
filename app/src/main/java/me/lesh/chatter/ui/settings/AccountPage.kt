package me.lesh.chatter.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import me.lesh.chatter.R
import me.lesh.chatter.auth.Account
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.EndedLogin
import me.lesh.chatter.ui.FormSheet
import me.lesh.chatter.ui.LocalTimeZone
import me.lesh.chatter.util.longDay
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The active account and the others to switch to. Chatter holds several Twitch logins at once (a
 * main account and a bot, two streamers sharing a phone); one is connected at a time.
 *
 * Everything on the profile card is stored with the login and works offline; see
 * [me.lesh.chatter.auth.AuthRepository.refreshProfiles].
 */
@Composable
internal fun AccountPage(
    vm: AccountsViewModel,
    onAddAccount: () -> Unit,
    onAddAccountWithToken: () -> Unit,
    onReauthorize: () -> Unit,
    onLogInAgain: (userId: String) -> Unit,
) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    // The state, not the list: switching changes the active account without changing the list.
    val auth by vm.authState.collectAsStateWithLifecycle()
    val ended by vm.endedLogins.collectAsStateWithLifecycle()
    val ending by vm.endingLogins.collectAsStateWithLifecycle()
    val active = (auth as? AuthState.LoggedIn)?.account ?: run {
        if (auth is AuthState.Guest) {
            GuestCard(onLogIn = vm::leaveGuest)
            EndedLogins(ended, vm.imageLoader, onLogIn = onAddAccount, onRemove = vm::remove)
        }
        return
    }
    var loggingOutId by rememberSaveable { mutableStateOf<String?>(null) }

    ProfileCard(active, vm.imageLoader)
    AccountsGroup(
        accounts = accounts,
        active = active,
        imageLoader = vm.imageLoader,
        onSwitch = vm::switchTo,
        onAdd = onAddAccount,
        onAddWithToken = onAddAccountWithToken,
        onLogout = { loggingOutId = it.userId },
    )
    EndedLogins(ended, vm.imageLoader, onLogIn = onAddAccount, onRemove = vm::remove)
    ending.forEach { account -> EndingLoginCard(account, vm.imageLoader) { onLogInAgain(account.userId) } }
    // Logging in again brings the missing scopes too.
    if (active.missingScopes.isNotEmpty() && ending.none { it.userId == active.userId }) MissingScopesCard(onReauthorize)
    SettingsGroup { item(R.string.logout) { LogoutItem(active.name) { loggingOutId = active.userId } } }

    accounts.firstOrNull { it.userId == loggingOutId }?.let { target ->
        val last = accounts.size == 1
        FormSheet(
            title = stringResource(R.string.account_logout_title, target.name),
            text = stringResource(if (last) R.string.account_logout_last_text else R.string.account_logout_text),
            confirmLabel = stringResource(R.string.logout),
            onConfirm = { vm.remove(target.userId) },
            onDismiss = { loggingOutId = null },
            destructive = true,
        )
    }
}

/** A card for each account whose login ended, and the question before one is removed. */
@Composable
private fun EndedLogins(
    ended: List<EndedLogin>,
    imageLoader: ImageLoader,
    onLogIn: () -> Unit,
    onRemove: (userId: String) -> Unit,
) {
    var removingId by rememberSaveable { mutableStateOf<String?>(null) }
    ended.forEach { login -> EndedLoginCard(login, imageLoader, onLogIn) { removingId = login.userId } }
    ended.firstOrNull { it.userId == removingId }?.let { target ->
        FormSheet(
            title = stringResource(R.string.account_remove_title, target.name),
            text = stringResource(R.string.account_remove_text),
            confirmLabel = stringResource(R.string.account_remove),
            onConfirm = { onRemove(target.userId) },
            onDismiss = { removingId = null },
            destructive = true,
        )
    }
}

@Composable
internal fun EndedLoginCard(
    ended: EndedLogin,
    imageLoader: ImageLoader,
    onLogIn: () -> Unit,
    onRemove: () -> Unit,
) = LoginCard(ended.name, ended.avatarUrl, stringResource(R.string.account_ended_text), imageLoader, onLogIn) {
    val remove = stringResource(R.string.keyword_remove, ended.name)
    TextButton(onClick = onRemove, modifier = Modifier.semantics { contentDescription = remove }) {
        Text(stringResource(R.string.account_remove))
    }
}

/** An account whose login ends within a week, with the way to one that renews itself. */
@Composable
internal fun EndingLoginCard(account: Account, imageLoader: ImageLoader, onLogIn: () -> Unit) = LoginCard(
    account.name,
    account.avatarUrl,
    stringResource(R.string.login_ending_text, longDay(LocalContext.current, account.expiresAt, LocalTimeZone.current)),
    imageLoader,
    onLogIn,
)

/** One account, what is wrong with its login, and the button to log in again. */
@Composable
private fun LoginCard(
    name: String,
    avatarUrl: String,
    text: String,
    imageLoader: ImageLoader,
    onLogIn: () -> Unit,
    moreActions: @Composable () -> Unit = {},
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(avatarUrl, imageLoader, 48.dp)
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val logIn = stringResource(R.string.account_reauthorize_one, name)
                Button(onClick = onLogIn, modifier = Modifier.semantics { contentDescription = logIn }) {
                    Text(stringResource(R.string.account_reauthorize))
                }
                moreActions()
            }
        }
    }
}

/** Shown to guests instead of an account: what reading without one lacks, and the way to log in. */
@Composable
private fun GuestCard(onLogIn: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(
                stringResource(R.string.account_guest_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.account_guest_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onLogIn) { Text(stringResource(R.string.login_button)) }
        }
    }
}

/** Keep the account in reach while scrolling. Profile details live on the account page. */
@Composable
internal fun AccountAction(auth: AuthState, imageLoader: ImageLoader, onOpen: () -> Unit) {
    when (auth) {
        is AuthState.LoggedIn -> {
            val account = auth.account
            val copyId = copyIdAction(account)
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier.size(48.dp).clip(CircleShape).combinedClickable(
                    onClick = onOpen,
                    onClickLabel = stringResource(R.string.settings_account),
                    onLongClick = copyId,
                    onLongClickLabel = stringResource(R.string.account_copy_id),
                ),
            ) {
                Avatar(account.avatarUrl, imageLoader, 36.dp, contentDescription = account.name)
            }
        }
        AuthState.Guest -> TextButton(onClick = onOpen) { Text(stringResource(R.string.settings_guest_login)) }
        else -> Unit
    }
}

@Suppress("DEPRECATION")
@Composable
private fun copyIdAction(account: Account): () -> Unit {
    val clipboard = LocalClipboardManager.current
    return { clipboard.setText(AnnotatedString(account.userId)) }
}

/** Holding the profile card copies the Twitch id for bug reports and supporter claims. */
@Composable
private fun ProfileCard(account: Account, imageLoader: ImageLoader) {
    val copyLabel = stringResource(R.string.account_copy_id)
    val copyId = copyIdAction(account)
    val subtitle = listOfNotNull(
        broadcasterType(account.broadcasterType),
        account.following?.let { pluralStringResource(R.plurals.account_following_summary, it, it) },
    ).joinToString(" · ")

    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                // Only a long press acts here, so avoid a tap ripple.
                .pointerInput(account.userId) { detectTapGestures(onLongPress = { copyId() }) }
                .semantics { onLongClick(copyLabel) { copyId(); true } }
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Avatar(account.avatarUrl, imageLoader, 72.dp)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                // On the name's baseline: the two sizes have different line heights, so their
                // bottoms do not line up.
                Row {
                    Text(
                        account.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false).alignByBaseline(),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        stringResource(R.string.account_id, account.userId),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.alignByBaseline(),
                    )
                }
                formatDate(account.createdAt)?.let { created ->
                    Text(
                        stringResource(R.string.user_created, created),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (subtitle.isNotEmpty()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun broadcasterType(type: String): String? = when (type) {
    "partner" -> stringResource(R.string.user_partner)
    "affiliate" -> stringResource(R.string.user_affiliate)
    else -> null
}

/**
 * All logins as a row of avatars; a ring marks the active one, a tap switches. Holding logs out;
 * the row scrolls when it does not fit.
 */
@Composable
internal fun AccountsGroup(
    accounts: List<Account>,
    active: Account,
    imageLoader: ImageLoader,
    onSwitch: (String) -> Unit,
    onAdd: () -> Unit,
    onAddWithToken: () -> Unit,
    onLogout: (Account) -> Unit,
) {
    SettingsGroup(R.string.settings_group_accounts) {
        item {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 12.dp),
            ) {
                accounts.forEach { account ->
                    AccountFace(
                        account = account,
                        selected = account.userId == active.userId,
                        imageLoader = imageLoader,
                        onSwitch = { onSwitch(account.userId) },
                        onLogout = { onLogout(account) },
                    )
                }
                AddFace(onAdd, onAddWithToken)
            }
        }
    }
}

/** In a group of its own, so it is not hit while switching accounts. */
@Composable
internal fun LogoutItem(name: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(R.string.logout), color = MaterialTheme.colorScheme.error) },
        supportingContent = { Text(name) },
        leadingContent = {
            CategoryIcon(
                Icons.AutoMirrored.Filled.ExitToApp,
                container = MaterialTheme.colorScheme.errorContainer,
                tint = MaterialTheme.colorScheme.onErrorContainer,
            )
        },
        colors = transparentItem(),
        modifier = Modifier.tileClickable(onClick = onClick),
    )
}

/**
 * Shown when the active login lacks scopes Chatter uses (a login from an older version). Tokens
 * cannot gain scopes, so the user has to log in again; see [me.lesh.chatter.auth.TwitchScopes].
 */
@Composable
private fun MissingScopesCard(onReauthorize: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 18.dp)) {
            Text(
                stringResource(R.string.account_scopes_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                stringResource(R.string.account_scopes_text),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))
            Button(onClick = onReauthorize) { Text(stringResource(R.string.account_reauthorize)) }
        }
    }
}

/** One account in the switcher: avatar, a ring when active, and its name. */
@Composable
private fun AccountFace(
    account: Account,
    selected: Boolean,
    imageLoader: ImageLoader,
    onSwitch: () -> Unit,
    onLogout: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .combinedClickable(
                onClick = { if (!selected) onSwitch() },
                onLongClick = onLogout,
                onClickLabel = stringResource(R.string.account_switch_to, account.name),
                onLongClickLabel = stringResource(R.string.logout),
            )
            .padding(8.dp)
            .widthIn(max = 88.dp),
    ) {
        Box {
            Avatar(
                avatarUrl = account.avatarUrl,
                imageLoader = imageLoader,
                size = 64.dp,
                contentDescription = if (selected) stringResource(R.string.account_active) else null,
                modifier = Modifier.border(
                    if (selected) 3.dp else 1.dp,
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                    CircleShape,
                ),
            )
            LoginBadge(account, Modifier.align(Alignment.BottomEnd))
        }
        Spacer(Modifier.height(6.dp))
        Text(
            account.name,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** On the avatar: arrows for a login that renews itself, a clock for one that ends. */
@Composable
private fun LoginBadge(account: Account, modifier: Modifier) {
    val ends = account.expiresAt.takeIf { it != 0L && it != Long.MAX_VALUE }
    Icon(
        painterResource(if (account.renewsItself) R.drawable.ic_autorenew else R.drawable.ic_schedule),
        contentDescription = when {
            account.renewsItself -> stringResource(R.string.account_login_renews)
            ends != null -> stringResource(R.string.account_login_ends, longDay(LocalContext.current, ends, LocalTimeZone.current))
            else -> stringResource(R.string.account_login_renews_not)
        },
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier
            .size(22.dp)
            // In the group's color, which sets the badge off from the picture.
            .background(MaterialTheme.colorScheme.surfaceContainer, CircleShape)
            .padding(3.dp),
    )
}

/** The last entry in the row: add another Twitch login. */
@Composable
private fun AddFace(onAdd: () -> Unit, onAddWithToken: () -> Unit) {
    val haptics = LocalHapticFeedback.current
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            // Holding it opens the token login, the same quiet fallback as holding the logo on the
            // login screen.
            .combinedClickable(
                onClick = onAdd,
                onLongClick = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onAddWithToken()
                },
            )
            .padding(8.dp)
            .widthIn(max = 88.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(64.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape),
        ) {
            Icon(Icons.Default.Add, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.account_add_short),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** An account's Twitch avatar, or a placeholder until it is known. */
@Composable
private fun Avatar(
    avatarUrl: String,
    imageLoader: ImageLoader,
    size: Dp,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val shape = Modifier
        .size(size)
        .clip(CircleShape)
        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        .then(modifier)
    if (avatarUrl.isEmpty()) {
        Box(contentAlignment = Alignment.Center, modifier = shape) {
            Icon(
                Icons.Default.AccountCircle,
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(size * 0.7f),
            )
        }
    } else {
        AsyncImage(
            model = avatarUrl,
            contentDescription = contentDescription,
            imageLoader = imageLoader,
            modifier = shape,
        )
    }
}

private fun formatDate(iso: String?): String? = iso?.takeIf { it.isNotEmpty() }?.let {
    runCatching {
        Instant.parse(it).atZone(ZoneId.systemDefault()).toLocalDate()
            .format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))
    }.getOrNull()
}
