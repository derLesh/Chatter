package me.lesh.chatter.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.R
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.SettingsPage
import me.lesh.chatter.ui.chat.BuildStripe
import me.lesh.chatter.ui.chat.botName
import me.lesh.chatter.ui.chat.siteName

/** Where a setting is: its page and, if it has one, the heading it is under or the sub-page it is on. */
internal class SearchPlace(val page: SettingsPage, val group: Int? = null)

/**
 * One searchable setting: its title, its place, and other terms it may be found by. [key] is the
 * tile or group it opens at; null for a page itself.
 */
internal class SearchEntry(
    val title: Int,
    val place: SearchPlace,
    val hint: Int? = null,
    val also: List<Int> = emptyList(),
    val key: Int? = title,
    val shownWhen: ShownWhen? = null,
) {
    val page: SettingsPage get() = place.page

    /** The setting to open the page at: this one, or the one that has to be set for it to show. */
    fun openAt(settings: Settings, dark: Boolean): Int? = shownWhen?.takeUnless { it.met(settings, dark) }?.key ?: key
}

/**
 * A setting that only shows while the setting at [key] is as [met] says; [met] also gets whether
 * the app is dark. While it is hidden, the search opens at that setting instead.
 */
internal class ShownWhen(val key: Int, val met: (Settings, Boolean) -> Boolean)

private val unlessReadOnly = ShownWhen(R.string.settings_read_only) { s, _ -> !s.readOnly }

/** What each site's page sets; a search for one finds the sites, whose pages have it. */
private val POST_PART_TERMS = listOf(
    R.string.settings_post_compact, R.string.settings_post_avatar, R.string.settings_post_channel_picture,
    R.string.settings_post_date, R.string.settings_post_text, R.string.settings_post_title, R.string.settings_post_media,
    R.string.settings_post_thumbnail, R.string.settings_post_picture_size, R.string.settings_post_counts, R.string.settings_post_views,
)

/**
 * Everything the search finds, in page order. A setting is found by its tile key
 * (`item(R.string.x)`), so a new searchable setting needs the key on its tile and a line here.
 */
internal val SEARCH_INDEX: List<SearchEntry> by lazy {
    buildList {
        // The channel list has no tiles to open at, so its actions find the page.
        val channelActions = listOf(R.string.add_channel, R.string.rename_channel, R.string.combine_channels)
        SettingsPage.entries.filter { it.inThisBuild }.forEach { page ->
            val also = if (page == SettingsPage.Channels) channelActions else emptyList()
            add(SearchEntry(page.title, SearchPlace(page), page.summary, also, key = null))
        }
        val colors = SearchPlace(SettingsPage.Appearance, R.string.settings_group_colors)
        add(SearchEntry(R.string.settings_theme, colors, also = THEME_MODES.map { it.second } + R.string.search_also_theme))
        add(SearchEntry(R.string.settings_dynamic_color, colors, R.string.settings_dynamic_color_hint, also = listOf(R.string.search_also_dynamic_color)))
        add(SearchEntry(R.string.settings_pure_black, colors, R.string.settings_pure_black_hint, shownWhen = ShownWhen(R.string.settings_theme) { _, dark -> dark }))
        add(SearchEntry(R.string.settings_highlight_color, colors, R.string.settings_highlight_color_hint, also = listOf(R.string.search_also_highlight_color)))
        add(SearchEntry(R.string.settings_name_colors, colors, R.string.settings_name_colors_hint))
        val appearance = SearchPlace(SettingsPage.Appearance)
        add(SearchEntry(R.string.settings_app_icon, appearance, also = APP_ICON_TERMS))
        val chatText = SearchPlace(SettingsPage.Appearance, R.string.settings_group_text)
        add(SearchEntry(R.string.settings_font_size, chatText, also = listOf(R.string.search_also_font_size)))
        add(SearchEntry(R.string.settings_line_spacing, chatText, also = LINE_SPACINGS.map { it.second }))
        add(SearchEntry(R.string.settings_emote_size, chatText))
        add(SearchEntry(R.string.settings_message_dividers, chatText))
        add(SearchEntry(R.string.settings_alternate_background, chatText, R.string.settings_alternate_background_hint))
        add(SearchEntry(R.string.settings_timestamps, chatText))
        add(SearchEntry(R.string.settings_name_style, chatText, also = NAME_STYLES.map { it.second }))
        val inChat = SearchPlace(SettingsPage.Messages, R.string.settings_group_in_chat)
        add(SearchEntry(R.string.settings_smooth_scrolling, inChat, R.string.settings_smooth_scrolling_hint))
        add(SearchEntry(R.string.settings_deleted_messages, inChat, also = DELETED_MESSAGES.map { it.second }))
        add(SearchEntry(R.string.settings_special_messages, inChat, also = SPECIAL_MESSAGE_TITLES.map { it.second }))
        val history = SearchPlace(SettingsPage.Messages, R.string.settings_group_history)
        add(SearchEntry(R.string.settings_message_limit, history))
        add(SearchEntry(R.string.settings_load_history, history, R.string.settings_load_history_hint))
        val controls = SearchPlace(SettingsPage.Messages, R.string.settings_group_controls)
        add(SearchEntry(R.string.settings_message_tap, controls))
        add(SearchEntry(R.string.settings_name_tap, controls))
        val userCard = SearchPlace(SettingsPage.Messages, R.string.settings_group_user_card)
        add(SearchEntry(R.string.settings_user_card_buttons_first, userCard, R.string.settings_user_card_buttons_first_hint))
        add(SearchEntry(R.string.settings_copy_first, userCard))
        add(SearchEntry(R.string.settings_user_card_attachments, userCard, R.string.settings_user_card_attachments_hint))
        val screen = SearchPlace(SettingsPage.Messages, R.string.settings_group_screen)
        add(SearchEntry(R.string.settings_keep_screen_on, screen, R.string.settings_keep_screen_on_hint))
        add(SearchEntry(R.string.settings_keep_screen_on_when_quiet, screen, R.string.settings_keep_screen_on_when_quiet_hint, shownWhen = ShownWhen(R.string.settings_keep_screen_on) { s, _ -> s.keepScreenOn }))
        val media = SearchPlace(SettingsPage.Media)
        add(SearchEntry(R.string.settings_inline_images, media, R.string.settings_media_note))
        add(SearchEntry(R.string.settings_image_hosts, media))
        add(SearchEntry(R.string.settings_show_gifs, media, R.string.settings_show_gifs_hint, also = listOf(R.string.settings_media_note)))
        add(SearchEntry(R.string.settings_full_links, media, R.string.settings_full_links_hint))
        add(SearchEntry(R.string.settings_group_send_pictures, media))
        val sendPictures = SearchPlace(SettingsPage.Media, R.string.settings_group_send_pictures)
        add(SearchEntry(R.string.settings_uploader, sendPictures, R.string.settings_uploader_hint, also = listOf(R.string.uploader_add, R.string.uploader_info_key)))
        add(SearchEntry(R.string.settings_recent_uploads, sendPictures, R.string.uploads_kept))
        // On the uploader's own page, so it opens at its entry.
        add(SearchEntry(R.string.settings_remove_picture_info, SearchPlace(SettingsPage.Media, R.string.settings_uploader), R.string.settings_remove_picture_info_hint, also = listOf(R.string.search_also_exif), key = R.string.settings_uploader))
        val posts = SearchPlace(SettingsPage.Posts)
        PostSite.entries.forEach { add(SearchEntry(siteName(it), posts, also = POST_PART_TERMS)) }
        add(SearchEntry(R.string.settings_seventv_login, SearchPlace(SettingsPage.Posts, siteName(PostSite.SevenTv)), R.string.settings_seventv_login_hint, key = siteName(PostSite.SevenTv)))
        add(SearchEntry(R.string.settings_blur_nsfw_posts, SearchPlace(SettingsPage.Posts, R.string.settings_group_post_all), R.string.settings_blur_nsfw_posts_hint))
        val browser = SearchPlace(SettingsPage.Browser)
        add(SearchEntry(R.string.settings_links_in_app, browser, R.string.settings_links_in_app_hint, also = listOf(R.string.search_also_custom_tabs)))
        add(SearchEntry(R.string.settings_links_full_screen, browser, R.string.settings_links_full_screen_hint, shownWhen = ShownWhen(R.string.settings_links_in_app) { s, _ -> s.linksInApp }))
        add(SearchEntry(R.string.settings_chat_above_links, browser, R.string.settings_chat_above_links_hint, shownWhen = ShownWhen(R.string.settings_links_full_screen) { s, _ -> s.linksInApp && !s.linksFullScreen }))
        add(SearchEntry(R.string.settings_posts_in_their_app, browser, R.string.settings_posts_in_their_app_hint, shownWhen = ShownWhen(R.string.settings_links_in_app) { s, _ -> s.linksInApp }))
        val typing = SearchPlace(SettingsPage.Typing)
        add(SearchEntry(R.string.settings_read_only, typing, R.string.settings_read_only_hint))
        val suggestions = SearchPlace(SettingsPage.Typing, R.string.settings_group_suggestions)
        add(SearchEntry(R.string.settings_emote_suggestions, suggestions, R.string.settings_emote_suggestions_hint, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_user_suggestions, suggestions, shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_bot_commands, suggestions, R.string.settings_bot_commands_hint, also = Bot.entries.map(::botName), shownWhen = unlessReadOnly))
        add(SearchEntry(R.string.settings_mention_with_at, suggestions, shownWhen = unlessReadOnly))
        val input = SearchPlace(SettingsPage.Typing, R.string.settings_group_input)
        if (BuildStripe.offered) add(SearchEntry(R.string.settings_build_stripe, input, R.string.settings_build_stripe_hint, shownWhen = unlessReadOnly))
        val sending = SearchPlace(SettingsPage.Typing, R.string.settings_group_sending)
        add(SearchEntry(R.string.settings_send_repeats, sending, R.string.settings_send_repeats_hint))
        val emotes = SearchPlace(SettingsPage.Emotes, R.string.settings_group_emotes)
        add(SearchEntry(R.string.settings_emotes_enabled, emotes, R.string.settings_emotes_new_messages_hint))
        add(SearchEntry(R.string.settings_animated_emotes, emotes))
        add(SearchEntry(R.string.settings_slow_idle_emotes, emotes, R.string.settings_slow_idle_emotes_hint, shownWhen = ShownWhen(R.string.settings_animated_emotes) { s, _ -> s.animatedEmotes }))
        add(SearchEntry(R.string.settings_zero_width, emotes, R.string.settings_zero_width_hint))
        add(SearchEntry(R.string.settings_hidden_emotes, emotes, R.string.settings_hidden_emotes_hint))
        add(SearchEntry(R.string.settings_providers, SearchPlace(SettingsPage.Emotes), also = Provider.entries.map { it.title }))
        val providers = SearchPlace(SettingsPage.Emotes, R.string.settings_providers)
        Provider.entries.forEach { add(SearchEntry(it.title, providers)) }
        add(SearchEntry(R.string.settings_provider_global_emotes, providers, R.string.settings_provider_global_emotes_hint, key = R.string.settings_providers))
        // On a provider's own page, so they open at its entry.
        fun onPageOf(provider: Int) = SearchPlace(SettingsPage.Emotes, provider)
        val twitch = R.string.settings_provider_twitch
        add(SearchEntry(R.string.settings_badge_kinds, onPageOf(twitch), key = twitch))
        val ffz = R.string.settings_provider_ffz
        add(SearchEntry(R.string.settings_ffz_channel_badges, onPageOf(ffz), R.string.settings_ffz_channel_badges_hint, key = ffz))
        add(SearchEntry(R.string.settings_ffz_effects, onPageOf(ffz), R.string.settings_ffz_effects_hint, key = ffz))
        val sevenTv = R.string.settings_provider_seventv
        add(SearchEntry(R.string.settings_unlisted_7tv, onPageOf(sevenTv), key = sevenTv))
        add(SearchEntry(R.string.settings_seventv_events, onPageOf(sevenTv), R.string.settings_seventv_events_hint, key = sevenTv))
        add(SearchEntry(R.string.settings_seventv_paints, onPageOf(sevenTv), R.string.settings_seventv_paints_hint, key = sevenTv))
        add(SearchEntry(R.string.settings_seventv_own_style, onPageOf(sevenTv), R.string.settings_seventv_own_style_hint, key = sevenTv))
        val filters = SearchPlace(SettingsPage.Filters)
        add(SearchEntry(R.string.settings_mute_keywords, filters, R.string.settings_mute_keywords_summary, also = listOf(R.string.search_also_mute_keywords)))
        add(SearchEntry(R.string.settings_rules, filters, R.string.settings_rules_summary, also = listOf(R.string.rule_regex, R.string.search_also_rules)))
        add(SearchEntry(R.string.settings_blocked_users, filters))
        val mentions = SearchPlace(SettingsPage.Notifications, R.string.settings_group_mentions)
        add(SearchEntry(R.string.settings_keywords, mentions, R.string.settings_keywords_summary))
        add(SearchEntry(R.string.settings_sender_avatars, mentions, R.string.settings_sender_avatars_hint))
        add(SearchEntry(R.string.settings_haptics, mentions, R.string.settings_haptics_hint))
        add(SearchEntry(R.string.settings_system_notifications, mentions, R.string.settings_notifications_hint))
        add(SearchEntry(R.string.settings_bubbles, mentions, R.string.settings_bubbles_hint))
        val live = SearchPlace(SettingsPage.Notifications, R.string.settings_group_live)
        add(SearchEntry(R.string.settings_live_notifications, live, R.string.settings_live_notifications_hint))
        add(SearchEntry(R.string.settings_live_channels, live, R.string.settings_live_channels_summary, shownWhen = ShownWhen(R.string.settings_live_notifications) { s, _ -> s.liveNotifications }))
        val switching = SearchPlace(SettingsPage.Channels, R.string.settings_group_switching_channels)
        add(SearchEntry(R.string.settings_channel_tabs, switching, R.string.settings_channel_tabs_hint))
        add(SearchEntry(R.string.settings_unread_title_bar, switching, R.string.settings_unread_title_bar_hint))
        add(SearchEntry(R.string.settings_carousel, switching, R.string.settings_carousel_hint))
        add(SearchEntry(R.string.settings_stats_reset, SearchPlace(SettingsPage.Stats), R.string.settings_stats_reset_hint))
        val storage = SearchPlace(SettingsPage.Storage)
        add(SearchEntry(R.string.storage_group, storage, also = listOf(R.string.storage_images, R.string.storage_emote_lists)))
        add(SearchEntry(R.string.storage_clear_cache, SearchPlace(SettingsPage.Storage, R.string.storage_group), R.string.storage_clear_cache_hint))
        add(SearchEntry(R.string.settings_stats_group_data, storage, also = listOf(R.string.settings_stats_data_background)))
        val dataUsed = SearchPlace(SettingsPage.Storage, R.string.settings_stats_group_data)
        add(SearchEntry(R.string.settings_mobile_data, dataUsed, R.string.settings_mobile_data_hint, also = MOBILE_DATA.map { it.second }))
        add(SearchEntry(R.string.settings_close_with_app, dataUsed, R.string.settings_close_with_app_hint))
        val backup = SearchPlace(SettingsPage.Backup)
        add(SearchEntry(R.string.backup_last, backup))
        add(SearchEntry(R.string.backup_export, backup, R.string.backup_export_hint))
        add(SearchEntry(R.string.backup_import, backup, R.string.backup_import_hint))
        val account = SearchPlace(SettingsPage.Account)
        add(SearchEntry(R.string.settings_group_accounts, account, also = listOf(R.string.account_add_short)))
        add(SearchEntry(R.string.logout, account))
        val labs = SearchPlace(SettingsPage.Beta)
        add(SearchEntry(R.string.settings_catch_up, labs, R.string.settings_catch_up_hint))
        add(SearchEntry(R.string.settings_colorful_categories, labs, R.string.settings_colorful_categories_hint))
        if (BuildConfig.ASSISTANT_ACCESS) add(SearchEntry(R.string.settings_assistant, labs, R.string.settings_assistant_hint))
        val about = SearchPlace(SettingsPage.About)
        add(SearchEntry(R.string.settings_changelog, about, R.string.settings_changelog_summary))
        add(SearchEntry(R.string.settings_source_code, about, R.string.settings_source_code_summary))
        val problems = SearchPlace(SettingsPage.About, R.string.settings_problems)
        add(SearchEntry(R.string.settings_report_issue, problems, R.string.settings_report_issue_summary))
        add(SearchEntry(R.string.crashes_title, problems))
        add(SearchEntry(R.string.debug_log, problems))
        add(SearchEntry(R.string.settings_security, about, R.string.settings_security_summary))
        add(SearchEntry(R.string.settings_privacy, about, R.string.settings_privacy_summary))
        add(SearchEntry(R.string.settings_credits, about, R.string.settings_credits_summary))
        // Only the GitHub APK has this switch.
        if (BuildConfig.UPDATE_CHECK) add(SearchEntry(R.string.settings_update_check, about, R.string.settings_update_check_hint))
        if (BuildConfig.DEBUG) {
            val developer = SearchPlace(SettingsPage.Developer)
            add(SearchEntry(R.string.settings_show_onboarding, developer, R.string.settings_show_onboarding_hint))
            add(SearchEntry(R.string.debug_stats, developer, R.string.debug_stats_hint))
            add(SearchEntry(R.string.settings_show_recap, developer, R.string.settings_show_recap_hint))
        }
    }
}

internal data class SearchResult(val entry: SearchEntry, val title: String, val subtitle: String)

/**
 * The entries of [index] that match [query], ranked: pages first, as the place to look around; then
 * settings whose title matches, then those that only mention it. [string] gives a string resource.
 */
internal fun searchSettings(query: String, string: (Int) -> String, index: List<SearchEntry> = SEARCH_INDEX): List<SearchResult> {
    fun text(res: Int) = SettingsSearch.plainTitle(string(res))
    val matching = index.filter { e ->
        SettingsSearch.matches(query, (listOfNotNull(e.title, e.hint, e.page.title, e.place.group) + e.also).map(::text))
    }
    val (pages, settings) = matching.partition { it.key == null }
    val (named, mentioned) = settings.partition { SettingsSearch.matches(query, listOf(text(it.title))) }
    // The subtitle says why a result matched: a page's summary, a setting's page and group, and
    // for a setting found by another word, that word too.
    fun why(e: SearchEntry): String {
        if (e.key == null) {
            val word = e.also.map(::text).firstOrNull { SettingsSearch.matches(query, listOf(it)) }
            return listOfNotNull(text(e.page.summary), word).joinToString(" · ")
        }
        val place = listOfNotNull(e.page.title, e.place.group).joinToString(" › ") { text(it) }
        if (SettingsSearch.matches(query, listOf(text(e.title), place))) return place
        val reason = (listOfNotNull(e.hint) + e.also).map(::text).firstOrNull { SettingsSearch.matches(query, listOf(it)) }
        return if (reason == null) place else "$place · $reason"
    }
    return (pages + named + mentioned).map { SearchResult(it, text(it.title), why(it)) }
}

/**
 * Search over all settings: a field in the title bar and the matches below, each with its category.
 * A result opens its category at the setting. [modifier] goes on the search bar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchPage(modifier: Modifier, colorful: Boolean, query: String, onQuery: (String) -> Unit, onOpen: (SearchEntry) -> Unit, onBack: () -> Unit) {
    val resources = LocalResources.current
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val results = remember(query, resources) { searchSettings(query, resources::getString) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        // With the keyboard, so the last results can still be scrolled up.
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            // The same pill as the field on the home, moved to the top, so opening the search
            // reads as that field growing rather than a new page.
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .then(modifier)
                    .fillMaxWidth()
                    .height(56.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                    TextField(
                        value = query,
                        onValueChange = onQuery,
                        placeholder = { Text(stringResource(R.string.settings_search)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        colors = TextFieldDefaults.colors(
                            focusedContainerColor = Color.Transparent,
                            unfocusedContainerColor = Color.Transparent,
                            focusedIndicatorColor = Color.Transparent,
                            unfocusedIndicatorColor = Color.Transparent,
                        ),
                        modifier = Modifier.weight(1f).focusRequester(focus),
                    )
                    if (query.isNotEmpty()) IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Default.Close, stringResource(R.string.settings_search_clear))
                    }
                }
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
        ) {
            if (query.isNotBlank() && results.isEmpty()) {
                Text(
                    stringResource(R.string.settings_search_none),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                )
            }
            if (results.isNotEmpty()) SettingsGroup {
                results.forEach { (entry, title, subtitle) ->
                    item {
                        ListItem(
                            headlineContent = { Text(highlighted(title, query)) },
                            supportingContent = { Text(highlighted(subtitle, query), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            leadingContent = { CategoryIcon(entry.page.icon(), entry.page.hue.takeIf { colorful }) },
                            colors = transparentItem(),
                            modifier = Modifier.tileClickable { onOpen(entry) },
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

/** [text] with the words of [query] in bold, to show why a result matched. */
@Composable
private fun highlighted(text: String, query: String): AnnotatedString {
    val bold = SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
    return buildAnnotatedString {
        append(text)
        query.split(' ').filter { it.isNotBlank() }.forEach { word ->
            var from = text.indexOf(word, ignoreCase = true)
            while (from >= 0) {
                addStyle(bold, from, from + word.length)
                from = text.indexOf(word, from + word.length, ignoreCase = true)
            }
        }
    }
}
