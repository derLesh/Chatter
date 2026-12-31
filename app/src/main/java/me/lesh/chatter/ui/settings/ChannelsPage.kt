package me.lesh.chatter.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.R
import me.lesh.chatter.service.ChatNotifier
import me.lesh.chatter.settings.ChannelOrder
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.ChannelActions
import me.lesh.chatter.ui.channels.AddChannelSheet
import me.lesh.chatter.ui.channels.CombineChannelsSheet
import me.lesh.chatter.ui.channels.ManageChannelsPage
import me.lesh.chatter.ui.channels.RenameChannelSheet
import android.provider.Settings as AndroidSettings

internal val CHANNEL_ORDERS = listOf(
    ChannelOrder.Own to R.string.channel_order_own,
    ChannelOrder.Alphabetical to R.string.channel_order_alphabetical,
    ChannelOrder.Live to R.string.channel_order_live,
    ChannelOrder.Unread to R.string.channel_order_unread,
    ChannelOrder.Mentions to R.string.channel_order_mentions,
)

@Composable
internal fun ChannelsPage(settings: Settings, vm: SettingsViewModel, list: ChannelsViewModel, actions: ChannelActions, guest: Boolean) {
    val context = LocalContext.current
    val channels by list.channels.collectAsStateWithLifecycle()
    val pages by list.pages.collectAsStateWithLifecycle()
    val groups by list.groups.collectAsStateWithLifecycle()
    val info by list.channelInfo.collectAsStateWithLifecycle()
    val customNames by list.customNames.collectAsStateWithLifecycle()
    val muted by list.muted.collectAsStateWithLifecycle()
    val hiddenUnread by list.hiddenUnread.collectAsStateWithLifecycle()
    var renameTarget by rememberSaveable { mutableStateOf<String?>(null) }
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
                R.string.settings_carousel,
                settings.carouselChannels,
                vm::setCarouselChannels,
                if (settings.swipeReplies && !guest) R.string.settings_carousel_swipe_replies else R.string.settings_carousel_hint,
            )
        }
        item(R.string.settings_channel_order) {
            ChoiceItem(
                title = R.string.settings_channel_order,
                value = settings.channelOrder,
                options = CHANNEL_ORDERS.map { it.first },
                label = { order -> stringResource(CHANNEL_ORDERS.first { it.first == order }.second) },
                onPick = vm::setChannelOrder,
                hint = R.string.settings_channel_order_hint,
            )
        }
    }
    ManageChannelsPage(
        pages = pages,
        order = settings.channelOrder,
        groups = groups,
        info = info,
        muted = muted,
        hiddenUnread = hiddenUnread,
        imageLoader = list.imageLoader,
        onMove = actions::move,
        onNotify = list::setNotify,
        onNotificationSettings = { login -> openMentionSettings(context, login) },
        onUnreadVisible = list::setUnreadVisible,
        onRename = { renameTarget = it },
        onRemove = actions::remove,
        onAdd = { showAdd = true },
        onCombine = { combineTarget = "" },
        onEditGroup = { combineTarget = it },
    )
    renameTarget?.let { login ->
        RenameChannelSheet(
            login = login,
            currentName = customNames[login].orEmpty(),
            twitchName = actions.twitchName(login),
            onRename = { actions.rename(login, it) },
            onDismiss = { renameTarget = null },
        )
    }
    if (showAdd) {
        AddChannelSheet(
            search = actions::search,
            loadModerated = actions::moderatedToAdd,
            imageLoader = list.imageLoader,
            onAdd = actions::add,
            onDismiss = { showAdd = false },
        )
    }
    combineTarget?.let { key ->
        val group = groups[key]
        CombineChannelsSheet(
            channels = channels,
            info = info,
            group = group,
            imageLoader = list.imageLoader,
            onSave = { name, members -> actions.saveGroup(group?.key, name, members) },
            onDismiss = { combineTarget = null },
        )
    }
}

/** Both channel management and mention alerts open the same Android notification channel. */
internal fun openMentionSettings(context: Context, login: String) {
    runCatching {
        context.startActivity(
            Intent(AndroidSettings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                .putExtra(AndroidSettings.EXTRA_APP_PACKAGE, context.packageName)
                .putExtra(AndroidSettings.EXTRA_CHANNEL_ID, ChatNotifier.mentionChannelId(login)),
        )
    }
}
