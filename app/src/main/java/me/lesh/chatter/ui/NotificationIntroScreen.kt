package me.lesh.chatter.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import me.lesh.chatter.R
import android.provider.Settings as AndroidSettings

/** Whether Android lets Chatter show notifications at all. */
fun notificationsAllowed(context: Context): Boolean = NotificationManagerCompat.from(context).areNotificationsEnabled()

/** The system page where the user turns Chatter's notifications on or off. */
fun openNotificationSettings(context: Context) {
    runCatching {
        context.startActivity(
            Intent(AndroidSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }
}

/**
 * Shown once after the first login, before Android's own question: what Chatter would notify about,
 * so the permission is not refused out of habit.
 */
@Composable
fun NotificationIntroScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val activity = LocalActivity.current
    // Android refuses without a dialog once the user has refused twice; then only the system setting
    // is left. An answered dialog changes whether Android wants a reason shown, and a dismissed one
    // takes longer than a refusal without dialog.
    var askedAt by remember { mutableLongStateOf(0L) }
    var reasonBefore by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val reasonAfter = activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
        val noDialog = !reasonBefore && !reasonAfter && SystemClock.elapsedRealtime() - askedAt < SILENT_REFUSAL_MS
        if (!granted && noDialog) openNotificationSettings(context)
        onDone()
    }
    IntroScreen(
        icon = Icons.Default.Notifications,
        title = R.string.notification_intro_title,
        text = R.string.notification_intro_text,
        allowLabel = R.string.notification_intro_allow,
        onAllow = {
            askedAt = SystemClock.elapsedRealtime()
            reasonBefore = activity?.shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS) == true
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        },
        laterLabel = R.string.notification_intro_later,
        onLater = onDone,
        settingsHint = R.string.notification_intro_settings_hint,
    ) {
        IntroPoint(Icons.Default.Star, R.string.notification_intro_mentions)
        IntroPoint(Icons.Default.Email, R.string.notification_intro_whispers)
        IntroPoint(Icons.Default.Refresh, R.string.notification_intro_connection)
    }
}

/** A question asked once on a screen of its own: what it is about in [points], and a yes or no. */
@Composable
internal fun IntroScreen(
    icon: ImageVector,
    title: Int,
    text: Int,
    allowLabel: Int,
    onAllow: () -> Unit,
    laterLabel: Int,
    onLater: () -> Unit,
    settingsHint: Int,
    points: @Composable () -> Unit,
) {
    // A Surface, not a background: the text takes its color from it.
    Surface(Modifier.fillMaxSize()) {
        BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
            // At least the screen's height, so the explanation sits in the middle and the buttons at
            // the bottom; a small screen scrolls instead.
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .heightIn(min = maxHeight)
                    .padding(horizontal = 28.dp, vertical = 32.dp),
            ) {
                Spacer(Modifier.height(0.dp))
                IntroExplanation(icon, title, text, points)
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(top = 28.dp)) {
                    Button(onClick = onAllow, modifier = Modifier.fillMaxWidth()) { Text(stringResource(allowLabel)) }
                    TextButton(onClick = onLater, modifier = Modifier.fillMaxWidth()) { Text(stringResource(laterLabel)) }
                    Text(
                        stringResource(settingsHint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun IntroExplanation(icon: ImageVector, title: Int, text: Int, points: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(88.dp)
                .background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        ) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(44.dp))
        }
        Spacer(Modifier.height(24.dp))
        Text(
            stringResource(title),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(text),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(28.dp))
        Column(verticalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.fillMaxWidth()) { points() }
    }
}

@Composable
internal fun IntroPoint(icon: ImageVector, text: Int) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 2.dp))
        Spacer(Modifier.width(16.dp))
        // As high as the icon with its padding, so a single line sits level with the icon. A longer
        // text starts at the top, beside it.
        Box(Modifier.heightIn(min = 28.dp), contentAlignment = Alignment.CenterStart) {
            // Balanced lines, so a point that wraps leaves no word alone on its last line.
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium.copy(lineBreak = LineBreak.Heading))
        }
    }
}

/** Faster than anybody reads a permission dialog. */
internal const val SILENT_REFUSAL_MS = 400L
