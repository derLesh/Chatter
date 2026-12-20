package me.lesh.chatter.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.service.ChatNotifier
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.addChannel
import me.lesh.chatter.ui.channels.AddChannelSheet
import me.lesh.chatter.ui.channels.CombineChannelsSheet
import me.lesh.chatter.ui.channels.ManageChannelsPage
import me.lesh.chatter.ui.channels.RenameChannelSheet
import me.lesh.chatter.ui.moderatedChannelsToAdd
import me.lesh.chatter.ui.moveChannel
import me.lesh.chatter.ui.removeChannel
import me.lesh.chatter.ui.renameChannel
import me.lesh.chatter.ui.saveGroup
import me.lesh.chatter.ui.searchChannels
import me.lesh.chatter.ui.setChannelNotify
import me.lesh.chatter.ui.setChannelUnreadVisible
import me.lesh.chatter.ui.twitchName

@Composable
internal fun ChannelsPage(vm: MainViewModel, settings: Settings) {
    val context = LocalContext.current
    val channels by vm.channels.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val customNames by vm.customNames.collectAsStateWithLifecycle()
    val muted by vm.mutedChannels.collectAsStateWithLifecycle()
    val hiddenUnread by vm.hiddenUnread.collectAsStateWithLifecycle()
    var renameTarget by remember { mutableStateOf<String?>(null) }
    var showAdd by rememberSaveable { mutableStateOf(false) }
    // Null while no dialog is open; the key of the combined chat being edited, or "" for a new one.
    var combineTarget by rememberSaveable { mutableStateOf<String?>(null) }

    SettingsGroup(R.string.settings_group_switching_channels) {
        item(R.string.settings_channel_tabs) {
            SwitchItem(
                R.string.settings_channel_tabs,
                settings.channelTabs,
                { vm.setChannelTabs(it) },
                R.string.settings_channel_tabs_hint,
            )
        }
        item(R.string.settings_unread_title_bar) {
            SwitchItem(
                R.string.settings_unread_title_bar,
                settings.unreadInTitleBar,
                { vm.setUnreadInTitleBar(it) },
                R.string.settings_unread_title_bar_hint,
            )
        }
        item(R.string.settings_carousel) {
            SwitchItem(
                R.string.settings_carousel, settings.carouselChannels,
                vm::setCarouselChannels, R.string.settings_carousel_hint,
            )
        }
    }
    ManageChannelsPage(
        pages = pages,
        groups = groups,
        info = info,
        muted = muted,
        hiddenUnread = hiddenUnread,
        imageLoader = vm.imageLoader,
        onMove = vm::moveChannel,
        onNotify = vm::setChannelNotify,
        onNotificationSettings = { login -> openMentionSettings(context, login) },
        onUnreadVisible = vm::setChannelUnreadVisible,
        onRename = { renameTarget = it },
        onRemove = vm::removeChannel,
        onAdd = { showAdd = true },
        onCombine = { combineTarget = "" },
        onEditGroup = { combineTarget = it },
    )
    renameTarget?.let { login ->
        RenameChannelSheet(
            login = login,
            currentName = customNames[login].orEmpty(),
            twitchName = vm.twitchName(login),
            onRename = { vm.renameChannel(login, it) },
            onDismiss = { renameTarget = null },
        )
    }
    if (showAdd) {
        AddChannelSheet(
            search = vm::searchChannels,
            loadModerated = vm::moderatedChannelsToAdd,
            imageLoader = vm.imageLoader,
            onAdd = vm::addChannel,
            onDismiss = { showAdd = false },
        )
    }
    combineTarget?.let { key ->
        val group = groups[key]
        CombineChannelsSheet(
            channels = channels,
            info = info,
            group = group,
            imageLoader = vm.imageLoader,
            onSave = { name, members -> vm.saveGroup(group?.key, name, members) },
            onDismiss = { combineTarget = null },
        )
    }
}

/** Both channel management and mention alerts open the same Android notification channel. */
internal fun openMentionSettings(context: Context, login: String) {
    context.startActivity(
        Intent(AndroidSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(AndroidSettings.EXTRA_CHANNEL_ID, ChatNotifier.mentionChannelId(login))
    )
}
