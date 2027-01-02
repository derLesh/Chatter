package me.lesh.chatter.ui.settings

import me.lesh.chatter.R
import me.lesh.chatter.badges.BadgeProvider
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.ImageLinks
import me.lesh.chatter.chat.PostSite
import me.lesh.chatter.chat.SiteIconSource
import me.lesh.chatter.emotes.EmoteProvider
import me.lesh.chatter.settings.ChannelOrder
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
import me.lesh.chatter.settings.TypedEmoteNames
import me.lesh.chatter.ui.UiMessage
import me.lesh.chatter.ui.theme.NameColorPalette
import me.lesh.chatter.upload.UploadTarget

// The setters of the settings pages, one per setting. Each writes off the main thread; the pages
// follow through SettingsViewModel.settings.

internal fun SettingsViewModel.setUnreadInTitleBar(v: Boolean) = save { setUnreadInTitleBar(v) }
internal fun SettingsViewModel.setChannelTabs(v: Boolean) = save { setChannelTabs(v) }
internal fun SettingsViewModel.setHaptics(v: Boolean) = save { setHaptics(v) }
internal fun SettingsViewModel.setKeepScreenOn(v: Boolean) = save { setKeepScreenOn(v) }
internal fun SettingsViewModel.setKeepScreenOnWhenQuiet(v: Boolean) = save { setKeepScreenOnWhenQuiet(v) }
internal fun SettingsViewModel.setDimUntilTouched(v: Boolean) = save { setDimUntilTouched(v) }
internal fun SettingsViewModel.setSeasonalAppIcons(v: Boolean) = save { setSeasonalAppIcons(v) }
internal fun SettingsViewModel.setBubbles(v: Boolean) = save { setBubbles(v) }
internal fun SettingsViewModel.setCloseWithApp(v: Boolean) = save { setCloseWithApp(v) }
internal fun SettingsViewModel.setLiveNotifications(v: Boolean) = save { setLiveNotifications(v) }
internal fun SettingsViewModel.setReadWhenWritingElsewhere(v: Boolean) = save { setReadWhenWritingElsewhere(v) }
internal fun SettingsViewModel.setSenderAvatars(v: Boolean) = save { setSenderAvatars(v) }

internal fun SettingsViewModel.setBadgeProvider(provider: BadgeProvider, enabled: Boolean) {
    save { updateBadgeProviders { if (enabled) it + provider else it - provider } }
}

internal fun SettingsViewModel.setEmoteProvider(provider: EmoteProvider, enabled: Boolean) {
    save { updateEmoteProviders { if (enabled) it + provider else it - provider } }
}

internal fun SettingsViewModel.setGlobalEmotes(provider: EmoteProvider, on: Boolean) = save { setGlobalEmotes(provider, on) }

internal fun SettingsViewModel.setTimestamps(v: TimestampFormat) = save { setTimestamps(v) }
internal fun SettingsViewModel.setNameStyle(v: NameStyle) = save { setNameStyle(v) }
internal fun SettingsViewModel.setMessageTap(v: TapAction) = save { setMessageTap(v) }
internal fun SettingsViewModel.setSwipeToReply(v: Boolean) = save { setSwipeToReply(v) }
internal fun SettingsViewModel.setNameTap(v: TapAction) = save { setNameTap(v) }
internal fun SettingsViewModel.setCopyFirst(v: Boolean) = save { setCopyFirst(v) }
internal fun SettingsViewModel.setUserCardButtonsFirst(v: Boolean) = save { setUserCardButtonsFirst(v) }
internal fun SettingsViewModel.setCatchUpSummary(v: Boolean) = save { setCatchUpSummary(v) }
internal fun SettingsViewModel.setAssistantActions(v: Boolean) = save { setAssistantActions(v) }
internal fun SettingsViewModel.setColorfulCategories(v: Boolean) = save { setColorfulCategories(v) }
internal fun SettingsViewModel.setSendRepeats(v: Boolean) = save { setSendRepeats(v) }
internal fun SettingsViewModel.setNewestAfterSending(v: Boolean) = save { setNewestAfterSending(v) }
internal fun SettingsViewModel.setDeletedMessages(v: DeletedMessages) = save { setDeletedMessages(v) }
internal fun SettingsViewModel.setShowDeletedWhereMod(v: Boolean) = save { setShowDeletedWhereMod(v) }
internal fun SettingsViewModel.setEmoteSuggestions(v: Boolean) = save { setEmoteSuggestions(v) }
internal fun SettingsViewModel.setTypedEmoteNames(v: TypedEmoteNames) = save { setTypedEmoteNames(v) }
internal fun SettingsViewModel.setMentionWithAt(v: Boolean) = save { setMentionWithAt(v) }

internal fun SettingsViewModel.setBuildStripe(v: Boolean) = save { setBuildStripe(v) }
internal fun SettingsViewModel.setAlwaysCountCharacters(v: Boolean) = save { setAlwaysCountCharacters(v) }
internal fun SettingsViewModel.setChatAboveReply(v: Boolean) = save { setChatAboveReply(v) }
internal fun SettingsViewModel.setReadOnly(v: Boolean) = save { setReadOnly(v) }
internal fun SettingsViewModel.setUserSuggestions(v: Boolean) = save { setUserSuggestions(v) }
internal fun SettingsViewModel.setForgiveTypos(v: Boolean) = save { setForgiveTypos(v) }
internal fun SettingsViewModel.setBotCommands(bot: Bot, on: Boolean) = save { setBotCommands(bot, on) }

internal fun SettingsViewModel.setFontSize(v: Float) = save { setFontSize(v) }
internal fun SettingsViewModel.setLineSpacing(v: LineSpacing) = save { setLineSpacing(v) }
internal fun SettingsViewModel.setEmoteSize(v: EmoteSize) = save { setEmoteSize(v) }
internal fun SettingsViewModel.setMessageLimit(v: Int) = save { setMessageLimit(v) }

/** Adds highlight words. Commas split, so a pasted list becomes separate words. */
internal fun SettingsViewModel.addMentionKeyword(input: String) = save { tellIfFull(updateMentionKeywords { withWords(it, input) ?: it }) }

internal fun SettingsViewModel.removeMentionKeyword(word: String) {
    save { updateMentionKeywords { list -> list.filterNot { it.equals(word, ignoreCase = true) } } }
}

internal fun SettingsViewModel.addMuteKeyword(input: String) = save { tellIfFull(updateMuteKeywords { withWords(it, input) ?: it }) }

internal fun SettingsViewModel.removeMuteKeyword(word: String) {
    save { updateMuteKeywords { list -> list.filterNot { it.equals(word, ignoreCase = true) } } }
}

/** The list with [input] added, or null if it holds nothing new. */
private fun withWords(current: List<String>, input: String): List<String>? {
    val added = input.split(',').map { it.trim() }
        .filter { it.isNotEmpty() && current.none { word -> word.equals(it, ignoreCase = true) } }
        .distinctBy { it.lowercase() }
    return if (added.isEmpty()) null else current + added
}

internal fun SettingsViewModel.setThemeMode(v: ThemeMode) = save { setThemeMode(v) }
internal fun SettingsViewModel.setDynamicColor(v: Boolean) = save { setDynamicColor(v) }

internal fun SettingsViewModel.setMobileData(v: MobileData) = save { setMobileData(v) }
internal fun SettingsViewModel.setPureBlack(v: Boolean) = save { setPureBlack(v) }
internal fun SettingsViewModel.setSpecialMessage(kind: SpecialMessage, on: Boolean) = save { setSpecialMessage(kind, on) }
internal fun SettingsViewModel.setNameColors(v: NameColorPalette) = save { setNameColors(v) }
internal fun SettingsViewModel.setAlternateBackground(v: Boolean) = save { setAlternateBackground(v) }
internal fun SettingsViewModel.setMessageDividers(v: Boolean) = save { setMessageDividers(v) }
internal fun SettingsViewModel.setHighlightColor(v: Int) = save { setHighlightColor(v) }
internal fun SettingsViewModel.setInlineImages(v: Boolean) = save { setInlineImages(v) }
internal fun SettingsViewModel.setLinksInApp(v: Boolean) = save { setLinksInApp(v) }
internal fun SettingsViewModel.setPostsInTheirApp(v: Boolean) = save { setPostsInTheirApp(v) }
internal fun SettingsViewModel.setLinksFullScreen(v: Boolean) = save { setLinksFullScreen(v) }
internal fun SettingsViewModel.setChatAboveLinks(v: Boolean) = save { setChatAboveLinks(v) }
internal fun SettingsViewModel.setUploader(v: UploadTarget) = save { setUploader(v.id) }
internal fun SettingsViewModel.setRemovePictureInfo(v: Boolean) = save { setRemovePictureInfo(v) }
internal fun SettingsViewModel.setShrinkPictures(v: Boolean) = save { setShrinkPictures(v) }

internal fun SettingsViewModel.setShowGifs(v: Boolean) = save { setShowGifs(v) }
internal fun SettingsViewModel.setPostSite(site: PostSite, on: Boolean) = save { setPostSite(site, on) }
internal fun SettingsViewModel.setBlurNsfwPosts(v: Boolean) = save { setBlurNsfwPosts(v) }
internal fun SettingsViewModel.updatePostCard(site: PostSite, change: (PostCardSettings) -> PostCardSettings) = save { updatePostCard(site, change) }
internal fun SettingsViewModel.setFullLinks(v: Boolean) = save { setFullLinks(v) }
internal fun SettingsViewModel.setSiteIcons(v: Boolean) = save { setSiteIcons(v) }
internal fun SettingsViewModel.setSiteIconSource(source: SiteIconSource, on: Boolean) = save { setSiteIconSource(source, on) }
internal fun SettingsViewModel.moveSiteIconSource(source: SiteIconSource, by: Int) = save { moveSiteIconSource(source, by) }
internal fun SettingsViewModel.setUserCardAttachments(v: Boolean) = save { setUserCardAttachments(v) }
internal fun SettingsViewModel.setWhispersInChat(v: Boolean) = save { setWhispersInChat(v) }
internal fun SettingsViewModel.setGiftsInOneLine(v: Boolean) = save { setGiftsInOneLine(v) }
internal fun SettingsViewModel.setMissedMentionsButton(v: Boolean) = save { setMissedMentionsButton(v) }

/** Turns whatever was pasted into bare hosts. */
internal fun SettingsViewModel.addImageHost(input: String) {
    val added = input.split(',').map { ImageLinks.cleanHost(it) }.filter { it.isNotEmpty() }.distinct()
    val (usable, unusable) = added.partition(ImageLinks::isPlainHost)
    if (unusable.isNotEmpty()) refuseImageHost()
    if (usable.isEmpty()) return
    save { tellIfFull(updateImageHosts { current -> current + usable.filter { it !in current } }) }
}

/** A name without a dot would stand for every site under it, and a backup drops it for that. */
private fun SettingsViewModel.refuseImageHost() = save { tell(UiMessage(R.string.settings_image_hosts_invalid)) }

internal fun SettingsViewModel.removeImageHost(host: String) = save { updateImageHosts { it - host } }

/** Edits [old] in place, keeping the user's order. */
internal fun SettingsViewModel.editImageHost(old: String, input: String) {
    val host = ImageLinks.cleanHost(input)
    if (host.isEmpty() || host == old) return
    if (!ImageLinks.isPlainHost(host)) return refuseImageHost()
    save {
        updateImageHosts { current ->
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

internal fun SettingsViewModel.resetImageHosts() = save { updateImageHosts { ImageLinks.DEFAULT_HOSTS } }

internal fun SettingsViewModel.setCarouselChannels(v: Boolean) = save { setCarouselChannels(v) }
internal fun SettingsViewModel.setChannelOrder(v: ChannelOrder) = save { setChannelOrder(v) }
internal fun SettingsViewModel.setEmotesEnabled(v: Boolean) = save { setEmotesEnabled(v) }
internal fun SettingsViewModel.setZeroWidthEmotes(v: Boolean) = save { setZeroWidthEmotes(v) }
internal fun SettingsViewModel.setShowUnlisted7tv(v: Boolean) = save { setShowUnlisted7tv(v) }
internal fun SettingsViewModel.setSevenTvEvents(v: Boolean) = save { setSevenTvEvents(v) }
internal fun SettingsViewModel.setSevenTvPaints(v: Boolean) = save { setSevenTvPaints(v) }
internal fun SettingsViewModel.setFfzChannelBadges(v: Boolean) = save { setFfzChannelBadges(v) }
internal fun SettingsViewModel.setFfzEffects(v: Boolean) = save { setFfzEffects(v) }
internal fun SettingsViewModel.setLoadHistory(v: Boolean) = save { setLoadHistory(v) }
internal fun SettingsViewModel.setAnimatedEmotes(v: Boolean) = save { setAnimatedEmotes(v) }
internal fun SettingsViewModel.setSlowIdleEmotes(v: Boolean) = save { setSlowIdleEmotes(v) }

internal fun SettingsViewModel.setUpdateCheck(v: Boolean) = save {
    setUpdateCheck(v)
    // After a long time off, the stored answer may be stale.
    if (v) checkForUpdate()
}
