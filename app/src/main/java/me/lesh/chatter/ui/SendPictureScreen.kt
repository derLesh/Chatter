package me.lesh.chatter.ui

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.retain.retain
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.compose.AsyncImage
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import me.lesh.chatter.R
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.irc.ConnectionState
import me.lesh.chatter.ui.channels.AddChannelSheet
import me.lesh.chatter.ui.channels.ChannelAvatar
import me.lesh.chatter.ui.chat.InputBar
import me.lesh.chatter.ui.picture.PictureEditorHost
import me.lesh.chatter.ui.pill.MessagePillHost
import me.lesh.chatter.ui.pill.PillContent
import me.lesh.chatter.ui.pill.PillSurface
import me.lesh.chatter.ui.pill.PillTone
import me.lesh.chatter.ui.pill.StatusPill
import me.lesh.chatter.ui.pill.showPill
import me.lesh.chatter.upload.UploadTarget

/**
 * Sends pictures shared from another app, picked or taken in the input: the one picked from the
 * strip fills the screen, and the strip, the channel, the upload site and the chat's own input lie
 * over its lower edge. The strip adds more from the picker or the camera, up to what one message
 * holds. What the upload is doing shows in a pill, as the chat shows its connection.
 */
@Composable
fun SendPictureScreen(vm: MainViewModel) {
    // The editor takes the whole screen, as the picture does here: only what lies over it changes.
    AnimatedContent(
        targetState = vm.pictureEditing.session,
        transitionSpec = { fadeIn() togetherWith fadeOut() },
        contentKey = { it != null },
        label = "picture editor",
    ) { editing ->
        if (editing == null) SendPicture(vm) else PictureEditorHost(vm.pictureEditing, editing, vm.picture)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SendPicture(vm: MainViewModel) {
    val sender = vm.picture
    val pictures = sender.pictures
    if (pictures.isEmpty()) return
    // Registered here as well: the chat that registers them for its input is not composed meanwhile.
    val pick = pickPicture(vm)
    val takePhoto = takePhoto(vm)
    val auth by vm.authState.collectAsStateWithLifecycle()
    val channels by vm.channels.collectAsStateWithLifecycle()
    val channelsLoaded by vm.channelsLoaded.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val targets = vm.uploaderSetup.collectAsStateWithLifecycle().value.targets
    val connection by vm.connection.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val powerSave by vm.powerSaveMode.collectAsStateWithLifecycle()
    val saveData by vm.saveData.collectAsStateWithLifecycle()
    // As in the chat: the setting, battery saver and data saving all still the emotes.
    val emoteLoader = if (settings.animatedEmotes && !powerSave && !saveData) vm.imageLoader else vm.staticImageLoader
    // Not saved: after Android ended the app the pictures may be gone, and these would open over the next ones.
    var choosingChannel by retain { mutableStateOf(false) }
    var choosingUploader by retain { mutableStateOf(false) }
    var addingChannel by retain { mutableStateOf(false) }

    // A channel closed meanwhile, or none known yet when the picture came in on a cold start.
    LaunchedEffect(channels, sender.channel) {
        if (sender.channel !in channels) channels.firstOrNull()?.let(sender::selectChannel)
    }
    // A key changed under Settings, or the site was removed there meanwhile. Again for a picture
    // added to ones already online, which keep their site.
    LaunchedEffect(targets, sender.allOnline) {
        // Null while the site of a restored picture is looked up, which finds the current one itself.
        val chosen = sender.uploader ?: return@LaunchedEffect
        val now = vm.uploaderOrDefault(chosen.id)
        if (now != null && now != chosen) sender.selectUploader(now)
    }
    BackHandler { if (sender.isBusy) sender.cancel() else sender.close() }
    // The chat shows these while it is on screen; here this screen does, such as why the message
    // was not sent, or that a picked picture did not fit in.
    val messages = remember { SnackbarHostState() }
    val resources = LocalResources.current
    val leaving = LocalScreenLeaving.current
    LaunchedEffect(resources, leaving) {
        if (leaving) return@LaunchedEffect
        vm.messages.collect { messages.showPill(pillOf(it, resources)) }
    }
    ShowNotices(sender, messages)
    // Anew for new pictures shared in, which start on the first one rather than scroll back to it.
    val pager = key(sender.session) { rememberPagerState(initialPage = sender.shown) { sender.pictures.size } }
    LaunchedEffect(pager, sender.shown) { if (pager.currentPage != sender.shown) pager.animateScrollToPage(sender.shown) }
    LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.collect(sender::show) }

    // No Surface around the picture, so the input's icons get their color here as in the chat.
    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pager,
                key = { sender.pictures.getOrNull(it)?.picture?.file?.path ?: it },
                modifier = Modifier.fillMaxSize(),
            ) { page ->
                AsyncImage(
                    model = sender.pictures.getOrNull(page)?.picture?.file,
                    contentDescription = null,
                    imageLoader = vm.imageLoader,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            // Darker at both edges, so the bar and the input read on any picture.
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.5f),
                        0.18f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.75f),
                    ),
                ),
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                    .padding(horizontal = 4.dp, vertical = 4.dp),
            ) {
                IconButton(onClick = { if (sender.isBusy) sender.cancel() else sender.close() }) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.picture_close), tint = Color.White)
                }
                Text(
                    pluralStringResource(R.plurals.picture_title, pictures.size, pictures.size),
                    style = MaterialTheme.typography.titleLarge,
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 4.dp),
                )
                val editing = vm.pictureEditing
                IconButton(onClick = editing::open, enabled = editing.canOpen) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.picture_edit),
                        tint = Color.White.copy(alpha = if (editing.canOpen) 1f else 0.4f),
                    )
                }
                // With one picture Close does the same.
                if (pictures.size > 1) {
                    IconButton(onClick = { sender.remove(sender.shown) }, enabled = !sender.isBusy) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = stringResource(R.string.picture_remove),
                            tint = Color.White.copy(alpha = if (sender.isBusy) 0.4f else 1f),
                        )
                    }
                }
                IconButton(onClick = vm::openUploaderSettings) {
                    Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.picture_uploader_settings), tint = Color.White)
                }
            }
            MessagePillHost(messages, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    // One column on wide screens too, as wide as a phone.
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
            ) {
                when {
                    auth == AuthState.Guest -> Gate(R.string.picture_log_in, R.string.guest_log_in, vm::leaveGuest)
                    channelsLoaded && channels.isEmpty() -> Gate(R.string.picture_no_channel, R.string.picture_open_channel) { addingChannel = true }
                    else -> {
                        PictureStrip(sender, vm.imageLoader, onAdd = pick, onTakePhoto = takePhoto)
                        StatusPill(
                            if (sender.awaited > 0) PillContent(pluralStringResource(R.plurals.picture_adding, sender.awaited), PillTone.Busy)
                            else uploadPill(sender.step, sender.uploader?.name.orEmpty(), pictures.size),
                        )
                        if (sender.step == PictureStep.Ready) {
                            Text(
                                pluralStringResource(R.plurals.picture_public, pictures.size),
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.85f),
                                textAlign = TextAlign.Center,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), modifier = Modifier.fillMaxWidth()) {
                            val channel = sender.channel
                            ChoicePill(
                                enabled = !sender.isBusy,
                                onClick = { choosingChannel = true },
                                icon = { ChannelAvatar(info[channel], vm.imageLoader, 24.dp, showLive = false) },
                                text = channel?.let { info[it]?.displayName ?: it } ?: "",
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            val onlyLink = pictures.singleOrNull()?.uploaded?.link
                            ChoicePill(
                                // Once online, a picture stays where it is; a single one shows its link.
                                enabled = !sender.isBusy && !sender.allOnline,
                                onClick = { choosingUploader = true },
                                icon = { UploaderIcon(sender.uploader, 24.dp) },
                                text = onlyLink?.removePrefix("https://") ?: sender.uploader?.name.orEmpty(),
                                modifier = Modifier.weight(1f, fill = false),
                            )
                        }
                        InputBar(
                            value = sender.text,
                            onValueChange = vm.autocomplete::onPictureTextChange,
                            // Offline the picture would be uploaded for a message that cannot go out.
                            enabled = sender.canSend && connection == ConnectionState.Connected,
                            sendHeld = sender.awaited > 0,
                            replyTo = sender.replyTo,
                            replyPictureUrl = replyPictureUrl(vm, sender.replyTo),
                            suggestions = sender.suggestions,
                            imageLoader = emoteLoader,
                            onSuggestion = vm.autocomplete::applyPictureSuggestion,
                            onCancelReply = if (sender.isBusy) null else vm::cancelPictureReply,
                            emotePicker = { modifier, settled ->
                                ChannelEmotePicker(
                                    vm.pickerEmotes,
                                    sender.channel,
                                    emoteLoader,
                                    modifier,
                                    settled,
                                    onPick = { vm.autocomplete.insertIntoPicture(it.name) },
                                    onPickEmoji = { vm.autocomplete.insertIntoPicture(it.value) },
                                )
                            },
                            onSend = { vm.autocomplete.finishPictureText(); sender.send() },
                            drawnEmotes = drawnTypedEmotes(settings, vm.pickerEmotes.version, sender.channel, vm.autocomplete::emoteNamed),
                            recentlySent = { emptyList() },
                            onReuseSent = {},
                            attachedLength = sender.attachedLength,
                            alwaysCountCharacters = settings.alwaysCountCharacters,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }

    if (choosingChannel) {
        PickSheet(
            title = stringResource(R.string.picture_send_to),
            options = channels,
            selected = sender.channel,
            label = { info[it]?.displayName ?: it },
            icon = { ChannelAvatar(info[it], vm.imageLoader, 28.dp, showLive = false) },
            onPick = sender::selectChannel,
            onDismiss = { choosingChannel = false },
        )
    }
    if (choosingUploader) {
        PickSheet(
            title = stringResource(R.string.picture_uploader),
            hint = pluralStringResource(R.plurals.picture_uploader_once, pictures.count { it.uploaded == null }),
            options = targets,
            selected = sender.uploader,
            label = { it.name },
            icon = { UploaderIcon(it, 28.dp) },
            onPick = sender::selectUploader,
            onDismiss = { choosingUploader = false },
            footer = { close ->
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { close(vm::openUploaderSettings) }
                        .padding(vertical = 12.dp, horizontal = 12.dp),
                ) {
                    Icon(Icons.Default.Settings, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(16.dp))
                    Text(
                        stringResource(R.string.picture_uploader_settings),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            },
        )
    }
    if (addingChannel) {
        AddChannelSheet(
            search = vm.channelActions::search,
            loadModerated = vm.channelActions::moderatedToAdd,
            imageLoader = vm.imageLoader,
            onAdd = vm.channelActions::add,
            onDismiss = { addingChannel = false },
        )
    }
}

/** Shows what [sender] has to tell, something new at once. */
@Composable
internal fun ShowNotices(sender: PictureSender, messages: SnackbarHostState) {
    val resources = LocalResources.current
    // Collected rather than the effect's key: taking a notice changes it, and would end its own pill.
    LaunchedEffect(sender, messages, resources) {
        snapshotFlow { sender.notice }.filterNotNull().collectLatest {
            sender.takeNotice()
            messages.showPill(pillOf(it, resources))
        }
    }
}

internal fun pillOf(message: UiMessage, resources: Resources): PillContent =
    message.fill
        ?.let { fill -> PillContent.filled(fill, message.tone) { resources.getString(message.text, it) } }
        ?: PillContent(resources.getString(message.text), message.tone)

/** What stands in for the input when nothing can be sent yet, with the step that changes that. */
@Composable
private fun Gate(text: Int, action: Int, onAction: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
        ) {
            Text(stringResource(text), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(12.dp))
            FilledTonalButton(onClick = onAction) { Text(stringResource(action)) }
        }
    }
}

/** What the upload is doing, for the pill over the picture; nothing while it waits for a tap. */
@Composable
private fun uploadPill(step: PictureStep, site: String, pictures: Int): PillContent? = when (step) {
    PictureStep.Ready -> null
    // In steps of five, so the number does not change with every percent. The text changes in
    // place and only slides in anew with the next picture, which changes what is spoken.
    is PictureStep.Uploading -> {
        val percent = (step.progress * 20).toInt() * 5
        if (step.count == 1) {
            PillContent(
                stringResource(R.string.picture_uploading, percent),
                PillTone.Busy,
                spoken = stringResource(R.string.picture_uploading_spoken),
            )
        } else {
            PillContent(
                stringResource(R.string.picture_uploading_several, percent, step.picture, step.count),
                PillTone.Busy,
                spoken = stringResource(R.string.picture_uploading_several_spoken, step.picture, step.count),
            )
        }
    }
    PictureStep.Sending -> PillContent(stringResource(R.string.picture_sending), PillTone.Busy)
    PictureStep.NotSent -> PillContent(stringResource(R.string.picture_not_sent), PillTone.Error)
    PictureStep.TooLong -> PillContent(pluralStringResource(R.plurals.picture_too_long, pictures), PillTone.Error)
    is PictureStep.UploadFailed -> when (step.reason) {
        UploadFailure.NoConnection -> LocalResources.current.let { resources ->
            PillContent.filled(site, PillTone.Offline) { resources.getString(R.string.picture_failed_connection, it) }
        }
        UploadFailure.NotConfirmed -> LocalResources.current.let { resources ->
            PillContent.filled(site, PillTone.Error) { resources.getString(R.string.picture_failed_not_confirmed, it) }
        }
        UploadFailure.SiteError -> LocalResources.current.let { resources ->
            PillContent.filled(site, PillTone.Error) { resources.getString(R.string.picture_failed_site, it) }
        }
        UploadFailure.TooLarge -> PillContent(stringResource(R.string.picture_failed_too_large), PillTone.Error)
    }
}

/**
 * The pictures going with the message, small: a tap shows one large, and a check marks those
 * already online. After them come the picker and the camera, for more, while the message has room.
 */
@Composable
private fun PictureStrip(sender: PictureSender, imageLoader: ImageLoader, onAdd: () -> Unit, onTakePhoto: (() -> Unit)?) {
    val pictures = sender.pictures
    val enabled = !sender.isBusy
    val scroll = rememberScrollState()
    val step = with(LocalDensity.current) { (THUMBNAIL + STRIP_GAP).toPx() }
    // Keeps the one shown in view, such as one just added past the edge. Again once the strip is
    // measured and as it grows: before, the scroll stops short.
    LaunchedEffect(sender.shown, pictures.size, scroll.viewportSize, scroll.maxValue) {
        scroll.animateScrollTo((sender.shown * step + step / 2 - scroll.viewportSize / 2f).toInt().coerceAtLeast(0))
    }
    // Centered while it fits; wider, it scrolls from the left edge.
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(horizontalArrangement = Arrangement.spacedBy(STRIP_GAP), modifier = Modifier.horizontalScroll(scroll)) {
            pictures.forEachIndexed { index, item ->
                val label = stringResource(R.string.picture_shown, index + 1, pictures.size)
                val uploaded = stringResource(R.string.picture_uploaded)
                Box(
                    Modifier
                        .size(THUMBNAIL)
                        .clip(RoundedCornerShape(12.dp))
                        .border(
                            if (index == sender.shown) 2.dp else 1.dp,
                            Color.White.copy(alpha = if (index == sender.shown) 1f else 0.4f),
                            RoundedCornerShape(12.dp),
                        )
                        .selectable(selected = index == sender.shown, onClick = { sender.show(index) })
                        .semantics {
                            contentDescription = label
                            if (item.uploaded != null) stateDescription = uploaded
                        },
                ) {
                    AsyncImage(
                        model = item.picture.file,
                        contentDescription = null,
                        imageLoader = imageLoader,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                    if (item.uploaded != null) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(4.dp)
                                .size(16.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape)
                                .padding(2.dp),
                        )
                    }
                }
            }
            if (sender.room > 0) {
                StripButton(R.drawable.ic_add_photo_alternate, stringResource(R.string.picture_add), enabled, onAdd)
                onTakePhoto?.let { StripButton(R.drawable.ic_photo_camera, stringResource(R.string.picture_take_photo), enabled, it) }
            }
        }
    }
}

private val THUMBNAIL = 56.dp
private val STRIP_GAP = 8.dp

@Composable
private fun StripButton(icon: Int, label: String, enabled: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
        contentColor = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.size(THUMBNAIL),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painterResource(icon),
                contentDescription = label,
                modifier = Modifier.size(24.dp),
                tint = LocalContentColor.current.copy(alpha = if (enabled) 1f else 0.4f),
            )
        }
    }
}

/** A small choice over the picture: what it is set to, and a tap to change it. */
@Composable
private fun ChoicePill(
    enabled: Boolean,
    onClick: () -> Unit,
    icon: @Composable () -> Unit,
    text: String,
    modifier: Modifier = Modifier,
) {
    PillSurface(
        modifier = modifier,
        onClick = onClick,
        enabled = enabled,
        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.9f),
        // Spelled out: with the see-through color Material cannot find the matching text color.
        contentColor = MaterialTheme.colorScheme.onSurface,
        // Flat on the picture, as it was: a shadow would show through the see-through fill.
        shadowElevation = 0.dp,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 4.dp, end = if (enabled) 6.dp else 12.dp, top = 4.dp, bottom = 4.dp),
        ) {
            icon()
            Spacer(Modifier.width(6.dp))
            Text(text, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            if (enabled) Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(18.dp))
        }
    }
}

/** The site's favicon, shipped with the app; a site of the user's own gets its first letter. */
@Composable
internal fun UploaderIcon(target: UploadTarget?, size: Dp) = UploaderIcon(target?.favicon, target?.name, size)

/** [favicon], or the first letter of [name] where there is none. */
@Composable
internal fun UploaderIcon(favicon: Int?, name: String?, size: Dp) {
    if (favicon != null) {
        Image(
            painterResource(favicon),
            contentDescription = null,
            modifier = Modifier.size(size).clip(CircleShape).background(Color.White).padding(size / 8),
        )
    } else {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer)
                // A picture of the site like its favicon, and its name stands beside it.
                .clearAndSetSemantics {},
        ) {
            Text(
                name?.firstOrNull()?.uppercase() ?: "⋯",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/**
 * A sheet of options, one row each with a radio button and a picture. Picking one closes it.
 * [footer] gets `close`, which slides the sheet away before running its action.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> PickSheet(
    title: String,
    options: List<T>,
    selected: T?,
    label: @Composable (T) -> String,
    icon: @Composable (T) -> Unit,
    onPick: (T) -> Unit,
    onDismiss: () -> Unit,
    hint: String? = null,
    footer: (@Composable (close: (() -> Unit) -> Unit) -> Unit)? = null,
) {
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val close = { action: () -> Unit ->
        scope.launch { sheet.hide() }.invokeOnCompletion {
            onDismiss()
            action()
        }
        Unit
    }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            hint?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 4.dp),
                )
            }
            options.forEach { option ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(selected = option == selected, role = Role.RadioButton, onClick = { close { onPick(option) } })
                        .padding(vertical = 4.dp),
                ) {
                    RadioButton(selected = option == selected, onClick = null, modifier = Modifier.size(48.dp))
                    icon(option)
                    Spacer(Modifier.width(12.dp))
                    Text(label(option), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            footer?.invoke(close)
        }
    }
}
