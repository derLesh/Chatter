package me.lesh.chatter.ui.settings

import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.DeletedMessages
import me.lesh.chatter.settings.EmoteSize
import me.lesh.chatter.settings.LineSpacing
import me.lesh.chatter.settings.MobileData
import me.lesh.chatter.settings.NameStyle
import me.lesh.chatter.settings.PostCardSettings
import me.lesh.chatter.settings.SpecialMessage
import me.lesh.chatter.settings.TapAction
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.upload.UploadTarget

// The setters of the settings pages, one per setting. Each writes off the main thread; the pages
// follow through MainViewModel.settings.

fun MainViewModel.setUnreadInTitleBar(v: Boolean) = saveSetting { setUnreadInTitleBar(v) }
fun MainViewModel.setChannelTabs(v: Boolean) = saveSetting { setChannelTabs(v) }
fun MainViewModel.setHaptics(v: Boolean) = saveSetting { setHaptics(v) }
fun MainViewModel.setKeepScreenOn(v: Boolean) = saveSetting { setKeepScreenOn(v) }
fun MainViewModel.setKeepScreenOnWhenQuiet(v: Boolean) = saveSetting { setKeepScreenOnWhenQuiet(v) }
fun MainViewModel.setSeasonalAppIcons(v: Boolean) = saveSetting { setSeasonalAppIcons(v) }
fun MainViewModel.setBubbles(v: Boolean) = saveSetting { setBubbles(v) }
fun MainViewModel.setCloseWithApp(v: Boolean) = saveSetting { setCloseWithApp(v) }
fun MainViewModel.setLiveNotifications(v: Boolean) = saveSetting { setLiveNotifications(v) }
fun MainViewModel.setSenderAvatars(v: Boolean) = saveSetting { setSenderAvatars(v) }

fun MainViewModel.setBadgeProvider(provider: BadgeProvider, enabled: Boolean) {
    saveSetting { updateBadgeProviders { if (enabled) it + provider else it - provider } }
}

fun MainViewModel.setEmoteProvider(provider: EmoteProvider, enabled: Boolean) {
    saveSetting { updateEmoteProviders { if (enabled) it + provider else it - provider } }
}

fun MainViewModel.setGlobalEmotes(provider: EmoteProvider, on: Boolean) = saveSetting { setGlobalEmotes(provider, on) }

fun MainViewModel.setTimestamps(v: TimestampFormat) = saveSetting { setTimestamps(v) }
fun MainViewModel.setNameStyle(v: NameStyle) = saveSetting { setNameStyle(v) }
fun MainViewModel.setMessageTap(v: TapAction) = saveSetting { setMessageTap(v) }
fun MainViewModel.setNameTap(v: TapAction) = saveSetting { setNameTap(v) }
fun MainViewModel.setCopyFirst(v: Boolean) = saveSetting { setCopyFirst(v) }
fun MainViewModel.setUserCardButtonsFirst(v: Boolean) = saveSetting { setUserCardButtonsFirst(v) }
fun MainViewModel.setCatchUpSummary(v: Boolean) = saveSetting { setCatchUpSummary(v) }
fun MainViewModel.setAssistantActions(v: Boolean) = saveSetting { setAssistantActions(v) }
fun MainViewModel.setColorfulCategories(v: Boolean) = saveSetting { setColorfulCategories(v) }
fun MainViewModel.setSendRepeats(v: Boolean) = saveSetting { setSendRepeats(v) }
fun MainViewModel.setDeletedMessages(v: DeletedMessages) = saveSetting { setDeletedMessages(v) }
fun MainViewModel.setEmoteSuggestions(v: Boolean) = saveSetting { setEmoteSuggestions(v) }
fun MainViewModel.setMentionWithAt(v: Boolean) = saveSetting { setMentionWithAt(v) }

fun MainViewModel.setBuildStripe(v: Boolean) = saveSetting { setBuildStripe(v) }
fun MainViewModel.setAlwaysCountCharacters(v: Boolean) = saveSetting { setAlwaysCountCharacters(v) }
fun MainViewModel.setReadOnly(v: Boolean) = saveSetting { setReadOnly(v) }
fun MainViewModel.setUserSuggestions(v: Boolean) = saveSetting { setUserSuggestions(v) }
fun MainViewModel.setBotCommands(bot: Bot, on: Boolean) = saveSetting { setBotCommands(bot, on) }

fun MainViewModel.setFontSize(v: Float) = saveSetting { setFontSize(v) }
fun MainViewModel.setLineSpacing(v: LineSpacing) = saveSetting { setLineSpacing(v) }
fun MainViewModel.setEmoteSize(v: EmoteSize) = saveSetting { setEmoteSize(v) }
fun MainViewModel.setMessageLimit(v: Int) = saveSetting { setMessageLimit(v) }

/** Adds highlight words. Commas split, so a pasted list becomes separate words. */
fun MainViewModel.addMentionKeyword(input: String) = saveSetting { tellIfFull(updateMentionKeywords { withWords(it, input) ?: it }) }

fun MainViewModel.removeMentionKeyword(word: String) {
    saveSetting { updateMentionKeywords { list -> list.filterNot { it.equals(word, ignoreCase = true) } } }
}

fun MainViewModel.addMuteKeyword(input: String) = saveSetting { tellIfFull(updateMuteKeywords { withWords(it, input) ?: it }) }

fun MainViewModel.removeMuteKeyword(word: String) {
    saveSetting { updateMuteKeywords { list -> list.filterNot { it.equals(word, ignoreCase = true) } } }
}

/** The list with [input] added, or null if it holds nothing new. */
private fun withWords(current: List<String>, input: String): List<String>? {
    val added = input.split(',').map { it.trim() }
        .filter { it.isNotEmpty() && current.none { word -> word.equals(it, ignoreCase = true) } }
        .distinctBy { it.lowercase() }
    return if (added.isEmpty()) null else current + added
}

fun MainViewModel.setThemeMode(v: ThemeMode) = saveSetting { setThemeMode(v) }
fun MainViewModel.setDynamicColor(v: Boolean) = saveSetting { setDynamicColor(v) }

fun MainViewModel.setMobileData(v: MobileData) = saveSetting { setMobileData(v) }
fun MainViewModel.setPureBlack(v: Boolean) = saveSetting { setPureBlack(v) }
fun MainViewModel.setSpecialMessage(kind: SpecialMessage, on: Boolean) = saveSetting { setSpecialMessage(kind, on) }
fun MainViewModel.setNameColors(v: NameColorPalette) = saveSetting { setNameColors(v) }
fun MainViewModel.setAlternateBackground(v: Boolean) = saveSetting { setAlternateBackground(v) }
fun MainViewModel.setMessageDividers(v: Boolean) = saveSetting { setMessageDividers(v) }
fun MainViewModel.setHighlightColor(v: Int) = saveSetting { setHighlightColor(v) }
fun MainViewModel.setSmoothScrolling(v: Boolean) = saveSetting { setSmoothScrolling(v) }
fun MainViewModel.setInlineImages(v: Boolean) = saveSetting { setInlineImages(v) }
fun MainViewModel.setLinksInApp(v: Boolean) = saveSetting { setLinksInApp(v) }
fun MainViewModel.setPostsInTheirApp(v: Boolean) = saveSetting { setPostsInTheirApp(v) }
fun MainViewModel.setLinksFullScreen(v: Boolean) = saveSetting { setLinksFullScreen(v) }
fun MainViewModel.setChatAboveLinks(v: Boolean) = saveSetting { setChatAboveLinks(v) }
fun MainViewModel.setUploader(v: UploadTarget) = saveSetting { setUploader(v.id) }
fun MainViewModel.setRemovePictureInfo(v: Boolean) = saveSetting { setRemovePictureInfo(v) }
fun MainViewModel.setRecentUploadsKept(v: Int) = viewModelScope.launch {
    c.settings.setRecentUploadsKept(v)
    c.uploadHistory.keepAtMost(v)
}

fun MainViewModel.setShowGifs(v: Boolean) = saveSetting { setShowGifs(v) }
fun MainViewModel.setPostSite(site: PostSite, on: Boolean) = saveSetting { setPostSite(site, on) }
fun MainViewModel.setBlurNsfwPosts(v: Boolean) = saveSetting { setBlurNsfwPosts(v) }
fun MainViewModel.updatePostCard(site: PostSite, change: (PostCardSettings) -> PostCardSettings) = saveSetting { updatePostCard(site, change) }
fun MainViewModel.setFullLinks(v: Boolean) = saveSetting { setFullLinks(v) }
fun MainViewModel.setSiteIcons(v: Boolean) = saveSetting { setSiteIcons(v) }
fun MainViewModel.setSiteIconSource(source: SiteIconSource, on: Boolean) = saveSetting { setSiteIconSource(source, on) }
fun MainViewModel.moveSiteIconSource(source: SiteIconSource, by: Int) = saveSetting { moveSiteIconSource(source, by) }
fun MainViewModel.setUserCardAttachments(v: Boolean) = saveSetting { setUserCardAttachments(v) }
fun MainViewModel.setWhispersInChat(v: Boolean) = saveSetting { setWhispersInChat(v) }

/** Turns whatever was pasted into bare hosts. */
fun MainViewModel.addImageHost(input: String) {
    val added = input.split(',').map { ImageLinks.cleanHost(it) }.filter { it.isNotEmpty() }.distinct()
    val (usable, unusable) = added.partition(ImageLinks::isPlainHost)
    if (unusable.isNotEmpty()) refuseImageHost()
    if (usable.isEmpty()) return
    saveSetting { tellIfFull(updateImageHosts { current -> current + usable.filter { it !in current } }) }
}

/** A name without a dot would stand for every site under it, and a backup drops it for that. */
private fun MainViewModel.refuseImageHost() {
    viewModelScope.launch { tell(UiMessage(R.string.settings_image_hosts_invalid)) }
}

fun MainViewModel.removeImageHost(host: String) = saveSetting { updateImageHosts { it - host } }

/** Edits [old] in place, keeping the user's order. */
fun MainViewModel.editImageHost(old: String, input: String) {
    val host = ImageLinks.cleanHost(input)
    if (host.isEmpty() || host == old) return
    if (!ImageLinks.isPlainHost(host)) return refuseImageHost()
    viewModelScope.launch {
        c.settings.updateImageHosts { current ->
            val at = current.indexOf(old)
            when {
                at < 0 -> current
                // Already in the list further down; would be listed twice.
                host in current -> current - old
                else -> current.toMutableList().also { it[at] = host }
            }
        }
    }
}

/** Back to the default hosts. */
fun MainViewModel.resetImageHosts() = saveSetting { updateImageHosts { ImageLinks.DEFAULT_HOSTS } }

fun MainViewModel.setCarouselChannels(v: Boolean) = saveSetting { setCarouselChannels(v) }
fun MainViewModel.setEmotesEnabled(v: Boolean) = saveSetting { setEmotesEnabled(v) }
fun MainViewModel.setZeroWidthEmotes(v: Boolean) = saveSetting { setZeroWidthEmotes(v) }
fun MainViewModel.setShowUnlisted7tv(v: Boolean) = saveSetting { setShowUnlisted7tv(v) }
fun MainViewModel.setSevenTvEvents(v: Boolean) = saveSetting { setSevenTvEvents(v) }
fun MainViewModel.setSevenTvPaints(v: Boolean) = saveSetting { setSevenTvPaints(v) }
fun MainViewModel.setFfzChannelBadges(v: Boolean) = saveSetting { setFfzChannelBadges(v) }
fun MainViewModel.setFfzEffects(v: Boolean) = saveSetting { setFfzEffects(v) }
fun MainViewModel.setLoadHistory(v: Boolean) = saveSetting { setLoadHistory(v) }
fun MainViewModel.setAnimatedEmotes(v: Boolean) = saveSetting { setAnimatedEmotes(v) }
fun MainViewModel.setSlowIdleEmotes(v: Boolean) = saveSetting { setSlowIdleEmotes(v) }

fun MainViewModel.setUpdateCheck(v: Boolean) {
    viewModelScope.launch {
        c.settings.setUpdateCheck(v)
        // After a long time off, the stored answer may be stale.
        if (v) c.updates.checkIfDue()
    }
}
