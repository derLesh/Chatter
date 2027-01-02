package me.lesh.chatter.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.update.PlayUpdate

class SettingsRepository(
    private val store: DataStore<Preferences>,
    scope: CoroutineScope,
) {
    init {
        scope.launch { giveNewImageHosts() }
    }

    private val storedSettings: Flow<Settings> = store.data.map(StoredSettings::read)

    /** Changes what is stored, with the keys and helpers of [StoredSettings] at hand. */
    private suspend fun edit(change: suspend StoredSettings.(MutablePreferences) -> Unit) =
        store.edit { StoredSettings.change(it) }

    private val current = MutableStateFlow(Settings())
    val settings: StateFlow<Settings> = current
    private val read = CompletableDeferred<Unit>()

    init {
        scope.launch {
            storedSettings.collect {
                current.value = it
                read.complete(Unit)
            }
        }.invokeOnCompletion { e ->
            // Nobody may wait for ever for a file that cannot be read.
            if (e != null) read.completeExceptionally(e)
        }
    }

    /**
     * The settings as stored, where [settings] would still hold the defaults right after the start.
     * [settings] is past them too once this returns, so whatever asks an outside service waits here.
     */
    suspend fun stored(): Settings {
        read.await()
        return storedSettings.first()
    }

    /** As stored from the first value on, unlike [settings], where the default would change the launcher icon at every start. */
    val seasonalAppIcons: Flow<Boolean> = storedSettings.map { it.seasonalAppIcons }.distinctUntilChanged()

    /** As stored from the first value on, like [seasonalAppIcons]: the default would ask Twitch for somebody who turned it off. */
    val liveNotifications: Flow<Boolean> = storedSettings.map { it.liveNotifications }.distinctUntilChanged()

    suspend fun setFontSize(v: Float) = edit { it[FONT_SIZE] = v }
    suspend fun setLineSpacing(v: LineSpacing) = edit { it[LINE_SPACING] = v.name }
    suspend fun setEmoteSize(v: EmoteSize) = edit { it[EMOTE_SIZE] = v.name }
    suspend fun setTimestamps(v: TimestampFormat) = edit { it[TIMESTAMP_FORMAT] = v.name }
    suspend fun setNameStyle(v: NameStyle) = edit { it[NAME_STYLE] = v.name }
    suspend fun setMessageTap(v: TapAction) = edit { it[MESSAGE_TAP] = v.name }
    suspend fun setSwipeToReply(v: Boolean) = edit { it[SWIPE_TO_REPLY] = v }
    suspend fun setNameTap(v: TapAction) = edit { it[NAME_TAP] = v.name }
    suspend fun setCopyFirst(v: Boolean) = edit { it[COPY_FIRST] = v }
    suspend fun setUserCardButtonsFirst(v: Boolean) = edit { it[USER_CARD_BUTTONS_FIRST] = v }
    suspend fun setCatchUpSummary(v: Boolean) = edit { it[CATCH_UP_SUMMARY] = v }
    suspend fun setAssistantActions(v: Boolean) = edit { it[ASSISTANT_ACTIONS] = v }
    suspend fun setColorfulCategories(v: Boolean) = edit { it[COLORFUL_CATEGORIES] = v }
    suspend fun setSendRepeats(v: Boolean) = edit { it[SEND_REPEATS] = v }
    suspend fun setNewestAfterSending(v: Boolean) = edit { it[NEWEST_AFTER_SENDING] = v }
    suspend fun setMessageLimit(v: Int) = edit { it[LIMIT] = v }
    // List settings are changed from the stored value inside one edit, so quick successive changes
    // cannot undo each other. Stored comma-separated, as they always were.
    suspend fun updateMentionKeywords(change: (List<String>) -> List<String>): Boolean =
        updateList(StoredSettings.KEYWORDS, StoredSettings::words, MAX_KEYWORDS, change)
    suspend fun updateMuteKeywords(change: (List<String>) -> List<String>): Boolean =
        updateList(StoredSettings.MUTE_KEYWORDS, StoredSettings::words, MAX_KEYWORDS, change)

    /**
     * Writes the list [change] makes of the stored one, and returns whether all of it found room. A
     * list above [max] from before there was a limit keeps its length.
     */
    private suspend fun updateList(
        key: Preferences.Key<String>,
        read: (String?) -> List<String>,
        max: Int,
        change: (List<String>) -> List<String>,
    ): Boolean {
        var room = true
        store.edit { p ->
            val current = read(p[key])
            val wanted = change(current)
            val kept = wanted.take(maxOf(max, current.size))
            room = kept.size == wanted.size
            p[key] = kept.joinToString(",")
        }
        return room
    }

    suspend fun setAnimatedEmotes(v: Boolean) = edit { it[ANIMATED] = v }
    suspend fun setSlowIdleEmotes(v: Boolean) = edit { it[SLOW_IDLE_EMOTES] = v }
    suspend fun setThemeMode(v: ThemeMode) = edit { it[THEME_MODE] = v.name }
    suspend fun setDynamicColor(v: Boolean) = edit { it[DYNAMIC_COLOR] = v }
    suspend fun setPureBlack(v: Boolean) = edit { it[PURE_BLACK] = v }
    suspend fun setAlternateBackground(v: Boolean) = edit { it[ALTERNATE_BG] = v }
    suspend fun setMessageDividers(v: Boolean) = edit { it[MESSAGE_DIVIDERS] = v }
    suspend fun setHighlightColor(v: Int) = edit { it[HIGHLIGHT_COLOR] = v }
    suspend fun setLoadHistory(v: Boolean) = edit { it[LOAD_HISTORY] = v }
    suspend fun setSmoothScrolling(v: Boolean) = edit { it[SMOOTH_SCROLLING] = v }
    suspend fun setEmotesEnabled(v: Boolean) = edit { it[EMOTES_ENABLED] = v }
    suspend fun setZeroWidthEmotes(v: Boolean) = edit { it[ZERO_WIDTH] = v }
    suspend fun setShowUnlisted7tv(v: Boolean) = edit { it[UNLISTED_7TV] = v }
    suspend fun setSevenTvEvents(v: Boolean) = edit { it[SEVENTV_EVENTS] = v }
    suspend fun setSevenTvPaints(v: Boolean) = edit { it[SEVENTV_PAINTS] = v }
    suspend fun setFfzChannelBadges(v: Boolean) = edit { it[FFZ_CHANNEL_BADGES] = v }
    suspend fun setFfzEffects(v: Boolean) = edit { it[FFZ_EFFECTS] = v }
    suspend fun setUnreadInTitleBar(v: Boolean) = edit { it[UNREAD_TITLE_BAR] = v }
    suspend fun setChannelTabs(v: Boolean) = edit { it[CHANNEL_TABS] = v }
    suspend fun setEmoteSuggestions(v: Boolean) = edit { it[EMOTE_SUGGESTIONS] = v }
    suspend fun setTypedEmoteNames(v: TypedEmoteNames) = edit { it[TYPED_EMOTE_NAMES] = v.name }
    suspend fun setUserSuggestions(v: Boolean) = edit { it[USER_SUGGESTIONS] = v }
    suspend fun setForgiveTypos(v: Boolean) = edit { it[FORGIVE_TYPOS] = v }
    suspend fun setBotCommands(bot: Bot, on: Boolean) = edit { p ->
        val off = named<Bot>(p[BOT_COMMANDS_OFF])
        p[BOT_COMMANDS_OFF] = (if (on) off - bot else off + bot).joinToString(",") { it.name }
    }
    suspend fun setMentionWithAt(v: Boolean) = edit { it[MENTION_WITH_AT] = v }
    suspend fun setBuildStripe(v: Boolean) = edit { it[BUILD_STRIPE] = v }
    suspend fun setAlwaysCountCharacters(v: Boolean) = edit { it[ALWAYS_COUNT_CHARACTERS] = v }
    suspend fun setChatAboveReply(v: Boolean) = edit { it[CHAT_ABOVE_REPLY] = v }
    suspend fun setReadOnly(v: Boolean) = edit { it[READ_ONLY] = v }
    suspend fun setDeletedMessages(v: DeletedMessages) = edit { it[DELETED_MESSAGES] = v.name }
    suspend fun setShowDeletedWhereMod(v: Boolean) = edit { it[SHOW_DELETED_WHERE_MOD] = v }
    suspend fun setUpdateCheck(v: Boolean) = edit { it[UPDATE_CHECK] = v }
    suspend fun setInlineImages(v: Boolean) = edit { it[INLINE_IMAGES] = v }
    suspend fun setShowGifs(v: Boolean) = edit { it[SHOW_GIFS] = v }
    /**
     * Adds hosts new in [ImageLinks.DEFAULT_HOSTS] to an image host list the install has stored; a
     * missing list already means the defaults.
     */
    private suspend fun giveNewImageHosts() = edit { p ->
        val given = p[IMAGE_HOSTS_GIVEN]?.let(::words) ?: ImageLinks.FIRST_DEFAULT_HOSTS
        if (given.containsAll(ImageLinks.DEFAULT_HOSTS)) return@edit
        p[IMAGE_HOSTS]?.let { p[IMAGE_HOSTS] = ImageLinks.withNewDefaults(hosts(it), given).joinToString(",") }
        p[IMAGE_HOSTS_GIVEN] = (given + ImageLinks.DEFAULT_HOSTS).distinct().joinToString(",")
    }

    suspend fun setUploader(v: String) = edit { it[UPLOADER] = v }
    suspend fun setRemovePictureInfo(v: Boolean) = edit { it[REMOVE_PICTURE_INFO] = v }
    suspend fun setShrinkPictures(v: Boolean) = edit { it[SHRINK_PICTURES] = v }
    suspend fun setRecentUploadsKept(v: Int) = edit { it[RECENT_UPLOADS_KEPT] = v }
    suspend fun updateImageHosts(change: (List<String>) -> List<String>): Boolean =
        updateList(StoredSettings.IMAGE_HOSTS, StoredSettings::hosts, MAX_IMAGE_HOSTS, change)
    suspend fun setPostSite(site: PostSite, on: Boolean) = edit { p ->
        val sites = named<PostSite>(p[POST_SITES])
        p[POST_SITES] = (if (on) sites + site else sites - site).joinToString(",") { it.name }
    }
    suspend fun setBlurNsfwPosts(v: Boolean) = edit { it[BLUR_NSFW_POSTS] = v }
    suspend fun updatePostCard(site: PostSite, change: (PostCardSettings) -> PostCardSettings) =
        edit { p -> PostCardStore.write(p, site, change(PostCardStore.read(p, site))) }
    suspend fun setFullLinks(v: Boolean) = edit { it[FULL_LINKS] = v }
    suspend fun setSiteIcons(v: Boolean) = edit { it[SITE_ICONS] = v }
    suspend fun setSiteIconSource(source: SiteIconSource, on: Boolean) = edit { p ->
        val off = named<SiteIconSource>(p[SITE_ICON_SOURCES_OFF])
        p[SITE_ICON_SOURCES_OFF] = (if (on) off - source else off + source).joinToString(",") { it.name }
    }
    /** Moves [source] by [by] places in the order the icon services are asked in. */
    suspend fun moveSiteIconSource(source: SiteIconSource, by: Int) = edit { p ->
        p[SITE_ICON_ORDER] = SiteIconSource.move(siteIconOrder(p[SITE_ICON_ORDER]), source, by).joinToString(",") { it.name }
    }
    suspend fun setLinksInApp(v: Boolean) = edit { it[LINKS_IN_APP] = v }
    suspend fun setPostsInTheirApp(v: Boolean) = edit { it[POSTS_IN_THEIR_APP] = v }
    suspend fun setLinksFullScreen(v: Boolean) = edit { it[LINKS_FULL_SCREEN] = v }
    suspend fun setChatAboveLinks(v: Boolean) = edit { it[CHAT_ABOVE_LINKS] = v }
    suspend fun setUserCardAttachments(v: Boolean) = edit { it[USER_CARD_ATTACHMENTS] = v }
    suspend fun setWhispersInChat(v: Boolean) = edit { it[WHISPERS_IN_CHAT] = v }
    suspend fun setGiftsInOneLine(v: Boolean) = edit { it[GIFTS_IN_ONE_LINE] = v }
    suspend fun setMissedMentionsButton(v: Boolean) = edit { it[MISSED_MENTIONS_BUTTON] = v }
    suspend fun setMobileData(v: MobileData) = edit { it[MOBILE_DATA] = v.name }
    suspend fun setCarouselChannels(v: Boolean) = edit { it[CAROUSEL_CHANNELS] = v }
    suspend fun setChannelOrder(v: ChannelOrder) = edit { it[CHANNEL_ORDER] = v.name }
    suspend fun setHaptics(v: Boolean) = edit { it[HAPTICS] = v }
    suspend fun setKeepScreenOn(v: Boolean) = edit { it[KEEP_SCREEN_ON] = v }
    suspend fun setKeepScreenOnWhenQuiet(v: Boolean) = edit { it[KEEP_SCREEN_ON_WHEN_QUIET] = v }
    suspend fun setDimUntilTouched(v: Boolean) = edit { it[DIM_UNTIL_TOUCHED] = v }
    suspend fun setSeasonalAppIcons(v: Boolean) = edit { it[SEASONAL_APP_ICONS] = v }
    suspend fun setBubbles(v: Boolean) = edit { it[BUBBLES] = v }
    suspend fun setCloseWithApp(v: Boolean) = edit { it[CLOSE_WITH_APP] = v }
    suspend fun setLiveNotifications(v: Boolean) = edit { it[LIVE_NOTIFICATIONS] = v }
    suspend fun setReadWhenWritingElsewhere(v: Boolean) = edit { it[READ_WHEN_WRITING_ELSEWHERE] = v }
    suspend fun setSenderAvatars(v: Boolean) = edit { it[SENDER_AVATARS] = v }
    suspend fun setSpecialMessage(kind: SpecialMessage, on: Boolean) = edit { p ->
        val off = specialMessagesOff(p)
        p[SPECIAL_MESSAGES_OFF] = (if (on) off - kind else off + kind).joinToString(",") { it.name }
        p.remove(FIRST_MESSAGES)
    }
    suspend fun setNameColors(v: NameColorPalette) = edit { it[NAME_COLORS] = v.name }
    suspend fun updateBadgeProviders(change: (Set<BadgeProvider>) -> Set<BadgeProvider>) =
        edit { p -> writeBadgeProviders(p, change(badgeProviders(p))) }
    suspend fun updateEmoteProviders(change: (Set<EmoteProvider>) -> Set<EmoteProvider>) =
        edit { p -> p[EMOTE_PROVIDERS] = change(emoteProviders(p[EMOTE_PROVIDERS])).joinToString(",") { it.name } }
    suspend fun setGlobalEmotes(provider: EmoteProvider, on: Boolean) = edit { p ->
        val off = named<EmoteProvider>(p[GLOBAL_EMOTES_OFF])
        p[GLOBAL_EMOTES_OFF] = (if (on) off - provider else off + provider).joinToString(",") { it.name }
    }

    /** Null until read, so the question does not flash up for an account that answered it. */
    val ownSevenTvStyle: StateFlow<OwnSevenTvStyle?> = store.data.map(StoredSettings::ownSevenTvStyle)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Whether [userId] agreed and 7TV badges are on, both read from one stored state, so a change
     * in between cannot pair an old answer with a new switch.
     */
    suspend fun ownSevenTvStyleAllowed(userId: String): Boolean = store.data.first().let { p ->
        StoredSettings.ownSevenTvStyle(p).allows(userId) && BadgeProvider.SevenTv in StoredSettings.badgeProviders(p)
    }

    /** Saves the answer of [userId], unless [stillFor] says by the time of writing that it no longer stands. */
    suspend fun chooseOwnSevenTvStyle(userId: String, allow: Boolean, stillFor: () -> Boolean = { true }) = edit { p ->
        if (stillFor()) writeOwnSevenTvStyle(p, ownSevenTvStyle(p).chosen(userId, allow))
    }

    suspend fun forgetOwnSevenTvStyle(userIds: Set<String>) = edit { p ->
        writeOwnSevenTvStyle(p, ownSevenTvStyle(p).without(userIds))
    }

    /** The version whose changelog the user has read. Null until one was read. */
    val seenVersion: Flow<String?> = store.data.map { it[SEEN_VERSION] }

    suspend fun setSeenVersion(v: String) = edit { it[SEEN_VERSION] = v }

    /** Whether the screen explaining notifications was shown after the first login. */
    val notificationIntroSeen: Flow<Boolean> = store.data.map { it[NOTIFICATION_INTRO_SEEN] ?: false }

    suspend fun setNotificationIntroSeen() = edit { it[NOTIFICATION_INTRO_SEEN] = true }

    /** The last year whose look back was opened, which takes the confetti off the gear; 0 if none. */
    val recapOpenedYear: Flow<Int> = store.data.map { it[RECAP_OPENED_YEAR] ?: 0 }

    suspend fun setRecapOpenedYear(year: Int) = edit { it[RECAP_OPENED_YEAR] = year }

    /** The last year whose card atop the settings was hidden; it stays under Stats. 0 if none. */
    val recapHiddenYear: Flow<Int> = store.data.map { it[RECAP_HIDDEN_YEAR] ?: 0 }

    suspend fun setRecapHiddenYear(year: Int) = edit { it[RECAP_HIDDEN_YEAR] = year }

    /**
     * When the last backup was saved, in epoch milliseconds; 0 if none was. Not part of [Settings]:
     * a restored backup must not bring its own date along.
     */
    val lastBackupAt: Flow<Long> = store.data.map { it[LAST_BACKUP_AT] ?: 0L }

    suspend fun setLastBackupAt(millis: Long) = edit { it[LAST_BACKUP_AT] = millis }

    /** The settings categories marked as new that were opened, which takes the mark off. */
    val openedNewCategories: Flow<Set<String>> = store.data.map { it[OPENED_NEW_CATEGORIES].orEmpty() }

    suspend fun addOpenedNewCategory(name: String) =
        edit { it[OPENED_NEW_CATEGORIES] = it[OPENED_NEW_CATEGORIES].orEmpty() + name }

    /**
     * How high the keyboard stood, upright and on its side, in px; 0 where it was not up yet. Not
     * part of [Settings]: it belongs to this phone and its keyboard, not to a backup.
     */
    val keyboardHeights: Flow<Pair<Int, Int>> = store.data.map { (it[KEYBOARD_UPRIGHT] ?: 0) to (it[KEYBOARD_SIDEWAYS] ?: 0) }

    suspend fun setKeyboardHeights(upright: Int, sideways: Int) = edit {
        it[KEYBOARD_UPRIGHT] = upright
        it[KEYBOARD_SIDEWAYS] = sideways
    }

    /** Whether the onboarding was gone through. Null until [decideOnboarding] has run once. */
    val onboardingSeen: Flow<Boolean?> = store.data.map { it[ONBOARDING_SEEN] }

    suspend fun setOnboardingSeen(v: Boolean) = edit { it[ONBOARDING_SEEN] = v }

    /** Somebody who updates from a version without the onboarding knows the app already. */
    suspend fun decideOnboarding(firstStart: Boolean) = edit {
        if (it[ONBOARDING_SEEN] == null) it[ONBOARDING_SEEN] = !firstStart
    }

    /**
     * The release GitHub reported at the last check (JSON) and when that was. Not part of
     * [Settings]: it is not a user choice and must not travel with a backup.
     */
    val availableUpdate: Flow<String?> = store.data.map { it[AVAILABLE_UPDATE] }
    val updateCheckedAt: Flow<Long?> = store.data.map { it[UPDATE_CHECKED_AT] }

    suspend fun setAvailableUpdate(json: String, checkedAt: Long) = edit {
        it[AVAILABLE_UPDATE] = json
        it[UPDATE_CHECKED_AT] = checkedAt
    }

    /**
     * What Google Play reported at the last check, or null while the user does not want to know. Read
     * together, as [settings] still has its defaults right after the start and would show it for a moment.
     */
    val playUpdate: Flow<PlayUpdate?> = store.data.map { p ->
        p[PLAY_UPDATE]?.takeIf { p[StoredSettings.UPDATE_CHECK] != false }?.let { PlayUpdate(it, hiddenInChat = it == p[PLAY_UPDATE_HIDDEN]) }
    }

    suspend fun setPlayUpdate(versionCode: Int?, checkedAt: Long) = edit {
        if (versionCode == null) it.remove(PLAY_UPDATE) else it[PLAY_UPDATE] = versionCode
        it[UPDATE_CHECKED_AT] = checkedAt
    }

    suspend fun hidePlayUpdate(versionCode: Int) = edit { it[PLAY_UPDATE_HIDDEN] = versionCode }

    /**
     * The app icon picked by hand (an [me.lesh.chatter.util.AppIcon] name) and the season window
     * whose icon was set by itself last. The pending one is chosen, but waits for the app to be left.
     * Not part of [Settings]: the launcher holds the icon itself, and a backup must not change it.
     */
    suspend fun ownAppIcon(): String? = store.data.first()[OWN_APP_ICON]
    suspend fun setOwnAppIcon(name: String) = edit { it[OWN_APP_ICON] = name }
    suspend fun lastAutoAppIcon(): String? = store.data.first()[LAST_AUTO_APP_ICON]
    suspend fun setLastAutoAppIcon(window: String?) = edit { if (window == null) it.remove(LAST_AUTO_APP_ICON) else it[LAST_AUTO_APP_ICON] = window }
    suspend fun pendingAppIcon(): String? = store.data.first()[PENDING_APP_ICON]
    suspend fun setPendingAppIcon(name: String?) = edit { if (name == null) it.remove(PENDING_APP_ICON) else it[PENDING_APP_ICON] = name }

    /**
     * Writes every setting, for restoring a backup. The number of uploads to keep only goes up: the
     * next upload would drop the older ones with their deletion links, which no backup brings back.
     */
    suspend fun replaceAll(s: Settings) = edit { p ->
        writeAll(p, s.copy(recentUploadsKept = maxOf(s.recentUploadsKept, read(p).recentUploadsKept)))
    }

    /**
     * Names of the most recently used emotes, newest first. Not part of [settings]: they change with
     * every emote used, and every screen reading the settings would be drawn again.
     */
    val recentEmotes: StateFlow<List<String>> = store.data
        .map(::recentEmotesIn)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** The names as stored, where [recentEmotes] would still be empty right after the start. */
    suspend fun storedRecentEmotes(): List<String> = recentEmotesIn(store.data.first())

    private fun recentEmotesIn(p: Preferences): List<String> = p[RECENT_EMOTES].orEmpty().split(' ').filter { it.isNotEmpty() }

    suspend fun setRecentEmotes(names: List<String>) = edit { it[RECENT_EMOTES] = names.joinToString(" ") }

    suspend fun addRecentEmote(name: String) = edit { p ->
        val list = p[RECENT_EMOTES].orEmpty().split(' ').filter { it.isNotEmpty() && it != name }
        p[RECENT_EMOTES] = (listOf(name) + list).take(MAX_RECENT).joinToString(" ")
    }

    companion object {
        /** In each of the two lists, of highlighted and of hidden words. */
        const val MAX_KEYWORDS = 1000
        const val MAX_IMAGE_HOSTS = 200

        private val RECENT_EMOTES = stringPreferencesKey("recent_emotes")
        /** Default hosts this install has been given, so each is added only once. */
        private val IMAGE_HOSTS_GIVEN = stringPreferencesKey("image_hosts_given")
        private val SEEN_VERSION = stringPreferencesKey("seen_changelog_version")
        private val NOTIFICATION_INTRO_SEEN = booleanPreferencesKey("notification_intro_seen")
        private val ONBOARDING_SEEN = booleanPreferencesKey("onboarding_seen")
        private val RECAP_OPENED_YEAR = intPreferencesKey("recap_opened_year")
        private val RECAP_HIDDEN_YEAR = intPreferencesKey("recap_hidden_year")
        private val LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        private val OPENED_NEW_CATEGORIES = stringSetPreferencesKey("opened_new_categories")
        private val KEYBOARD_UPRIGHT = intPreferencesKey("keyboard_height_upright")
        private val KEYBOARD_SIDEWAYS = intPreferencesKey("keyboard_height_sideways")
        private val AVAILABLE_UPDATE = stringPreferencesKey("available_update")
        private val PLAY_UPDATE = intPreferencesKey("play_update")
        private val PLAY_UPDATE_HIDDEN = intPreferencesKey("play_update_hidden")
        private val OWN_APP_ICON = stringPreferencesKey("own_app_icon")
        private val LAST_AUTO_APP_ICON = stringPreferencesKey("last_auto_app_icon")
        private val PENDING_APP_ICON = stringPreferencesKey("pending_app_icon")
        private val UPDATE_CHECKED_AT = longPreferencesKey("update_checked_at")
        private const val MAX_RECENT = 40
    }
}
