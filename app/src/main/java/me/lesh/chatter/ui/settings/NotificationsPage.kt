package me.lesh.chatter.ui.settings

import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.net.HelixFollowedChannel
import me.lesh.chatter.service.BatteryRestrictions
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.SettingsSubPage
import me.lesh.chatter.ui.channels.ChannelAvatar
import me.lesh.chatter.ui.notificationsAllowed
import me.lesh.chatter.ui.openNotificationSettings

/** Only current restrictions replace the home summary. A past stop can already be resolved. */
internal data class NotificationStatus(val allowed: Boolean, val battery: BatteryRestrictions) {
    val warning: Int? get() = when {
        !allowed -> R.string.notifications_off_title
        battery.restricted -> R.string.background_restricted_title
        else -> null
    }
}

@Composable
internal fun notificationStatus(vm: MainViewModel): NotificationStatus {
    val context = LocalContext.current
    val battery by vm.batteryRestrictions.collectAsStateWithLifecycle()
    var notificationsOn by remember { mutableStateOf(notificationsAllowed(context)) }
    // The cards' buttons lead into the system settings; check again on return.
    LifecycleResumeEffect(Unit) {
        vm.refreshBatteryRestrictions()
        notificationsOn = notificationsAllowed(context)
        onPauseOrDispose { }
    }
    return NotificationStatus(notificationsOn, battery)
}

@Composable
internal fun NotificationsPage(settings: Settings, vm: SettingsViewModel, main: MainViewModel, open: (SettingsSubPage) -> Unit) {
    val context = LocalContext.current
    val status = notificationStatus(main)
    val stop by main.backgroundStop.collectAsStateWithLifecycle()
    if (!status.allowed) NotificationsOffCard()
    BackgroundCard(stop, status.battery, main::dismissBackgroundStop)
    MentionSettings(settings, open, vm::setReadWhenWritingElsewhere, vm::setSenderAvatars, vm::setBubbles)
    SettingsGroup(R.string.settings_group_live) {
        item(R.string.settings_live_notifications) {
            SwitchItem(R.string.settings_live_notifications, settings.liveNotifications, vm::setLiveNotifications, R.string.settings_live_notifications_hint)
        }
        // Without the switch the choice per channel changes nothing.
        if (settings.liveNotifications) {
            item(R.string.settings_live_channels) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.settings_live_channels)) },
                    supportingContent = { Text(stringResource(R.string.settings_live_channels_summary)) },
                    trailingContent = { NavChevron() },
                    colors = transparentItem(),
                    modifier = Modifier.tileClickable { open(SettingsSubPage.LiveChannels) },
                )
            }
        }
    }
    SettingsGroup(R.string.settings_group_background) {
        item(R.string.settings_close_with_app) {
            SwitchItem(R.string.settings_close_with_app, settings.closeWithApp, vm::setCloseWithApp, R.string.settings_close_with_app_hint)
        }
        item(R.string.settings_system_notifications) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_system_notifications)) },
                supportingContent = { Text(stringResource(R.string.settings_notifications_hint)) },
                trailingContent = { LeavesAppMark() },
                colors = transparentItem(),
                modifier = Modifier.tileClickable { openNotificationSettings(context) },
            )
        }
    }
}

@Composable
internal fun MentionSettings(
    settings: Settings,
    open: (SettingsSubPage) -> Unit,
    onReadWhenWritingElsewhere: (Boolean) -> Unit,
    onSenderAvatars: (Boolean) -> Unit,
    onBubbles: (Boolean) -> Unit,
) {
    SettingsGroup(R.string.settings_group_mentions) {
        item(R.string.settings_mention_channels) {
            ListItem(
                headlineContent = { Text(stringResource(R.string.settings_mention_channels)) },
                supportingContent = { Text(stringResource(R.string.settings_mention_channels_hint)) },
                trailingContent = { NavChevron() },
                colors = transparentItem(),
                modifier = Modifier.tileClickable { open(SettingsSubPage.MentionChannels) },
            )
        }
        item(R.string.settings_read_elsewhere) {
            SwitchItem(
                R.string.settings_read_elsewhere,
                settings.readWhenWritingElsewhere,
                onReadWhenWritingElsewhere,
                R.string.settings_read_elsewhere_hint,
            )
        }
        item(R.string.settings_sender_avatars) {
            SwitchItem(
                R.string.settings_sender_avatars,
                settings.senderAvatars,
                onSenderAvatars,
                R.string.settings_sender_avatars_hint,
            )
        }
        item(R.string.settings_bubbles) { SwitchItem(R.string.settings_bubbles, settings.bubbles, onBubbles, R.string.settings_bubbles_hint) }
    }
}

/** The same mention preferences that are available from each channel's menu. */
@Composable
internal fun MentionChannelsPage(vm: ChannelsViewModel) {
    val context = LocalContext.current
    val channels by vm.channels.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val muted by vm.muted.collectAsStateWithLifecycle()
    SettingsGroup(R.string.live_channels_in_list, hint = if (channels.isEmpty()) null else R.string.settings_mention_sound_hint) {
        if (channels.isEmpty()) item {
            ListItem(headlineContent = { Text(stringResource(R.string.no_channels_title)) }, colors = transparentItem())
        }
        channels.forEach { login ->
            item {
                ChannelAlertSwitch(
                    name = info[login]?.displayName ?: login,
                    on = login !in muted,
                    onChange = { vm.setNotify(login, it) },
                    onSoundSettings = { openMentionSettings(context, login) },
                ) {
                    ChannelAvatar(info[login], vm.imageLoader, 40.dp)
                }
            }
        }
    }
}

/** Which channels notify when they go live; see [me.lesh.chatter.channels.LiveAlertChoices]. */
@Composable
internal fun LiveChannelsPage(vm: ChannelsViewModel) {
    val channels by vm.channels.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val choices by vm.liveAlerts.collectAsStateWithLifecycle()
    var loading by remember { mutableStateOf(true) }
    // Null until loaded, and when Twitch did not answer.
    var follows by remember { mutableStateOf<List<HelixFollowedChannel>?>(null) }
    if (loading) LaunchedEffect(Unit) {
        follows = vm.followed()
        loading = false
    }

    val others = remember(follows, channels) {
        val inList = channels.toHashSet()
        follows?.filter { it.login !in inList }
    }
    SettingsLazyList {
        if (channels.isNotEmpty()) group(R.string.live_channels_in_list) {
            tiles("in-list", channels, key = { it }) { login ->
                ChannelAlertSwitch(info[login]?.displayName ?: login, choices.wanted(login, inList = true), { vm.setLiveAlert(login, it) }) {
                    ChannelAvatar(info[login], vm.imageLoader, 40.dp)
                }
            }
        }
        group(R.string.live_channels_followed, hint = liveAlertsHint(channels, others)) {
            when {
                loading -> tile("loading") {
                    ListItem(headlineContent = { Text(stringResource(R.string.live_channels_loading)) }, colors = transparentItem())
                }
                others == null -> tile("failed") {
                    ListItem(
                        headlineContent = { Text(stringResource(R.string.live_channels_failed)) },
                        trailingContent = { TextButton(onClick = { loading = true }) { Text(stringResource(R.string.live_channels_retry)) } },
                        colors = transparentItem(),
                    )
                }
                others.isEmpty() -> tile("none") {
                    ListItem(headlineContent = { Text(stringResource(R.string.live_channels_none)) }, colors = transparentItem())
                }
                else -> tiles("followed", others, key = { it.login }) { follow ->
                    ChannelAlertSwitch(follow.displayName.ifEmpty { follow.login }, choices.wanted(follow.login, inList = false), {
                        vm.setLiveAlert(follow.login, it)
                    })
                }
            }
        }
    }
}

/** For whoever can turn on alerts but added no channel: nothing keeps Chatter running in the background then. */
internal fun liveAlertsHint(channels: List<String>, others: List<HelixFollowedChannel>?): Int? =
    R.string.live_channels_background_hint.takeIf { channels.isEmpty() && !others.isNullOrEmpty() }

/** Followed channels outside the chat list come without a picture. */
@Composable
internal fun ChannelAlertSwitch(
    name: String,
    on: Boolean,
    onChange: (Boolean) -> Unit,
    onSoundSettings: (() -> Unit)? = null,
    avatar: (@Composable () -> Unit)? = null,
) {
    ListItem(
        headlineContent = { Text(name) },
        leadingContent = avatar,
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (onSoundSettings != null) {
                    IconButton(onClick = onSoundSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.settings_channel_sound, name))
                    }
                }
                SettingsSwitch(checked = on, onCheckedChange = null)
            }
        },
        colors = transparentItem(),
        modifier = Modifier.tileToggleable(on, onChange = onChange),
    )
}
