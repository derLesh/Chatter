package me.lesh.chatter.ui

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import kotlinx.coroutines.launch
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.auth.WrongAccountException
import me.lesh.chatter.chat.ChatFilters
import me.lesh.chatter.chat.ChatSnapshot
import me.lesh.chatter.chat.MentionMatcher
import me.lesh.chatter.chat.MuteFilter
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.debug.AppLog
import me.lesh.chatter.stats.Stats
import me.lesh.chatter.ui.changelog.ChangelogPage
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.pill.PillContent
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.showPill
import me.lesh.chatter.ui.recap.RecapFeatureCard
import me.lesh.chatter.ui.settings.AboutPage
import me.lesh.chatter.ui.settings.AccountAction
import me.lesh.chatter.ui.settings.AccountPage
import me.lesh.chatter.ui.settings.AppIconsPage
import me.lesh.chatter.ui.settings.AppearancePage
import me.lesh.chatter.ui.settings.BackupPage
import me.lesh.chatter.ui.settings.BetaPage
import me.lesh.chatter.ui.settings.BlockedUsersPage
import me.lesh.chatter.ui.settings.BotCommandsPage
import me.lesh.chatter.ui.settings.BrowserPage
import me.lesh.chatter.ui.settings.CategoryHue
import me.lesh.chatter.ui.settings.CategoryIcon
import me.lesh.chatter.ui.settings.ChannelsPage
import me.lesh.chatter.ui.settings.CrashesPage
import me.lesh.chatter.ui.settings.CreditsPage
import me.lesh.chatter.ui.settings.DebugStatsPage
import me.lesh.chatter.ui.settings.DeveloperPage
import me.lesh.chatter.ui.settings.EmotesPage
import me.lesh.chatter.ui.settings.EnterInOrder
import me.lesh.chatter.ui.settings.FiltersPage
import me.lesh.chatter.ui.settings.HiddenEmotesPage
import me.lesh.chatter.ui.settings.ImageHostsPage
import me.lesh.chatter.ui.settings.ImageUploaderPage
import me.lesh.chatter.ui.settings.KeywordsPage
import me.lesh.chatter.ui.settings.LiveChannelsPage
import me.lesh.chatter.ui.settings.LocalPageEntrance
import me.lesh.chatter.ui.settings.LocalSettingsTarget
import me.lesh.chatter.ui.settings.LogScreen
import me.lesh.chatter.ui.settings.MediaPage
import me.lesh.chatter.ui.settings.MentionChannelsPage
import me.lesh.chatter.ui.settings.MessagesPage
import me.lesh.chatter.ui.settings.NavChevron
import me.lesh.chatter.ui.settings.NotificationsPage
import me.lesh.chatter.ui.settings.PageEntrance
import me.lesh.chatter.ui.settings.PostSitePage
import me.lesh.chatter.ui.settings.PostsPage
import me.lesh.chatter.ui.settings.Provider
import me.lesh.chatter.ui.settings.ProviderPage
import me.lesh.chatter.ui.settings.RecentUploadsKeptAction
import me.lesh.chatter.ui.settings.RecentUploadsPage
import me.lesh.chatter.ui.settings.RuleEditorPage
import me.lesh.chatter.ui.settings.RulesPage
import me.lesh.chatter.ui.settings.SearchPage
import me.lesh.chatter.ui.settings.SettingsGroup
import me.lesh.chatter.ui.settings.SettingsLazyList
import me.lesh.chatter.ui.settings.SpecialMessagesPage
import me.lesh.chatter.ui.settings.StatsPage
import me.lesh.chatter.ui.settings.StoragePage
import me.lesh.chatter.ui.settings.SupportPage
import me.lesh.chatter.ui.settings.TypingPage
import me.lesh.chatter.ui.settings.accountsViewModel
import me.lesh.chatter.ui.settings.addMentionKeyword
import me.lesh.chatter.ui.settings.addMuteKeyword
import me.lesh.chatter.ui.settings.backupViewModel
import me.lesh.chatter.ui.settings.channelsViewModel
import me.lesh.chatter.ui.settings.crashesViewModel
import me.lesh.chatter.ui.settings.developerViewModel
import me.lesh.chatter.ui.settings.filtersViewModel
import me.lesh.chatter.ui.settings.hiddenListsViewModel
import me.lesh.chatter.ui.settings.notificationStatus
import me.lesh.chatter.ui.settings.rememberNewCategories
import me.lesh.chatter.ui.settings.removeMentionKeyword
import me.lesh.chatter.ui.settings.removeMuteKeyword
import me.lesh.chatter.ui.settings.settingsViewModel
import me.lesh.chatter.ui.settings.statsViewModel
import me.lesh.chatter.ui.settings.storageViewModel
import me.lesh.chatter.ui.settings.tileClickable
import me.lesh.chatter.ui.settings.uploadsViewModel
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.update.PlayUpdateCard
import me.lesh.chatter.ui.update.UpdateCard
import me.lesh.chatter.ui.update.UpdatePage
import me.lesh.chatter.util.shownVersion
import java.time.LocalDate

/** Sections only group the list visually. Every row leads straight to its page. */
internal enum class SettingsSection(val title: Int? = null) {
    Chat,
    Channels,
    Links(R.string.settings_section_links),
    Data(R.string.settings_section_data),
    App(R.string.app_name),
    ;

    val pages by lazy { SettingsPage.entries.filter { it.section == this && it.inThisBuild } }
}

/** The account opens from the toolbar and is the only page without a section. */
internal enum class SettingsPage(
    val title: Int,
    val summary: Int,
    val section: SettingsSection?,
    val icon: @Composable () -> ImageVector,
    val hue: CategoryHue? = null,
    /** The day of the release that brought it, for the "New" badge; older categories have none. */
    val released: LocalDate? = null,
) {
    Appearance(R.string.settings_appearance, R.string.settings_appearance_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_palette) }, CategoryHue.Pink),
    Messages(R.string.settings_messages, R.string.settings_messages_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_chat) }, CategoryHue.Blue),
    Typing(R.string.settings_typing, R.string.settings_typing_summary, SettingsSection.Chat, { drawableIcon(R.drawable.ic_keyboard) }, CategoryHue.Orange),
    Emotes(R.string.settings_emotes, R.string.settings_emotes_summary, SettingsSection.Chat, { Icons.Default.Face }, CategoryHue.Amber),
    Filters(R.string.settings_filters, R.string.settings_filters_summary, SettingsSection.Channels, { drawableIcon(R.drawable.ic_filter_list) }, CategoryHue.Purple),
    Channels(R.string.settings_channels, R.string.settings_channels_summary, SettingsSection.Channels, { drawableIcon(R.drawable.ic_channel) }, CategoryHue.Teal),
    Notifications(R.string.settings_notifications, R.string.settings_notifications_summary, SettingsSection.Channels, { Icons.Default.Notifications }, CategoryHue.Red),
    Media(R.string.settings_media, R.string.settings_media_summary, SettingsSection.Links, { drawableIcon(R.drawable.ic_image) }, CategoryHue.Green),
    Posts(R.string.settings_posts, R.string.settings_posts_summary, SettingsSection.Links, { Icons.Default.Share }, CategoryHue.Sky),
    Browser(R.string.settings_browser, R.string.settings_browser_summary, SettingsSection.Links, { drawableIcon(R.drawable.ic_language) }, CategoryHue.Indigo, released = LocalDate.of(2026, 11, 23)),
    Storage(R.string.settings_storage, R.string.settings_storage_summary, SettingsSection.Data, { drawableIcon(R.drawable.ic_storage) }, CategoryHue.Gray),
    Backup(R.string.settings_group_backup, R.string.settings_backup_summary, SettingsSection.Data, { drawableIcon(R.drawable.ic_backup) }, CategoryHue.Sky),
    Stats(R.string.settings_stats, R.string.settings_stats_summary, SettingsSection.Data, { drawableIcon(R.drawable.ic_bar_chart) }, CategoryHue.Indigo),
    About(R.string.settings_about, R.string.settings_about_summary, SettingsSection.App, { Icons.Default.Info }, CategoryHue.Gray),
    /** What is new and not finished; marked as beta wherever it shows. */
    Beta(R.string.settings_beta, R.string.settings_beta_summary, SettingsSection.App, { drawableIcon(R.drawable.ic_science) }, CategoryHue.Lime),
    Support(R.string.settings_support, R.string.settings_support_summary, SettingsSection.App, { Icons.Default.Favorite }, CategoryHue.Pink),
    Developer(R.string.settings_developer, R.string.settings_developer_summary, SettingsSection.App, { Icons.Default.Build }, CategoryHue.Gray),
    Account(R.string.settings_account, R.string.settings_account_summary, null, { Icons.Default.AccountCircle }),
    ;

    val inThisBuild: Boolean get() = when (this) {
        Support -> BuildConfig.SPONSOR_LINK
        Developer -> BuildConfig.DEBUG
        else -> true
    }
}

@Composable
private fun drawableIcon(id: Int) = ImageVector.vectorResource(id)

/** A page opened from within a category. One that [scrollsItself] is a list that can get long; see [SettingsLazyList]. */
internal enum class SettingsSubPage(val title: Int, val scrollsItself: Boolean = false) {
    BlockedUsers(R.string.settings_blocked_users, scrollsItself = true),
    MentionKeywords(R.string.settings_keywords, scrollsItself = true),
    MuteKeywords(R.string.settings_mute_keywords, scrollsItself = true),
    ImageHosts(R.string.settings_image_hosts),
    ImageUploader(R.string.settings_uploader),
    RecentUploads(R.string.settings_recent_uploads),
    HiddenEmotes(R.string.settings_hidden_emotes, scrollsItself = true),
    ProviderTwitch(R.string.provider_twitch),
    ProviderSevenTv(R.string.provider_seventv),
    ProviderBttv(R.string.provider_bttv),
    ProviderFfz(R.string.provider_ffz),
    ProviderChatterino(R.string.settings_provider_chatterino),
    ProviderChatter(R.string.settings_provider_chatter),
    PostsX(R.string.post_site_x),
    PostsBluesky(R.string.post_site_bluesky),
    PostsYouTube(R.string.post_site_youtube),
    PostsTwitch(R.string.post_site_twitch),
    PostsSevenTv(R.string.post_site_seventv),
    SpecialMessages(R.string.settings_special_messages),
    BotCommands(R.string.settings_bot_commands),
    AppIcons(R.string.settings_app_icon),
    MentionChannels(R.string.settings_mention_channels),
    LiveChannels(R.string.settings_live_channels, scrollsItself = true),
    Rules(R.string.settings_rules, scrollsItself = true),
    Changelog(R.string.settings_changelog),
    Update(R.string.update_page_title),
    Credits(R.string.settings_credits),
    DebugStats(R.string.debug_stats),
    Log(R.string.debug_log),
    Crashes(R.string.crashes_title),
}

/** [SettingsPlace.rule] while a rule is being written that is not saved yet. */
private const val NEW_RULE = ""

/** The current position in the settings: search, category, sub-page, rule editor. */
private data class SettingsPlace(
    val page: SettingsPage? = null,
    val subPage: SettingsSubPage? = null,
    /** The search is open; a category opened from it returns to it. */
    val searching: Boolean = false,
    /** The id of the rule in the editor, or [NEW_RULE]. */
    val rule: String? = null,
) {
    val isHomeOrSearch: Boolean get() = page == null && subPage == null && rule == null

    /** Decides whether a transition goes forward or back. */
    val depth: Int get() = listOf(searching, page != null, subPage != null, rule != null).count { it }

    /** Names the place's saved state, such as how far it is scrolled. */
    val key: String get() = "${page?.name}/${subPage?.name}/$searching/$rule"
}

@Composable
fun SettingsScreen(vm: MainViewModel, onBack: () -> Unit) {
    val tell = vm::tell
    val settingsVm = settingsViewModel(tell)
    val login = loginViewModel()
    val accounts = accountsViewModel()
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    var subPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    var rule by rememberSaveable { mutableStateOf<String?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var query by rememberSaveable { mutableStateOf("") }
    // A direct hit on a sub-page skips its parent on the way back, too.
    var searchSubPage by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    // The setting a search result opened, highlighted until the page is left.
    var target by rememberSaveable { mutableStateOf<Int?>(null) }
    // Twitch's login page over the settings, while adding an account or logging in again.
    var loginPage by rememberSaveable(stateSaver = LoginPageSaver) { mutableStateOf(null) }
    var addFailed by remember { mutableStateOf<String?>(null) }
    var addWithToken by rememberSaveable { mutableStateOf(false) }
    val activity = LocalActivity.current
    SideEffect { vm.loginPageOpen.value = loginPage != null || addWithToken }
    DisposableEffect(activity) {
        // While the phone turns the page stays open, and a sheet would come up over it for a moment.
        onDispose { if (activity?.isChangingConfigurations != true) vm.loginPageOpen.value = false }
    }
    // A login from the website takes over from the token screen.
    val linkedLogin by vm.linkedLogin.state.collectAsStateWithLifecycle()
    LaunchedEffect(linkedLogin != null) { if (linkedLogin != null) addWithToken = false }
    // A page another screen asked for; back from it returns there instead of to its category.
    var openedFor by rememberSaveable { mutableStateOf<SettingsSubPage?>(null) }
    val requested by vm.requestedSettingsPage.collectAsStateWithLifecycle()
    LaunchedEffect(requested) {
        val wanted = requested ?: return@LaunchedEffect
        page = SettingsPage.Media
        subPage = wanted
        openedFor = wanted
        vm.requestedSettingsPage.value = null
    }
    val requestedLogin by vm.requestedLogin.collectAsStateWithLifecycle()
    LaunchedEffect(requestedLogin) {
        val wanted = requestedLogin ?: return@LaunchedEffect
        searching = false
        searchSubPage = null
        rule = null
        subPage = null
        page = SettingsPage.Account
        addWithToken = false
        loginPage = wanted.again?.let(login::logInAgainPage) ?: login.addAccountPage(wanted.returning)
        vm.loginPageOpen.value = true
        vm.requestedLogin.value = null
    }
    // AppRoot opened the settings for this link and leaves the page to them.
    val devLink by vm.requestedDevLink.collectAsStateWithLifecycle()
    LaunchedEffect(devLink) {
        val link = devLink as? DevLink.Settings ?: return@LaunchedEffect
        searching = false
        searchSubPage = null
        rule = null
        target = null
        openedFor = null
        page = link.page
        subPage = link.subPage
        vm.requestedDevLink.value = null
    }
    val goBack = {
        when {
            rule != null -> rule = null
            subPage != null && subPage == openedFor -> {
                openedFor = null
                onBack()
            }
            subPage != null && subPage != searchSubPage -> subPage = null
            page != null -> {
                subPage = null
                searchSubPage = null
                page = null
                target = null
            }
            searching -> searching = false
            else -> onBack()
        }
    }
    val settings by settingsVm.settings.collectAsStateWithLifecycle()
    val dark = isAppInDarkTheme()
    val auth by vm.authState.collectAsStateWithLifecycle()
    val update by vm.availableUpdate.collectAsStateWithLifecycle()
    val playUpdate by vm.playUpdate.collectAsStateWithLifecycle()
    val recap by vm.featuredRecap.collectAsStateWithLifecycle()
    val openedNewCategories by settingsVm.openedNewCategories.collectAsStateWithLifecycle()
    val newCategories = rememberNewCategories(openedNewCategories)
    LaunchedEffect(page) { page?.takeIf { it.released != null }?.let { settingsVm.markNewCategoryOpened(it.name) } }
    val scope = rememberCoroutineScope()
    // Not context.resources, which does not follow a language change.
    val resources = LocalResources.current
    val loginAnswer by login.answer.collectAsStateWithLifecycle()
    LaunchedEffect(loginAnswer) {
        val given = loginAnswer ?: return@LaunchedEffect
        val result = given.result ?: return@LaunchedEffect
        if (loginPage == given.page) loginPage = null
        addFailed = result.exceptionOrNull()?.let { e ->
            if (e is WrongAccountException) resources.getString(R.string.login_other_account, e.loggedInAs, e.wanted)
            else resources.getString(R.string.login_failed, e.message ?: e.toString())
        }
        login.answerSeen(given)
    }
    // The toolbar shows the stored profile until Twitch refreshes it.
    LaunchedEffect(Unit) { accounts.refreshProfiles() }
    // The channel page can remove channels and offers undo like the chat does.
    val snackbar = remember { SnackbarHostState() }
    OfferUndo(vm, snackbar)
    // The chat shows these while it is on screen; here the settings do, such as for a list that is full.
    val leaving = LocalScreenLeaving.current
    LaunchedEffect(resources, leaving) {
        if (leaving) return@LaunchedEffect
        vm.messages.collect { snackbar.showPill(pillOf(it, resources)) }
    }

    // Nothing to answer, so a pill like other failures rather than a sheet with a question.
    addFailed?.let { error ->
        LaunchedEffect(error) {
            snackbar.showPill(error, PillTone.Error)
            addFailed = null
        }
    }

    // A page keeps how far it is scrolled while a page opened from it is shown, and is back at the
    // top when opened again: going back or sideways forgets the page left. Up here, so it also does
    // while Twitch's page is open.
    val pageStates = rememberSaveableStateHolder()

    loginPage?.let { twitch ->
        NavigationBackHandler(
            state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
            onBackCompleted = { loginPage = null },
        )
        // Another login may be asked for while this page is open, and a WebView keeps the page it was made for.
        key(twitch) { TwitchLogin(twitch, loginAnswer) { redirect -> login.handleRedirect(redirect, twitch) } }
        return
    }

    if (addWithToken) {
        TokenLoginScreen(login, onBack = { addWithToken = false }, onLoggedIn = { addWithToken = false })
        return
    }

    val place = SettingsPlace(page, subPage, searching, rule)
    LaunchedEffect(place) {
        val where = listOfNotNull(page?.name, subPage?.name, "rule editor".takeIf { rule != null }, "search".takeIf { searching })
        AppLog.d("Screen", "Settings: ${where.joinToString(" → ").ifEmpty { "home" }}")
    }
    // One step up. From the category list, leaving the settings is animated by the parent screen.
    val backTo = when {
        rule != null -> place.copy(rule = null)
        // Leaves the settings too.
        subPage != null && subPage == openedFor -> null
        subPage != null && subPage == searchSubPage -> place.copy(page = null, subPage = null)
        subPage != null -> place.copy(subPage = null)
        page != null -> place.copy(page = null)
        searching -> place.copy(searching = false)
        else -> null
    }
    val left = remember { arrayOf(place) }
    LaunchedEffect(place) {
        if (place.depth <= left[0].depth && place != left[0]) pageStates.forget(left[0].key)
        left[0] = place
    }
    // The home comes in group by group as the settings open; later it is simply there.
    val opening = remember { booleanArrayOf(true) }
    SideEffect { opening[0] = false }
    SharedTransitionLayout {
        PredictiveScreens(
            current = place,
            backTo = backTo,
            onBack = goBack,
            label = "settings-page",
            nameOf = { it.key },
            transitionSpec = {
                // The search field grows into the bar while the rest fades.
                if (targetState.isHomeOrSearch && initialState.isHomeOrSearch) {
                    fadeIn(tween(durationMillis = 220, delayMillis = 60)) togetherWith fadeOut(tween(durationMillis = 120))
                } else {
                    slideBetweenScreens(forward = targetState.depth > initialState.depth)
                }
            },
        ) { shownPlace ->
            val (current, currentSub, currentSearching, currentRule) = shownPlace
            val searchBar = Modifier.sharedBounds(
                rememberSharedContentState(SEARCH_BAR),
                animatedVisibilityScope = this,
                // The old label is gone before the new one shows, so the two never sit on each other.
                enter = fadeIn(tween(durationMillis = 120, delayMillis = 80)),
                exit = fadeOut(tween(durationMillis = 60)),
                resizeMode = SharedTransitionScope.ResizeMode.RemeasureToBounds,
                clipInOverlayDuringTransition = OverlayClip(CircleShape),
            )
            // Full screen with its own bars, so as much of the log as possible fits.
            if (currentSub == SettingsSubPage.Log) {
                LogScreen(settingsVm.device, auth, vm.channels.collectAsStateWithLifecycle().value.size, onBack = goBack)
                return@PredictiveScreens
            }
            if (currentRule != null) {
                val filters = filtersViewModel(tell)
                val savedRules by filters.rules.collectAsStateWithLifecycle()
                val blocked by filters.blockedUsers.collectAsStateWithLifecycle()
                // Looked up once; the editor keeps its own copy from then on. Again once the rules are
                // read, which can take a moment after Android ended the app with the editor open.
                val editing = remember(currentRule, savedRules.isEmpty()) { savedRules.find { it.id == currentRule } }
                RuleEditorPage(
                    rule = editing,
                    savedRules = savedRules,
                    chat = remember(filters.ownLogin, filters.ownShownName, settings.mentionKeywords, settings.muteKeywords, blocked) {
                        ChatSnapshot(
                            login = filters.ownLogin,
                            filters = ChatFilters(
                                mentions = MentionMatcher(filters.ownLogin, settings.mentionKeywords, filters.ownShownName),
                                muted = MuteFilter(settings.muteKeywords, blocked.mapTo(HashSet()) { it.userLogin }),
                            ),
                        )
                    },
                    loadedMessages = filters::messagesToTryRulesOn,
                    onSave = {
                        filters.saveRule(it)
                        goBack()
                    },
                    onBack = goBack,
                )
                return@PredictiveScreens
            }
            if (current == null && currentSearching) {
                SearchPage(
                    modifier = searchBar,
                    colorful = settings.colorfulCategories,
                    query = query,
                    onQuery = { query = it },
                    onOpen = { entry ->
                        page = entry.page
                        val destination = entry.openAt(settings, dark)
                        searchSubPage = destination.subPage
                        subPage = searchSubPage
                        target = destination.key
                    },
                    onBack = goBack,
                )
                return@PredictiveScreens
            }
            // The about page shows the wordmark instead of a heading.
            val title = currentSub?.title ?: if (current == SettingsPage.About) null else current?.title ?: R.string.settings
            val home = current == null && currentSub == null
            pageStates.SavedPlace(shownPlace.key) {
                SettingsPageScaffold(
                    title = title,
                    onBack = goBack,
                    homeSearch = if (home) (
                        {
                            SearchField(searchBar) {
                                query = ""
                                searching = true
                            }
                        }
                        ) else null,
                    actions = {
                        when {
                            home -> AccountAction(auth, vm.imageLoader) { page = SettingsPage.Account }
                            currentSub == SettingsSubPage.RecentUploads -> RecentUploadsKeptAction(settings, uploadsViewModel(tell))
                        }
                    },
                    snackbar = snackbar,
                    enterInOrder = opening[0] && home,
                    scrollsItself = currentSub?.scrollsItself == true,
                ) {
                    CompositionLocalProvider(LocalSettingsTarget provides target.takeIf { currentSub == searchSubPage }) {
                        when (currentSub) {
                            SettingsSubPage.BlockedUsers -> BlockedUsersPage(filtersViewModel(tell))
                            SettingsSubPage.MentionKeywords -> KeywordsPage(
                                words = settings.mentionKeywords,
                                emptyText = R.string.keywords_none,
                                hint = R.string.settings_keywords_hint,
                                addTitle = R.string.keyword_add_mention,
                                onAdd = settingsVm::addMentionKeyword,
                                onRemove = settingsVm::removeMentionKeyword,
                            )
                            SettingsSubPage.MuteKeywords -> KeywordsPage(
                                words = settings.muteKeywords,
                                emptyText = R.string.mute_keywords_none,
                                hint = R.string.settings_mute_keywords_hint,
                                addTitle = R.string.keyword_add_mute,
                                onAdd = settingsVm::addMuteKeyword,
                                onRemove = settingsVm::removeMuteKeyword,
                            )
                            SettingsSubPage.ImageHosts -> ImageHostsPage(settings.imageHosts, settingsVm)
                            SettingsSubPage.ImageUploader -> ImageUploaderPage(settings, settingsVm, uploadsViewModel(tell))
                            SettingsSubPage.RecentUploads -> RecentUploadsPage(uploadsViewModel(tell))
                            SettingsSubPage.HiddenEmotes -> HiddenEmotesPage(hiddenListsViewModel(tell))
                            SettingsSubPage.ProviderTwitch -> ProviderPage(Provider.Twitch, settings, settingsVm, hiddenListsViewModel(tell), vm)
                            SettingsSubPage.ProviderSevenTv -> ProviderPage(Provider.SevenTv, settings, settingsVm, hiddenListsViewModel(tell), vm)
                            SettingsSubPage.ProviderBttv -> ProviderPage(Provider.Bttv, settings, settingsVm, hiddenListsViewModel(tell), vm)
                            SettingsSubPage.ProviderFfz -> ProviderPage(Provider.Ffz, settings, settingsVm, hiddenListsViewModel(tell), vm)
                            SettingsSubPage.ProviderChatterino -> ProviderPage(Provider.Chatterino, settings, settingsVm, hiddenListsViewModel(tell), vm)
                            SettingsSubPage.ProviderChatter -> ProviderPage(Provider.Chatter, settings, settingsVm, hiddenListsViewModel(tell), vm)
                            SettingsSubPage.PostsX -> PostSitePage(PostSite.X, settings, settingsVm)
                            SettingsSubPage.PostsBluesky -> PostSitePage(PostSite.Bluesky, settings, settingsVm)
                            SettingsSubPage.PostsYouTube -> PostSitePage(PostSite.YouTube, settings, settingsVm)
                            SettingsSubPage.PostsTwitch -> PostSitePage(PostSite.Twitch, settings, settingsVm)
                            SettingsSubPage.PostsSevenTv -> PostSitePage(PostSite.SevenTv, settings, settingsVm)
                            SettingsSubPage.SpecialMessages -> SpecialMessagesPage(settings, settingsVm)
                            SettingsSubPage.BotCommands -> BotCommandsPage(settings, settingsVm)
                            SettingsSubPage.AppIcons -> AppIconsPage(settings, settingsVm)
                            SettingsSubPage.MentionChannels -> MentionChannelsPage(channelsViewModel())
                            SettingsSubPage.LiveChannels -> LiveChannelsPage(channelsViewModel())
                            SettingsSubPage.Rules -> RulesPage(filtersViewModel(tell)) { rule = it?.id ?: NEW_RULE }
                            SettingsSubPage.Credits -> CreditsPage()
                            SettingsSubPage.DebugStats -> DebugStatsPage(developerViewModel())
                            SettingsSubPage.Crashes -> CrashesPage(crashesViewModel(), settingsVm.device)
                            // Shown above, outside this scaffold.
                            SettingsSubPage.Log -> Unit
                            SettingsSubPage.Changelog -> {
                                val releases by vm.releases.collectAsStateWithLifecycle()
                                ChangelogPage(releases, BuildConfig.VERSION_NAME)
                            }
                            // Gone once the new version is installed.
                            SettingsSubPage.Update -> update?.let { UpdatePage(it) }
                            null -> when (current) {
                                null -> {
                                    // A pending update or a seasonal recap should still be visible on entry.
                                    recap?.takeIf { !it.hidden }?.let { shown ->
                                        EnterInOrder {
                                            RecapFeatureCard(shown.year, onOpen = { vm.openRecap(shown.year) }, onHide = {
                                                vm.hideRecapCard(shown.year)
                                                scope.launch {
                                                    val result = snackbar.showPill(
                                                        PillContent(resources.getString(R.string.recap_hidden), PillTone.Plain),
                                                        actionLabel = resources.getString(R.string.open),
                                                    )
                                                    // The pill stays up while the user goes on to other pages.
                                                    if (result == SnackbarResult.ActionPerformed) {
                                                        rule = null
                                                        subPage = null
                                                        searchSubPage = null
                                                        page = SettingsPage.Stats
                                                    }
                                                }
                                            })
                                        }
                                    }
                                    update?.let { EnterInOrder { UpdateCard(it) { subPage = SettingsSubPage.Update } } }
                                    if (playUpdate != null) EnterInOrder { PlayUpdateCard(shownVersion) }
                                    SettingsHomeList(settings.colorfulCategories, newCategories, notificationStatus(vm).warning) { page = it }
                                }
                                SettingsPage.Appearance -> AppearancePage(settings, settingsVm) { subPage = it }
                                SettingsPage.Messages -> MessagesPage(settings, settingsVm, guest = auth is AuthState.Guest) { subPage = it }
                                SettingsPage.Media -> MediaPage(settings, settingsVm, uploadsViewModel(tell)) { subPage = it }
                                SettingsPage.Posts -> PostsPage(settings, settingsVm) { subPage = it }
                                SettingsPage.Browser -> BrowserPage(settings, settingsVm)
                                SettingsPage.Typing -> TypingPage(settings, settingsVm) { subPage = it }
                                SettingsPage.Emotes -> EmotesPage(settings, settingsVm, hiddenListsViewModel(tell)) { subPage = it }
                                SettingsPage.Filters -> FiltersPage(settings, settingsVm, filtersViewModel(tell)) { subPage = it }
                                SettingsPage.Notifications -> NotificationsPage(settings, settingsVm, vm) { subPage = it }
                                SettingsPage.Channels -> ChannelsPage(
                                    settings,
                                    settingsVm,
                                    channelsViewModel(),
                                    vm.channelActions,
                                    guest = auth is AuthState.Guest,
                                )
                                SettingsPage.Stats -> StatsPage(statsViewModel(), vm::openRecap) { page = SettingsPage.Channels }
                                SettingsPage.Storage -> StoragePage(settings, settingsVm, storageViewModel())
                                SettingsPage.Backup -> BackupPage(backupViewModel())
                                SettingsPage.Account -> AccountPage(
                                    accounts,
                                    onAddAccount = { loginPage = login.addAccountPage() },
                                    onAddAccountWithToken = { addWithToken = true },
                                    onReauthorize = { loginPage = login.reauthorizePage() },
                                    onLogInAgain = { userId -> loginPage = login.logInAgainPage(userId) },
                                )
                                SettingsPage.Beta -> BetaPage(settings, settingsVm)
                                SettingsPage.Support -> SupportPage(vm.ownTwitchId, vm.ownLogin)
                                SettingsPage.About -> AboutPage(settings, settingsVm, crashesViewModel()) { subPage = it }
                                SettingsPage.Developer -> DeveloperPage(developerViewModel(), vm::openRecap) { subPage = it }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Shared between the search field on the home and the bar of the search page. */
private const val SEARCH_BAR = "settings-search-bar"

/**
 * The home keeps search and account in reach. Detail pages have a collapsing title. The [content]
 * of a page that [scrollsItself] is a [SettingsLazyList], which cannot sit in a scrolling column.
 */
@Composable
internal fun SettingsPageScaffold(
    title: Int?,
    onBack: () -> Unit,
    homeSearch: (@Composable () -> Unit)? = null,
    actions: @Composable () -> Unit = {},
    snackbar: SnackbarHostState? = null,
    enterInOrder: Boolean = false,
    scrollsItself: Boolean = false,
    content: @Composable () -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val back = @Composable {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
    }
    Scaffold(
        // Only the large bar collapses. The fixed bars must not consume scroll events.
        modifier = if (title != null && homeSearch == null) Modifier.nestedScroll(scrollBehavior.nestedScrollConnection) else Modifier,
        containerColor = MaterialTheme.colorScheme.surface,
        // With the keyboard, so a page's text field (the badge search) is not covered by it.
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { snackbar?.let { MessagePillHost(it) } },
        topBar = {
            if (title == null) {
                TopAppBar(title = {}, navigationIcon = back)
            } else if (homeSearch != null) {
                Column {
                    TopAppBar(
                        title = { Text(stringResource(title)) },
                        navigationIcon = back,
                        actions = { actions() },
                    )
                    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                        homeSearch()
                    }
                }
            } else {
                LargeTopAppBar(
                    title = { Text(stringResource(title)) },
                    navigationIcon = back,
                    actions = { actions() },
                    scrollBehavior = scrollBehavior,
                )
            }
        },
    ) { padding ->
        if (scrollsItself) {
            Box(Modifier.fillMaxSize().padding(padding)) { content() }
            return@Scaffold
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(if (homeSearch != null) 14.dp else 24.dp),
        ) {
            CompositionLocalProvider(LocalPageEntrance provides remember { PageEntrance(enterInOrder) }) { content() }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** Opens the search; a field rather than an icon, so it is the first thing seen on the home. */
@Composable
internal fun SearchField(modifier: Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp).then(modifier).fillMaxWidth().heightIn(min = 52.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 20.dp)) {
            Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
            Text(
                stringResource(R.string.settings_search),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SettingsHomeList(
    colorful: Boolean,
    newCategories: Set<SettingsPage>,
    notificationWarning: Int?,
    open: (SettingsPage) -> Unit,
) {
    SettingsSection.entries.forEach { section ->
        SettingsGroup(section.title) {
            section.pages.forEach { page ->
                val warning = if (page == SettingsPage.Notifications) notificationWarning else null
                item(page.title) { HomeRow(page, colorful, page in newCategories, warning, open) }
            }
        }
    }
}

@Composable
private fun HomeRow(page: SettingsPage, colorful: Boolean, isNew: Boolean, warning: Int?, open: (SettingsPage) -> Unit) {
    Row(
        Modifier.fillMaxWidth().tileClickable { open(page) }
            .heightIn(min = 60.dp).padding(horizontal = 16.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingsPageIcon(page, colorful)
        Column(Modifier.weight(1f)) {
            val name = stringResource(page.title)
            if (isNew) BadgedTitle(name, FontWeight.Medium) { NewBadge() }
            else Text(name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Text(
                stringResource(warning ?: page.summary),
                style = MaterialTheme.typography.bodyMedium,
                color = if (warning != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        NavChevron()
    }
}

@Composable
internal fun SettingsPageIcon(page: SettingsPage, colorful: Boolean) {
    if (colorful) CategoryIcon(page.icon(), page.hue)
    else Icon(page.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
}
