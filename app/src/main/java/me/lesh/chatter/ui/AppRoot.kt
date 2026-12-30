package me.lesh.chatter.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.service.ChatService
import me.lesh.chatter.ui.changelog.UpdateNotesSheet
import me.lesh.chatter.ui.channels.ChannelScreen
import me.lesh.chatter.ui.inbox.InboxScreen
import me.lesh.chatter.ui.inbox.rememberInboxPlace
import me.lesh.chatter.ui.mod.ChattersScreen
import me.lesh.chatter.ui.mod.ModActivityScreen
import me.lesh.chatter.ui.mod.UnbanRequestsScreen
import me.lesh.chatter.ui.onboarding.OnboardingScreen
import me.lesh.chatter.ui.onboarding.SevenTvStyleIntroScreen
import me.lesh.chatter.ui.recap.RecapScreen
import me.lesh.chatter.ui.search.ChatSearchScreen
import me.lesh.chatter.ui.settings.CrashOfferSheet

/** The screens after login: the chat and those it opens over itself, deepest last for the slide's direction. */
private enum class Screen { Chat, Search, Channel, ModActivity, Chatters, UnbanRequests, Inbox, Picture, Settings, Recap }

/**
 * Starts the service while there is something to run for. Not in the chat screen: a live alert is
 * turned on in the settings, and the app may be left from there.
 */
@Composable
private fun KeepRunningInBackground(vm: MainViewModel) {
    val context = LocalContext.current
    val use by vm.backgroundUse.collectAsStateWithLifecycle(null)
    val needed = use != null
    LifecycleStartEffect(needed) {
        if (needed) ChatService.start(context)
        onStopOrDispose { }
    }
}

@Composable
fun AppRoot(vm: MainViewModel) {
    KeepRunningInBackground(vm)
    val auth by vm.authState.collectAsStateWithLifecycle()
    // Saved, so turning the phone does not drop the user back into the chat.
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var showInbox by rememberSaveable { mutableStateOf(false) }
    // Keyed, so another account's inbox starts at the top.
    val inboxPlace = key((auth as? AuthState.LoggedIn)?.account?.userId) { rememberInboxPlace() }
    // The channel or combined chat whose page is open over the chat.
    var channelPage by rememberSaveable { mutableStateOf<String?>(null) }
    // The combined chat's page [channelPage] was opened from.
    var combinedPage by rememberSaveable { mutableStateOf<String?>(null) }

    // Requested from outside (shortcut, whisper notification). The inbox clears it after scrolling
    // to the tab. A guest has no mentions or whispers, so no inbox either.
    val requestedInbox by vm.inbox.requestedTab.collectAsStateWithLifecycle()
    LaunchedEffect(requestedInbox, auth) {
        // Until the login is read, nobody is known to be a guest.
        if (requestedInbox == null || auth == AuthState.Loading) return@LaunchedEffect
        if (auth !is AuthState.LoggedIn) {
            vm.inbox.requestedTab.value = null
            return@LaunchedEffect
        }
        showSettings = false
        vm.closeRecap()
        if (!showInbox) inboxPlace.onOpenFromOutside()
        showInbox = true
    }
    val uncoveringChat by vm.uncoveringChat.collectAsStateWithLifecycle()
    LaunchedEffect(uncoveringChat) {
        if (!uncoveringChat) return@LaunchedEffect
        showSettings = false
        showInbox = false
        vm.inbox.closeWhisper()
        vm.uncoveringChat.value = false
    }
    // A notification asking for a channel goes to its chat, which only switches while it is shown.
    val requestedChannel by vm.requestedChannel.collectAsStateWithLifecycle()
    LaunchedEffect(requestedChannel) {
        if (requestedChannel == null) return@LaunchedEffect
        channelPage = null
        vm.chatSearch.hide()
        vm.openModActivity.value = null
        vm.openChatters.value = null
        vm.openUnbanRequests.value = null
    }
    // After the last logout the settings would stay underneath the login screen, and the next login
    // would land there instead of in the chat.
    LaunchedEffect(auth) {
        if (auth is AuthState.LoggedOut) {
            showSettings = false
            channelPage = null
            vm.chatSearch.end()
            vm.openModActivity.value = null
            vm.openChatters.value = null
            vm.openUnbanRequests.value = null
        }
        if (auth !is AuthState.LoggedIn && auth != AuthState.Loading) showInbox = false
        if (auth is AuthState.LoggedOut) vm.closeRecap()
    }
    // The send screen's way to its uploader settings; back from there returns to the picture.
    val requestedSettings by vm.requestedSettingsPage.collectAsStateWithLifecycle()
    LaunchedEffect(requestedSettings) { if (requestedSettings != null) showSettings = true }
    // The settings have Twitch's login page for another account and show who is logged in after it.
    val requestedLogin by vm.requestedLogin.collectAsStateWithLifecycle()
    LaunchedEffect(requestedLogin) {
        if (requestedLogin == null) return@LaunchedEffect
        vm.closeRecap()
        showSettings = true
    }
    // A debug link replaces whatever is open with its screen.
    val devLink by vm.requestedDevLink.collectAsStateWithLifecycle()
    LaunchedEffect(devLink) {
        val link = devLink ?: return@LaunchedEffect
        vm.closeRecap()
        vm.inbox.closeWhisper()
        showSettings = link is DevLink.Settings
        showInbox = false
        channelPage = (link as? DevLink.ChannelPage)?.channel
        combinedPage = null
        vm.openModActivity.value = (link as? DevLink.ModActivity)?.channel
        vm.openChatters.value = (link as? DevLink.Chatters)?.channel
        vm.openUnbanRequests.value = (link as? DevLink.UnbanRequests)?.channel
        vm.chatSearch.end()
        when (link) {
            is DevLink.Chat -> link.channel?.let { vm.requestedChannel.value = it }
            is DevLink.Inbox -> vm.inbox.openTab(link.tab)
            is DevLink.Whisper -> vm.inbox.openWhisper(link.login, userId = null, displayName = null)
            is DevLink.Search -> vm.chatSearch.open(link.page)
            is DevLink.ChannelPage, is DevLink.ModActivity, is DevLink.Chatters,
            is DevLink.UnbanRequests,
            -> Unit
            // The settings open on the link's page and clear it then.
            is DevLink.Settings -> return@LaunchedEffect
        }
        vm.requestedDevLink.value = null
    }
    // Kept while the page slides away, after it was closed.
    var shownChannelPage by remember { mutableStateOf("") }
    channelPage?.let { shownChannelPage = it }
    val recapYear by vm.openRecap.collectAsStateWithLifecycle()
    // Kept while the look back slides away, after the year was cleared.
    var shownRecapYear by remember { mutableIntStateOf(0) }
    recapYear?.let { shownRecapYear = it }
    val modActivityChannel by vm.openModActivity.collectAsStateWithLifecycle()
    // Kept while the page slides away, after the channel was cleared.
    var shownModActivityChannel by remember { mutableStateOf("") }
    modActivityChannel?.let { shownModActivityChannel = it }
    val chattersChannel by vm.openChatters.collectAsStateWithLifecycle()
    var shownChattersChannel by remember { mutableStateOf("") }
    chattersChannel?.let { shownChattersChannel = it }
    val unbanRequestsChannel by vm.openUnbanRequests.collectAsStateWithLifecycle()
    var shownUnbanRequestsChannel by remember { mutableStateOf("") }
    unbanRequestsChannel?.let { shownUnbanRequestsChannel = it }
    val search by vm.chatSearch.session.collectAsStateWithLifecycle()
    // Kept while the search slides away, after it ended.
    var shownSearch by remember { mutableStateOf<ChatSearchSession?>(null) }
    search?.let { shownSearch = it }
    val pictureOpened by vm.pictureInput.opened.collectAsStateWithLifecycle()
    LaunchedEffect(pictureOpened) {
        if (!pictureOpened) return@LaunchedEffect
        showSettings = false
        vm.closeRecap()
        vm.pictureInput.acknowledgeOpen()
    }
    when (auth) {
        AuthState.Loading -> Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
        AuthState.LoggedOut -> ScreenViewModels { LoginScreen(loginViewModel(), vm.linkedLogin) }
        is AuthState.LoggedIn, AuthState.Guest -> {
            // Blank while unknown, so neither the onboarding nor the chat flashes up for nothing.
            when (vm.onboardingSeen.collectAsStateWithLifecycle().value) {
                null -> {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background))
                    return
                }
                false -> {
                    ScreenViewModels { OnboardingScreen(guest = auth == AuthState.Guest, vm::tell, onDone = vm::finishOnboarding) }
                    return
                }
                true -> Unit
            }
            // Once, right after the first login; guests get no notifications to allow.
            val introSeen by vm.notificationIntroSeen.collectAsStateWithLifecycle()
            val context = LocalContext.current
            if (auth is AuthState.LoggedIn && introSeen == false && !notificationsAllowed(context)) {
                NotificationIntroScreen(onDone = vm::markNotificationIntroSeen)
                return
            }
            // Once per account, the first one right after the onboarding. Not while 7TV badges are off,
            // where the answer would change nothing; it comes once they are turned on.
            val ownStyle by vm.ownSevenTvStyle.collectAsStateWithLifecycle()
            val sevenTvBadges = BadgeProvider.SevenTv in vm.settings.collectAsStateWithLifecycle().value.badgeProviders
            ownStyle?.takeIf { !it.asked && sevenTvBadges }?.let { shown ->
                // Keyed by the account, so a screen left over from another one is not reused.
                key(shown.userId) { SevenTvStyleIntroScreen(onChoose = { vm.chooseOwnSevenTvStyle(shown.userId, it) }) }
                return
            }
            // A picture shared in shows over the chat and the inbox, below the settings it opens.
            val picture = vm.picture.isOpen
            val screen = when {
                recapYear != null -> Screen.Recap
                showSettings -> Screen.Settings
                picture -> Screen.Picture
                showInbox -> Screen.Inbox
                chattersChannel != null -> Screen.Chatters
                unbanRequestsChannel != null -> Screen.UnbanRequests
                modActivityChannel != null -> Screen.ModActivity
                channelPage != null -> Screen.Channel
                search?.shown == true -> Screen.Search
                else -> Screen.Chat
            }
            // The disposal is for the introduction screens above, which take all of this away.
            DisposableEffect(screen == Screen.Chat) {
                vm.setChatCovered(screen != Screen.Chat)
                onDispose { vm.setChatCovered(true) }
            }
            val toChat = {
                showSettings = false
                showInbox = false
                channelPage = null
                vm.openModActivity.value = null
                vm.openChatters.value = null
                vm.openUnbanRequests.value = null
                vm.inbox.closeWhisper()
            }
            val leaveChannelPage = {
                channelPage = combinedPage
                combinedPage = null
            }
            val back: () -> Unit = when (screen) {
                Screen.Recap -> vm::closeRecap
                Screen.Settings -> if (picture || showInbox) ({ showSettings = false }) else toChat
                Screen.Picture -> ({ if (vm.picture.isBusy) vm.picture.cancel() else vm.picture.close() })
                Screen.Search -> vm.chatSearch::end
                Screen.Channel -> if (combinedPage != null) leaveChannelPage else toChat
                else -> toChat
            }
            // The look back covers the settings and takes them out of composition; this brings them
            // back on the page it was opened from. Closed settings start at their home again.
            val settingsState = rememberSaveableStateHolder()
            LaunchedEffect(showSettings) { if (!showSettings) settingsState.forget(Screen.Settings) }
            // The search leaves composition for a message it found and comes back where it was; a
            // new search starts at the top.
            val searchKey = search?.key
            var keptSearch by rememberSaveable { mutableStateOf<String?>(null) }
            LaunchedEffect(searchKey) {
                keptSearch?.takeIf { it != searchKey }?.let { settingsState.forget("search$it") }
                keptSearch = searchKey
            }
            // The chat leaves composition while another screen covers it, and is only underneath
            // while one slides or is dragged away.
            rememberPredictiveTransition(
                current = screen,
                backTo = when {
                    screen == Screen.Chat -> null
                    screen == Screen.Recap && showSettings -> Screen.Settings
                    screen == Screen.Recap && picture -> Screen.Picture
                    screen == Screen.Recap && showInbox -> Screen.Inbox
                    screen == Screen.Settings && picture -> Screen.Picture
                    screen == Screen.Settings && showInbox -> Screen.Inbox
                    screen == Screen.Picture && showInbox -> Screen.Inbox
                    screen == Screen.Channel && combinedPage != null -> Screen.Channel
                    screen != Screen.Search && search?.shown == true -> Screen.Search
                    else -> Screen.Chat
                },
                onBack = back,
                label = "screen",
            ).AnimatedContent(
                transitionSpec = { slideBetweenScreens(forward = targetState.ordinal > initialState.ordinal) },
            ) { shown ->
                val leaving = transition.targetState != EnterExitState.Visible
                CompositionLocalProvider(LocalScreenLeaving provides leaving) {
                    ScreenViewModels {
                        when (shown) {
                            Screen.Recap -> RecapScreen(vm, shownRecapYear, onClose = vm::closeRecap)
                            Screen.Settings -> settingsState.SaveableStateProvider(Screen.Settings) { SettingsScreen(vm, onBack = back) }
                            Screen.Search -> shownSearch?.let { session ->
                                settingsState.SaveableStateProvider("search${session.key}") {
                                    ChatSearchScreen(vm, session, onBack = vm.chatSearch::end)
                                }
                            }
                            Screen.Picture -> SendPictureScreen(vm)
                            Screen.Inbox -> InboxScreen(
                                vm.inbox,
                                inboxPlace,
                                vm.whisperDrafts,
                                messages = vm.messages,
                                tell = vm::tell,
                                onOpenMention = { mention ->
                                    vm.openMessage(mention.channel, mention.id)
                                    inboxPlace.keepForReturn()
                                    showInbox = false
                                },
                                onOpenSaved = { channel, id ->
                                    vm.openMessage(channel, id)
                                    inboxPlace.keepForReturn()
                                    showInbox = false
                                },
                                onOpenChannel = { login ->
                                    vm.channelActions.add(login)
                                    inboxPlace.keepForReturn()
                                    showInbox = false
                                },
                                onBack = toChat,
                            )
                            // Keyed, because a restart closes these three but keeps what was typed or picked in
                            // them, which must not show up for another channel.
                            Screen.ModActivity -> key(shownModActivityChannel) { ModActivityScreen(shownModActivityChannel, onBack = toChat) }
                            Screen.Chatters -> key(shownChattersChannel) {
                                ChattersScreen(
                                    shownChattersChannel,
                                    onMention = { name -> vm.mentionName(shownChattersChannel, name) },
                                    onBack = toChat,
                                )
                            }
                            Screen.UnbanRequests -> key(shownUnbanRequestsChannel) { UnbanRequestsScreen(shownUnbanRequestsChannel, onBack = toChat) }
                            Screen.Channel -> ChannelScreen(
                                vm,
                                page = shownChannelPage,
                                onOpenPage = { member ->
                                    combinedPage = shownChannelPage
                                    channelPage = member
                                },
                                onJump = { posted ->
                                    vm.openMessage(shownChannelPage, posted.messageId)
                                    channelPage = null
                                },
                                onBack = leaveChannelPage,
                            )
                            Screen.Chat -> MainScreen(
                                vm,
                                onInbox = {
                                    inboxPlace.onOpen()
                                    showInbox = true
                                },
                                onSettings = { showSettings = true },
                                onOpenChannel = {
                                    channelPage = it
                                    combinedPage = null
                                },
                            )
                        }
                    }
                }
            }
            // Shows itself only right after an update to a minor or major version.
            UpdateNotesSheet(vm)
            CrashOfferSheet(vm)
            SevenTvLoginHost(vm)
            LoginEndedSheet(vm)
            LoginEndingSheet(vm)
        }
    }
}
