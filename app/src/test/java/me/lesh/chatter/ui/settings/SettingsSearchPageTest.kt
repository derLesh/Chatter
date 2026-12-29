package me.lesh.chatter.ui.settings

import me.lesh.chatter.R
import me.lesh.chatter.settings.Settings
import me.lesh.chatter.ui.SettingsPage
import me.lesh.chatter.ui.SettingsSubPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsSearchPageTest {
    private val appearance = SettingsPage.Appearance
    private val messages = SettingsPage.Messages

    private val strings = mapOf(
        appearance.title to "Appearance",
        appearance.summary to "Theme and text",
        messages.title to "Messages",
        messages.summary to "What the chat shows",
        COLORS to "Colors",
        NAME_COLORS to "Name colors",
        PURE_BLACK to "Pure black",
        PURE_BLACK_HINT to "Darker colors on OLED screens",
        THEME to "Theme",
        TEXT_SIZE to "Text size: %1\$d",
    )

    private val page = SearchEntry(appearance.title, SearchPlace(appearance), appearance.summary, also = listOf(COLORS), key = null)
    private val named = SearchEntry(NAME_COLORS, SearchPlace(appearance, COLORS))
    private val pureBlack = SearchEntry(
        PURE_BLACK,
        SearchPlace(appearance),
        PURE_BLACK_HINT,
        shownWhen = ShownWhen(THEME) { _, dark -> dark },
    )
    private val textSize = SearchEntry(TEXT_SIZE, SearchPlace(messages))

    // A title match should beat a hint even when the hint comes first.
    private val index = listOf(pureBlack, textSize, named, page)

    private fun search(query: String) = searchSettings(query, SearchTexts(strings::getValue), index)

    @Test
    fun titleMatchesComeBeforePagesAndHintsThatMentionTheQuery() {
        val results = search("colors")
        assertEquals(listOf(named, pureBlack, page), results.map { it.entry })
        assertEquals(
            listOf("Name colors", "Pure black", "Appearance"),
            results.map { it.title },
        )
    }

    @Test
    fun exactTitlesBeatLongerTitlesEvenWhenTypedWithSpacesOrDifferentCase() {
        val colors = SearchEntry(COLORS, SearchPlace(appearance))
        val results = searchSettings(" COLORS ", SearchTexts(strings::getValue), index + colors)
        assertEquals(listOf(colors, named, pureBlack, page), results.map { it.entry })
    }

    @Test
    fun theSubtitleSaysWhyAResultMatched() {
        assertEquals(
            listOf("Appearance › Colors", "Appearance · Darker colors on OLED screens", "Theme and text · Colors"),
            search("colors").map { it.subtitle },
        )
    }

    @Test
    fun aTitleIsFoundWithoutItsNumber() {
        val results = search("text size")
        assertEquals(listOf(textSize), results.map { it.entry })
        assertEquals("Text size", results.single().title)
        assertEquals("Messages", results.single().subtitle)
    }

    @Test
    fun aBlankQueryFindsNothing() {
        assertEquals(emptyList<SearchResult>(), search(" "))
    }

    @Test
    fun typingOnReadsNoTextAgain() {
        val read = ArrayList<Int>()
        val texts = SearchTexts {
            read += it
            strings.getValue(it)
        }
        searchSettings("c", texts, index)
        read.clear()
        assertEquals(search("colors"), searchSettings("colors", texts, index))
        assertEquals(emptyList<Int>(), read)
    }

    @Test
    fun aHiddenSettingOpensAtTheOneThatShowsIt() {
        assertEquals(THEME, pureBlack.openAt(Settings(), dark = false).key)
        assertEquals(PURE_BLACK, pureBlack.openAt(Settings(), dark = true).key)
        assertEquals(NAME_COLORS, named.openAt(Settings(), dark = false).key)
        assertNull(page.openAt(Settings(), dark = false).key)
    }

    @Test
    fun aPaintsResultOpensTheProviderAndPointsAtBadgesWhenTheyAreOff() {
        val paints = SEARCH_INDEX.single { it.title == R.string.settings_seventv_paints }
        assertEquals(SettingsSubPage.ProviderSevenTv, paints.place.subPage)
        assertEquals(R.string.settings_seventv_paints, paints.openAt(Settings(), dark = false).key)
        assertEquals(
            SearchTarget(R.string.settings_provider_badges, SettingsSubPage.ProviderSevenTv),
            paints.openAt(Settings(badgeProviders = emptySet()), dark = false),
        )
    }

    @Test
    fun theTwoWordListsHaveDifferentDestinations() {
        val mute = SEARCH_INDEX.single { it.title == R.string.settings_mute_keywords }
        val mention = SEARCH_INDEX.single { it.title == R.string.settings_keywords }
        assertEquals(SettingsSubPage.MuteKeywords, mute.place.subPage)
        assertEquals(SettingsSubPage.MentionKeywords, mention.place.subPage)
    }

    @Test
    fun aResultNamesItsSectionAndPage() {
        val page = SettingsPage.Storage
        val names = mapOf(
            R.string.settings_section_data to "Your data",
            page.title to "Storage & data",
            R.string.storage_clear_cache to "Clear cache",
        )
        val entry = SearchEntry(R.string.storage_clear_cache, SearchPlace(page))
        val match = searchSettings("data cache", SearchTexts(names::getValue), listOf(entry)).single()
        assertEquals("Your data › Storage & data", match.subtitle)
    }

    @Test
    fun sevenTvLoginDoesNotDependOnLinkPreviews() {
        val login = SEARCH_INDEX.single { it.title == R.string.settings_seventv_login }
        assertEquals(SettingsPage.Emotes, login.page)
        assertEquals(
            SearchTarget(login.title, SettingsSubPage.ProviderSevenTv),
            login.openAt(Settings(postSites = emptySet()), dark = false),
        )
    }

    @Test
    fun relatedSettingsHaveOneHome() {
        fun expect(page: SettingsPage, vararg titles: Int) {
            titles.forEach { title -> assertEquals(page, SEARCH_INDEX.single { it.title == title }.page) }
        }
        expect(
            SettingsPage.Filters,
            R.string.settings_keywords,
            R.string.settings_mute_keywords,
            R.string.settings_highlight_color,
            R.string.settings_rules,
            R.string.settings_blocked_users,
        )
        expect(SettingsPage.Appearance, R.string.settings_keep_screen_on, R.string.settings_keep_screen_on_when_quiet)
        expect(SettingsPage.Notifications, R.string.settings_close_with_app, R.string.settings_mention_channels, R.string.settings_live_channels)
        expect(SettingsPage.Browser, R.string.settings_full_links, R.string.settings_links_in_app)
        expect(SettingsPage.Messages, R.string.settings_haptics, R.string.settings_name_tap)
        val mobileData = SEARCH_INDEX.single { it.title == R.string.settings_mobile_data }
        assertEquals(SearchPlace(SettingsPage.Storage, R.string.settings_group_mobile_data), mobileData.place)
        val exif = SEARCH_INDEX.single { it.title == R.string.settings_remove_picture_info }
        assertEquals(SearchPlace(SettingsPage.Media, R.string.settings_group_send_pictures), exif.place)
        val shrink = SEARCH_INDEX.single { it.title == R.string.settings_shrink_pictures }
        assertEquals(exif.place, shrink.place)
    }

    @Test
    fun mentionPrefixFollowsTheInputAndNameSuggestions() {
        val prefix = SEARCH_INDEX.single { it.title == R.string.settings_mention_with_at }
        fun target(readOnly: Boolean, suggestions: Boolean) =
            prefix.openAt(Settings(readOnly = readOnly, userSuggestions = suggestions), dark = false).key

        assertEquals(R.string.settings_read_only, target(readOnly = true, suggestions = false))
        assertEquals(R.string.settings_user_suggestions, target(readOnly = false, suggestions = false))
        assertEquals(prefix.title, target(readOnly = false, suggestions = true))
    }

    @Test
    fun forgivingTyposNeedsOneKindOfSuggestions() {
        val typos = SEARCH_INDEX.single { it.title == R.string.settings_forgive_typos }
        fun target(emotes: Boolean, names: Boolean) =
            typos.openAt(Settings(emoteSuggestions = emotes, userSuggestions = names), dark = false).key

        assertEquals(typos.title, target(emotes = true, names = false))
        assertEquals(typos.title, target(emotes = false, names = true))
        assertEquals(R.string.settings_emote_suggestions, target(emotes = false, names = false))
    }

    @Test
    fun sevenTvEmoteSettingsPointToTheSwitchThatHidesThem() {
        val unlisted = SEARCH_INDEX.single { it.title == R.string.settings_unlisted_7tv }
        fun target(settings: Settings) = unlisted.openAt(settings, dark = false)

        assertEquals(SearchTarget(R.string.settings_emotes_enabled, null), target(Settings(emotesEnabled = false)))
        assertEquals(SearchTarget(R.string.settings_provider_emotes, SettingsSubPage.ProviderSevenTv), target(Settings(emoteProviders = emptySet())))
        assertEquals(SearchTarget(unlisted.title, SettingsSubPage.ProviderSevenTv), target(Settings()))
    }

    @Test
    fun providersComeBeforeLinkPreviewsForTheSameName() {
        fun title(id: Int) = when (id) {
            R.string.settings_provider_seventv, R.string.post_site_seventv -> "7TV"
            R.string.settings_provider_twitch, R.string.post_site_twitch -> "Twitch"
            else -> "Other"
        }
        assertEquals(SettingsSubPage.ProviderSevenTv, searchSettings("7TV", SearchTexts(::title)).first().entry.place.subPage)
        assertEquals(SettingsSubPage.ProviderTwitch, searchSettings("Twitch", SearchTexts(::title)).first().entry.place.subPage)
    }

    @Test
    fun chatAboveLinksPointsToTheFirstVisibleSwitch() {
        val chat = SEARCH_INDEX.single { it.title == R.string.settings_chat_above_links }
        fun target(inApp: Boolean, fullScreen: Boolean) =
            chat.openAt(Settings(linksInApp = inApp, linksFullScreen = fullScreen), dark = false).key

        assertEquals(R.string.settings_links_in_app, target(inApp = false, fullScreen = true))
        assertEquals(R.string.settings_links_in_app, target(inApp = false, fullScreen = false))
        assertEquals(R.string.settings_links_full_screen, target(inApp = true, fullScreen = true))
        assertEquals(chat.title, target(inApp = true, fullScreen = false))
    }

    @Test
    fun unavailablePagesLeadToTheirSwitchOnTheParentPage() {
        val bots = SEARCH_INDEX.single { it.title == R.string.settings_bot_commands }
        val live = SEARCH_INDEX.single { it.title == R.string.settings_live_channels }
        assertEquals(SettingsSubPage.BotCommands, bots.openAt(Settings(readOnly = false), dark = false).subPage)
        assertEquals(SearchTarget(R.string.settings_read_only, null), bots.openAt(Settings(readOnly = true), dark = false))
        assertEquals(SettingsSubPage.LiveChannels, live.openAt(Settings(liveNotifications = true), dark = false).subPage)
        assertEquals(
            SearchTarget(R.string.settings_live_notifications, null),
            live.openAt(Settings(liveNotifications = false), dark = false),
        )
    }

    private companion object {
        const val COLORS = 1
        const val NAME_COLORS = 2
        const val PURE_BLACK = 3
        const val PURE_BLACK_HINT = 4
        const val THEME = 5
        const val TEXT_SIZE = 6
    }
}
