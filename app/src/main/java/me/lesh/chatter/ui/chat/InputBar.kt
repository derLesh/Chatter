package me.lesh.chatter.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.ui.layout.ContentScale
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.togetherWith
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.fadeOut
import androidx.compose.animation.fadeIn
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.DraggableState
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.DropdownMenuPopupPositionProvider
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.TextButton
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.zIndex
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.geometry.Offset
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.MutatePriority
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.Velocity
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.ImageLoader
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import coil3.compose.AsyncImage
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelInfo
import me.lesh.chatter.chat.ArgumentHint
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.UsageForm
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatModes
import me.lesh.chatter.chat.ChatRestriction
import me.lesh.chatter.chat.Penalty
import me.lesh.chatter.chat.RoomState
import me.lesh.chatter.chat.SavedMessage
import me.lesh.chatter.chat.ScheduledMessage
import me.lesh.chatter.chat.Snippet
import me.lesh.chatter.chat.SendLimits
import me.lesh.chatter.ui.Suggestion
import me.lesh.chatter.ui.channels.ChannelAvatar
import me.lesh.chatter.ui.channels.formatMinutes
import me.lesh.chatter.ui.theme.readableNameColor
import me.lesh.chatter.ui.theme.isAppInDarkTheme
import me.lesh.chatter.ui.inbox.PersonAvatar
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.Constraints
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size

/**
 * The message input with emote picker, suggestions and reply strip.
 *
 * [emotePicker] opens in place of the keyboard, below the input and as high as the keyboard was,
 * so the message stays in sight while picking; the emote button then brings the keyboard back,
 * and pulled down it closes. It is told when it has finished sliding in, so work that can wait
 * does not take frames from the slide. Without it the button does nothing, as in a preview.
 *
 * On a combined chat [sendChannels] are its channels, and a picture in front of the input shows
 * [sendChannel]; tapping it picks another. Without [onCancelReply] the reply strip cannot be
 * closed, as in a conversation. Each increment of [replyStarts] opens the keyboard; the reply
 * itself cannot signal that, since it also returns with a page's draft. The reply shows as a card
 * with [replyPictureUrl], the picture of the person answered, if known.
 * [onCoveredHeight] gets the input's height without the reply, which floats over the chat instead
 * of pushing it up.
 *
 * Twitch's limits are shown before sending: remaining characters for long messages, slow mode
 * seconds on the send button ([waitUntil]), and a [restriction] instead of the placeholder. A
 * timeout ([penalty]) counts down there too and turns sending off until it ends; a ban only says
 * so, since Twitch does not announce when it is lifted and a message is the only way to find out.
 *
 * While the input is empty three dots in it open a menu over the chat, growing out of them. It
 * holds the user's last messages ([recentlySent]), of which a tap puts one back into the input
 * ([onReuseSent]); with [saved] the user's snippets and saved messages, which go there the same way;
 * with [onPickPicture] and [onTakePhoto] picking or taking a picture to send;
 * and given [chatModes], those of the channel the input sends to when the user moderates it, the
 * chat modes, a change to which goes to [onChatModes] as the wished state. The last messages, the
 * saved ones and the chat modes open as a panel
 * above the input in the menu's place. Inside a [TapWatchHost] a tap anywhere else closes the menu
 * and still does what it does. Unlike the panels the menu cannot be pulled down. Without
 * [menuOverChat] it pushes up what is above, for a place that would cut off what lies outside the
 * input.
 *
 * With [sendLater] the menu offers sending later, and the dots stay while typing for it. Once a
 * time is picked the field is outlined and Send plans the message instead of sending it. The
 * planned messages open as a panel from the menu; only failed ones show above the input.
 *
 * With [suggestionsOverChat] the suggestions take no room: they slide up above the input, over
 * the chat, so a chat that makes room for the input does not move while typing. A bot command's
 * hint sits right on the input, below the suggestions, and can be pulled down behind it for the
 * rest of that command; only its edge then shows, and takes room.
 *
 * [attachedLength] is what the message gets on top of the typed text, like a picture's link: it
 * counts towards Twitch's limit, and the message may go out without text.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class, ExperimentalSharedTransitionApi::class)
@Composable
fun InputBar(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean,
    replyTo: ChatItem?,
    suggestions: List<Suggestion>,
    imageLoader: ImageLoader,
    onSuggestion: (Suggestion) -> Unit,
    onCancelReply: (() -> Unit)?,
    emotePicker: (@Composable (modifier: Modifier, settled: () -> Boolean) -> Unit)?,
    onSend: () -> Unit,
    recentlySent: suspend () -> List<String>,
    onReuseSent: (String) -> Unit,
    modifier: Modifier = Modifier,
    replyStarts: Int = 0,
    waitUntil: Long = 0L,
    restriction: ChatRestriction? = null,
    penalty: Penalty? = null,
    sendChannels: List<String> = emptyList(),
    sendChannel: String? = null,
    channelInfo: Map<String, ChannelInfo> = emptyMap(),
    onSendChannel: (String) -> Unit = {},
    chatModes: RoomState? = null,
    onChatModes: (RoomState) -> Unit = {},
    sendLater: SendLater? = null,
    buildStripe: Boolean = false,
    replyPictureUrl: String? = null,
    onCoveredHeight: ((Int) -> Unit)? = null,
    suggestionsOverChat: Boolean = false,
    menuOverChat: Boolean = true,
    onPickPicture: (() -> Unit)? = null,
    onTakePhoto: (() -> Unit)? = null,
    saved: SavedTexts? = null,
    attachedLength: Int = 0,
    argumentHint: ArgumentHint? = null,
    tuckedHint: String? = null,
    onTuckedHint: (command: String?, forDraft: Int) -> Unit = { _, _ -> },
    draftShown: Int = 0,
) {
    val stripe = buildStripe && BuildStripe.offered
    val choosing = sendChannels.size > 1 && sendChannel != null
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    var emotesOpen by remember { mutableStateOf(false) }
    LaunchedEffect(enabled) { if (!enabled) emotesOpen = false }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = emotesOpen,
        onBackCompleted = { emotesOpen = false },
    )
    // Starting a reply opens the keyboard, so one tap on a message is enough to start typing.
    LaunchedEffect(replyStarts) { if (replyTo != null && enabled) focus.requestFocus() }
    var waitLeft by remember { mutableIntStateOf(0) }
    LaunchedEffect(waitUntil) {
        while (true) {
            val left = ((waitUntil - System.currentTimeMillis() + 999) / 1000).toInt().coerceAtLeast(0)
            waitLeft = left
            if (left == 0) break
            delay(250)
        }
    }
    val timedOutUntil = (penalty as? Penalty.TimedOut)?.until ?: 0L
    var timeoutLeft by remember { mutableLongStateOf(0L) }
    LaunchedEffect(timedOutUntil) {
        while (true) {
            val left = ((timedOutUntil - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
            timeoutLeft = left
            if (left == 0L) break
            delay(250)
        }
    }
    val length = remember(value.text, attachedLength) { SendLimits.length(value.text) + attachedLength }
    val tooLong = length > SendLimits.MAX_LENGTH
    val canSend = enabled && (value.text.isNotBlank() || attachedLength > 0) && !tooLong && waitLeft == 0 && timeoutLeft == 0L
    val plannedTime = sendLater?.plannedTime
    val planning = plannedTime != null
    // Slow mode and a timeout end, so a message can be planned for after them.
    val canPlan = planning && enabled && value.text.isNotBlank() && !tooLong
    // The page and channel the time is being picked for: a change of either meanwhile closes the
    // picker, so the time never lands on another message.
    val pickingFor = "${sendLater?.page}/$sendChannel"
    var choosingTimeFor by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(pickingFor) { if (choosingTimeFor != pickingFor) choosingTimeFor = null }
    val chooseTime = { choosingTimeFor = pickingFor }
    val send = {
        if (sendLater != null && planning) {
            // The time of day picked has passed: rather than send at once, ask for another.
            if (!sendLater.onSendPlanned()) chooseTime()
        } else {
            onSend()
        }
    }
    if (choosingTimeFor != null) {
        SendLaterSheet(
            onPick = {
                sendLater?.onPlanTime(it)
                focus.requestFocus()
                keyboard?.show()
            },
            onDismiss = { choosingTimeFor = null },
        )
    }
    // Something attached counts as typed: the field is then about that message.
    val typed = value.text.isNotEmpty() || attachedLength > 0
    val waiting = sendLater?.waiting.orEmpty()
    val offersMenu = !typed || sendLater != null
    // Offline the planned messages can still be dropped before they go out on reconnecting.
    val menuUsable = enabled || waiting.isNotEmpty()
    val scope = rememberCoroutineScope()
    // One panel at a time above the input, so the chat keeps its room.
    var openPanel by remember { mutableStateOf<InputPanel?>(null) }
    val menuOpen = openPanel == InputPanel.Menu
    val menuAnchor = remember { MenuAnchor() }
    var menuOrigin by remember { mutableStateOf(Offset.Unspecified) }
    // Not state: counts the menu's openings, so a list still loading for an earlier one is dropped.
    val menuOpenings = remember { intArrayOf(0) }
    val recentOpen = openPanel == InputPanel.RecentlySent
    val savedOpen = openPanel == InputPanel.Saved
    val modesOpen = openPanel == InputPanel.ChatModes
    val scheduledOpen = openPanel == InputPanel.Scheduled
    var recent by remember { mutableStateOf(emptyList<String>()) }
    val openRecent = {
        // Loaded before opening, so the panel unfolds at its final height; unless the menu was
        // closed meanwhile.
        val opening = menuOpenings[0]
        scope.launch {
            val loaded = recentlySent()
            if (openPanel == InputPanel.Menu && menuOpenings[0] == opening) {
                recent = loaded
                openPanel = InputPanel.RecentlySent
            }
        }
        Unit
    }
    // Typing changes or takes away the menu, and what the panels show belongs to the channel the
    // input sends to.
    LaunchedEffect(typed) { openPanel = null }
    LaunchedEffect(offersMenu, menuUsable) {
        if (openPanel != null && (!offersMenu || !menuUsable)) openPanel = null
    }
    LaunchedEffect(enabled) {
        if (!enabled && (recentOpen || savedOpen || modesOpen)) openPanel = null
    }
    LaunchedEffect(sendChannel) { openPanel = null }
    val offersModes = chatModes != null
    LaunchedEffect(offersModes) {
        if (modesOpen && !offersModes) openPanel = null
    }
    LaunchedEffect(waiting.isEmpty()) {
        if (scheduledOpen && waiting.isEmpty()) openPanel = null
    }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = openPanel != null,
        onBackCompleted = { openPanel = null },
    )
    // Not on the dots, which toggle on their own.
    val tapWatch = LocalTapWatch.current
    if (menuOpen && tapWatch != null) {
        DisposableEffect(tapWatch) {
            val closeUnlessOnMenu = { inWindow: Offset ->
                val input = menuAnchor.input?.takeIf { it.isAttached }
                if (input == null || !menuAnchor.onMenuOrDots(input.windowToLocal(inWindow))) openPanel = null
            }
            tapWatch.onDown = closeUnlessOnMenu
            onDispose { if (tapWatch.onDown === closeUnlessOnMenu) tapWatch.onDown = null }
        }
    }
    // Tucked until the command leaves the draft: sending or replacing it shows the next command's
    // hint again, while moving the cursor into its name and back does not. Its hint may still show a
    // moment longer, until the suggestions catch up, and stays tucked meanwhile.
    val hintStillWanted = tuckedHint == null ||
        value.text.lowercase().startsWith("$tuckedHint ") || argumentHint?.command?.lowercase() == tuckedHint
    SideEffect { if (!hintStillWanted) onTuckedHint(null, draftShown) }
    val hintTucked = argumentHint != null && argumentHint.command.lowercase() == tuckedHint
    // The hint showing: the field's swipes move it and its edge takes room. One on its way out, while
    // another comes, has no say, so it can neither tuck the new one nor take its room.
    var activeHint by remember { mutableStateOf<HintPull?>(null) }
    // Not state: how much of the hint takes room, in px, written while the hint is measured, which
    // happens before the overlay around it reads it.
    val hintKept = remember { intArrayOf(0) }
    val keepForHint = { pull: HintPull, px: Int -> if (activeHint == null || activeHint === pull) hintKept[0] = px }
    val motion = MaterialTheme.motionScheme
    val hintSpec = motion.defaultSpatialSpec<Float>()
    val tuckHint = { pull: HintPull, down: Boolean ->
        if (activeHint === pull) onTuckedHint(if (down) pull.command else null, pull.draft)
    }
    // Not state: the hint a swipe on the field started on, which stays its hint even if another
    // replaces it meanwhile.
    val fieldDragged = remember { arrayOfNulls<HintPull>(1) }
    val fieldDrag = rememberDraggableState { delta -> fieldDragged[0]?.drag?.dispatchRawDelta(delta) }
    val currentHintSpec by rememberUpdatedState(hintSpec)
    val currentTuckHint by rememberUpdatedState(tuckHint)
    val fieldHandsOver = remember {
        object : NestedScrollConnection {
            // The hint this gesture moved, so letting go settles that one, either way.
            var moved: HintPull? = null

            // A hint the draft's scroll has started to move takes the way back first.
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val pull = moved
                if (pull == null || source != NestedScrollSource.UserInput || pull.down <= 0f || pull.down >= 1f) return Offset.Zero
                return Offset(0f, pull.moveBy(available.y))
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y == 0f) return Offset.Zero
                val pull = moved ?: activeHint ?: return Offset.Zero
                if (!pull.canMove(available.y)) return Offset.Zero
                // Taking over a hint still sliding stops the slide, so it follows the finger alone.
                if (moved == null) scope.launch { pull.stop() }
                moved = pull
                return Offset(0f, pull.moveBy(available.y))
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                val pull = moved ?: return Velocity.Zero
                moved = null
                // At an end the hint stays there, and the field's text takes the fling.
                if (pull.down <= 0f || pull.down >= 1f) {
                    currentTuckHint(pull, pull.down >= 1f)
                    return Velocity.Zero
                }
                pull.letGo(available.y, currentHintSpec) { currentTuckHint(pull, it) }
                return available
            }
        }
    }
    // Joined to the field it grows out of it, unless a reply or a planned time sits between.
    val hintJoined = replyTo == null && plannedTime == null && waiting.none { it.failed }
    // Not state: only read while measuring, where the reply is measured before the column around it.
    val replyHeight = remember { intArrayOf(0) }
    val covered = if (onCoveredHeight == null) Modifier else Modifier.onSizeChanged { onCoveredHeight(it.height - replyHeight[0]) }
    // No bar of its own: the input sits on the chat background.
    // Around the whole input, so the field can lie over a chip growing into the hint, whose lower
    // edge runs on behind it.
    SharedTransitionLayout(modifier.then(covered).onGloballyPositioned { menuAnchor.input = it }) {
        Column {
            GrowingFromDots(menuOpen, menuOrigin, menuOverChat) {
                // Its entries still take taps while it shrinks away, so each checks it is still open.
                InputMenu(
                    onPickPicture = onPickPicture?.let { pick ->
                        { if (openPanel == InputPanel.Menu) { openPanel = null; pick() } }
                    }.takeIf { !typed && enabled },
                    onTakePhoto = onTakePhoto?.let { take ->
                        { if (openPanel == InputPanel.Menu) { openPanel = null; take() } }
                    }.takeIf { !typed && enabled },
                    onRecentlySent = { if (openPanel == InputPanel.Menu) openRecent() }.takeIf { !typed && enabled },
                    onSaved = { if (openPanel == InputPanel.Menu) openPanel = InputPanel.Saved }.takeIf { saved != null && !typed && enabled },
                    onChatModes = { if (openPanel == InputPanel.Menu) openPanel = InputPanel.ChatModes }.takeIf { offersModes && !typed && enabled },
                    onSendLater = { if (openPanel == InputPanel.Menu) { openPanel = null; chooseTime() } }.takeIf { sendLater != null && enabled },
                    scheduled = waiting.size,
                    onScheduled = { if (openPanel == InputPanel.Menu) openPanel = InputPanel.Scheduled },
                    modifier = Modifier.onGloballyPositioned { menuAnchor.menu = it },
                )
            }
            if (suggestionsOverChat) {
                // Taken along into what is shown, so a hint on its way out stays tucked and keeps the
                // draft it belongs to.
                val above = CommandOverlay(argumentHint, suggestions, hintTucked, draftShown)
                    .takeIf { argumentHint != null || suggestions.isNotEmpty() }
                RisingFromInput(above, Modifier.takingNoHeightBut { hintKept[0] }) { overlay ->
                    // Going from typing a command's name to its arguments, its chip grows into the
                    // hint, and shrinks back when the space is taken away again.
                    AnimatedContent(
                        targetState = overlay,
                        contentKey = { (hint) -> hint?.command?.lowercase() },
                        contentAlignment = Alignment.BottomCenter,
                        transitionSpec = {
                            fadeIn(motion.defaultEffectsSpec()) togetherWith fadeOut(motion.fastEffectsSpec()) using
                                SizeTransform(clip = false) { _, _ -> spring(MORPH_BOUNCE, MORPH_STIFFNESS) }
                        },
                        label = "command-hint",
                    ) { (hint, shown, tucked, draft) ->
                        // The one coming lies whole in the outline as it changes: fading the two into
                        // each other let the chat show through. The one going is gone once the other
                        // shows, so none of it peeks out below.
                        val coming = transition.targetState == EnterExitState.Visible
                        // On the same spring as the outline, so the corners turn from the one's into
                        // the other's along the way instead of jumping at the end; both sides cut alike.
                        val present = transition.animateFloat({ spring(MORPH_BOUNCE, MORPH_STIFFNESS) }, label = "morph") {
                            if (it == EnterExitState.Visible) 1f else 0f
                        }
                        val intoHint = remember(present) { MorphClip { lerp(CHIP_CORNER, HINT_CORNER, present.value) } }
                        val intoChip = remember(present) { MorphClip { lerp(HINT_CORNER, CHIP_CORNER, present.value) } }
                        val morph = @Composable { command: String, resizeMode: SharedTransitionScope.ResizeMode, enter: EnterTransition, exit: ExitTransition, clip: MorphClip ->
                            Modifier.sharedBounds(
                                rememberSharedContentState("command:" + command.lowercase()),
                                animatedVisibilityScope = this,
                                enter = enter,
                                exit = exit,
                                boundsTransform = { _, _ -> spring(MORPH_BOUNCE, MORPH_STIFFNESS) },
                                resizeMode = resizeMode,
                                clipInOverlayDuringTransition = clip,
                                zIndexInOverlay = if (coming) 1f else 0f,
                            )
                        }
                        // Laid out once at its own size and cut to the outline: laid out again every
                        // frame, its text would rewrap as the chip grows into it.
                        val hintResize = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.None, Alignment.TopStart)
                        // Its first frame comes before the outline starts at the chip, and would flash
                        // the whole hint; the chip below still shows then.
                        val hintEnter = fadeIn(snap(delayMillis = HINT_SHOWS_AFTER_MS))
                        val chipExit = fadeOut(snap(delayMillis = HINT_SHOWS_AFTER_MS * 2))
                        // The hint right on the input, so it can be pulled down behind it.
                        Column {
                            if (shown.isNotEmpty()) {
                                SuggestionRow(
                                    shown,
                                    imageLoader,
                                    onSuggestion,
                                    bottomGap = 4.dp,
                                    // Its own corners too, which would show over the morph's outline.
                                    chipCorner = { s -> if (s.typedCommand != null) intoChip.corner() else CHIP_CORNER },
                                ) { s ->
                                    // Filling the outline, so the hint below is hidden as it shrinks
                                    // into the chip; its text is narrower than the hint and stays put.
                                    s.typedCommand?.let { morph(it, SharedTransitionScope.ResizeMode.RemeasureToBounds, EnterTransition.None, chipExit, intoChip) }
                                        ?: Modifier
                                }
                            }
                            if (hint != null) {
                                // Anew with each draft, so one still settling from a swipe before a
                                // page change cannot tuck the same command in the next page's draft,
                                // and one on its way out speaks only for the draft it came from.
                                val pull = remember(draft) { HintPull(hint.command.lowercase(), draft) }
                                DisposableEffect(pull, coming) {
                                    if (coming) activeHint = pull
                                    onDispose { if (activeHint === pull) activeHint = null }
                                }
                                val onTuck = { down: Boolean -> tuckHint(pull, down) }
                                PullsDownBehindInput(pull, tucked, onTuck, hintJoined, onKept = { keepForHint(pull, it) }) {
                                    ArgumentHintBar(hint, tucked = tucked, onTuck = onTuck, joined = hintJoined, surface = if (tucked) Modifier else morph(hint.command, hintResize, hintEnter, fadeOut(snap()), intoHint))
                                }
                            }
                        }
                    }
                }
            } else {
                argumentHint?.let { ArgumentHintBar(it, Modifier.padding(top = 4.dp)) }
                // The field keeps its own gap above, as wide as the one below it.
                if (suggestions.isNotEmpty()) SuggestionRow(suggestions, imageLoader, onSuggestion, bottomGap = 0.dp)
            }
            AnimatedVisibility(recentOpen) {
                RecentlySentPanel(recent, onPick = { openPanel = null; onReuseSent(it) }, onClose = { openPanel = null })
            }
            AnimatedVisibility(savedOpen) {
                saved?.let {
                    SavedPanel(
                        it,
                        onPick = { text -> openPanel = null; onReuseSent(text) },
                        onEdit = { openPanel = null; it.onEdit() },
                        onClose = { openPanel = null },
                    )
                }
            }
            AnimatedVisibility(modesOpen) {
                ChatModesPanel(chatModes ?: RoomState(), onChatModes, onClose = { openPanel = null })
            }
            AnimatedVisibility(scheduledOpen) {
                ScheduledPanel(
                    waiting,
                    canTakeBack = value.text.isBlank(),
                    onTakeBack = { sendLater?.onTakeBack(it) },
                    onDrop = { sendLater?.onDrop(it) },
                    onClose = { openPanel = null },
                )
            }
            val failed = waiting.filter { it.failed }
            if (failed.isNotEmpty()) {
                // Two and a half strips at most: the cut one shows there are more to scroll to.
                Column(Modifier.heightIn(max = 120.dp).verticalScroll(rememberScrollState())) {
                    failed.forEach { message ->
                        ScheduledBar(
                            message,
                            canTakeBack = value.text.isBlank(),
                            onTakeBack = { sendLater?.onTakeBack(message) },
                            onDrop = { sendLater?.onDrop(message) },
                        )
                    }
                }
            }
            // Always there, so the reply's height goes back to zero once it has slid away.
            Box(Modifier.onSizeChanged { replyHeight[0] = it.height }) {
                Column {
                    RisingFromInput(plannedTime) { time ->
                        PlannedTimeBar(time, onChange = chooseTime, onStop = { sendLater?.onPlanTime(null) })
                    }
                    RisingFromInput(replyTo) { item ->
                        ReplyCard(item, replyPictureUrl, imageLoader, onCancelReply)
                    }
                }
            }
            val leadingButtons = @Composable {
                if (choosing) {
                    SendChannelPicker(sendChannels, sendChannel, channelInfo, imageLoader, enabled, onSendChannel)
                }
                if (emotesOpen) {
                    IconButton(onClick = { focus.requestFocus(); keyboard?.show() }, shapes = IconButtonDefaults.shapes()) {
                        Icon(painterResource(R.drawable.ic_keyboard), contentDescription = stringResource(R.string.input_keyboard))
                    }
                } else {
                    IconButton(
                        onClick = {
                            if (emotePicker != null) {
                                keyboard?.hide()
                                emotesOpen = true
                            }
                        },
                        shapes = IconButtonDefaults.shapes(),
                        enabled = enabled,
                    ) {
                        Icon(Icons.Default.Face, contentDescription = stringResource(R.string.emotes))
                    }
                }
            }
            val placeholder = @Composable {
                Text(
                    when {
                        !enabled -> stringResource(R.string.input_hint_disabled)
                        timeoutLeft > 0 -> stringResource(R.string.input_hint_timed_out, timeLeft(timeoutLeft))
                        penalty == Penalty.Banned -> stringResource(R.string.input_hint_banned)
                        restriction != null -> stringResource(restriction.hint)
                        choosing -> stringResource(R.string.input_hint_in, channelInfo[sendChannel]?.displayName ?: sendChannel)
                        else -> stringResource(R.string.input_hint)
                    },
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val toggleMenu = {
                if (openPanel == null) {
                    menuOpenings[0]++
                    menuOrigin = menuAnchor.dotsCenter()
                }
                openPanel = if (openPanel == null) InputPanel.Menu else null
            }
            val showsTimeout = timeoutLeft > 0 && value.text.isNotEmpty()
            val showsCounter = length >= SendLimits.COUNTER_FROM
            val trailing: (@Composable () -> Unit)? = if (!offersMenu && !showsTimeout && !showsCounter) null else {
                {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (showsTimeout) {
                            // The placeholder is gone once something is typed; the timeout stays in sight here.
                            Text(
                                timeLeft(timeoutLeft),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(end = if (offersMenu) 0.dp else 12.dp),
                            )
                        } else if (showsCounter) {
                            val left = SendLimits.MAX_LENGTH - length
                            val said = if (tooLong) pluralStringResource(R.plurals.characters_too_many, -left, -left)
                            else pluralStringResource(R.plurals.characters_left, left, left)
                            Text(
                                "$left",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (tooLong) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.semantics { contentDescription = said },
                            )
                        }
                        if (offersMenu) {
                            MenuDots(openPanel != null, menuUsable, toggleMenu, Modifier.onGloballyPositioned { menuAnchor.dots = it })
                        }
                    }
                }
            }
            val keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Send)
            val sendable = if (planning) canPlan else canSend
            val keyboardActions = KeyboardActions(onSend = { if (sendable) send() })
            InputField(
                value = value,
                onValueChange = onValueChange,
                enabled = enabled,
                keyboardOptions = keyboardOptions,
                keyboardActions = keyboardActions,
                placeholder = placeholder,
                leadingButtons = leadingButtons,
                trailing = trailing,
                sendButton = { SendButton(sendable, if (planning) 0 else waitLeft, planning, send) },
                stripe = stripe,
                outlined = planning,
                modifier = Modifier
                    .padding(horizontal = 8.dp, vertical = FIELD_GAP)
                    // The hint's edge is too thin to grab well: a swipe on the field moves the hint
                    // too. Taps still go to the field, and a draft long enough to scroll hands over
                    // what it does not scroll itself.
                    .nestedScroll(fieldHandsOver)
                    .draggable(
                        fieldDrag,
                        Orientation.Vertical,
                        enabled = suggestionsOverChat && argumentHint != null,
                        onDragStarted = { fieldDragged[0] = activeHint?.also { it.stop() } },
                        onDragStopped = { velocity ->
                            val pull = fieldDragged[0]
                            fieldDragged[0] = null
                            pull?.letGo(velocity, hintSpec) { tuckHint(pull, it) }
                        },
                    )
                    .focusRequester(focus)
                    .renderInSharedTransitionScopeOverlay(zIndexInOverlay = 2f),
            )
            if (emotePicker != null) EmotePanel(emotesOpen, onClose = { emotesOpen = false }, content = emotePicker)
        }
    }
}

/**
 * How high the keyboard stood above the navigation bar the last time it was up, in px, upright and
 * on its side; 0 until then. Shared, since every input sits on the same keyboard, and kept across
 * starts by [me.lesh.chatter.AppContainer].
 */
object KeyboardHeight {
    var upright by mutableIntStateOf(0)
        private set
    var sideways by mutableIntStateOf(0)
        private set

    /** Takes the heights saved last time, unless the keyboard was up since the start. */
    fun restore(saved: Pair<Int, Int>) {
        if (upright == 0) upright = saved.first
        if (sideways == 0) sideways = saved.second
    }

    fun of(sideways: Boolean): Int = if (sideways) this.sideways else upright

    fun record(sideways: Boolean, px: Int) {
        if (sideways) this.sideways = px else upright = px
    }
}

/**
 * The share of the window the emote panel takes until the keyboard has been up once: about what a
 * keyboard takes upright, and on its side.
 */
private const val PANEL_SHARE_UPRIGHT = 0.35f
private const val PANEL_SHARE_SIDEWAYS = 0.5f

/**
 * The emote picker where the keyboard was. It takes exactly the room the keyboard gives up, so the
 * input above stays put: it grows while the keyboard slides down and shrinks under it when the
 * keyboard comes back (its button, or a tap in the input), and then calls [onClose]. Opened
 * without a keyboard it slides up on its own.
 *
 * Pulled down by its handle, its tabs, or a list already at its top, it follows the finger with
 * the input and closes once pulled far or flung, as the keyboard would go; a short pull springs
 * back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmotePanel(
    open: Boolean,
    onClose: () -> Unit,
    content: @Composable (modifier: Modifier, settled: () -> Boolean) -> Unit,
) {
    val ime = WindowInsets.ime
    val imeTarget = WindowInsets.imeAnimationTarget
    val navigationBar = WindowInsets.navigationBars
    val density = LocalDensity.current
    val window = LocalWindowInfo.current
    fun sideways() = window.containerSize.run { width > height }
    // What the keyboard lifts the input by: the screen edge padding already covers the bar.
    fun lift(insets: WindowInsets) = (insets.getBottom(density) - navigationBar.getBottom(density)).coerceAtLeast(0)
    fun fullHeight() = KeyboardHeight.of(sideways()).takeIf { it > 0 }
        ?: (window.containerSize.height * if (sideways()) PANEL_SHARE_SIDEWAYS else PANEL_SHARE_UPRIGHT).roundToInt()
    LaunchedEffect(Unit) {
        snapshotFlow { lift(imeTarget) }.collect { if (it > 0) KeyboardHeight.record(sideways(), it) }
    }
    val reveal = remember { Animatable(0f) }
    var shown by remember { mutableStateOf(false) }
    // How far the panel is pulled down, in px.
    var pulled by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(open) {
        if (open) {
            pulled = 0f
            shown = true
            launch { if (lift(ime) > 0) reveal.snapTo(1f) else reveal.animateTo(1f) }
            // The keyboard is on its way down now; it counts as back once it heads up again
            // and has arrived.
            snapshotFlow { lift(imeTarget) }.dropWhile { it > 0 }.first { it > 0 }
            snapshotFlow { lift(imeTarget).let { target -> target > 0 && lift(ime) >= target } }.first { it }
            onClose()
        } else {
            // Pulled down it has already slid away.
            if (lift(ime) == 0 && pulled == 0f) reveal.animateTo(0f) else reveal.snapTo(0f)
            shown = false
        }
    }
    val settled = remember {
        derivedStateOf { !reveal.isRunning && reveal.value == 1f && lift(ime) == 0 }
    }
    if (!shown) return

    val closeAfter = with(density) { 64.dp.toPx() }
    val closeFaster = with(density) { 800.dp.toPx() }
    val drag = rememberDraggableState { delta -> pulled = (pulled + delta).coerceIn(0f, fullHeight().toFloat()) }
    // Through the drag state, so touching it again stops the slide at once.
    suspend fun letGo(velocity: Float) = drag.drag {
        val closing = pulled > closeAfter || velocity > closeFaster
        var last = pulled
        animate(pulled, if (closing) fullHeight().toFloat() else 0f, initialVelocity = velocity) { value, _ ->
            dragBy(value - last)
            last = value
        }
        if (closing) onClose()
    }
    // The emote lists hand over a pull past their top, and take a push back up only once the
    // panel is all the way up again. A list's fling stops at its top and leaves the panel be.
    val pullFromList = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y >= 0f || pulled == 0f) return Offset.Zero
                val before = pulled
                drag.dispatchRawDelta(available.y)
                return Offset(0f, pulled - before)
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
                drag.dispatchRawDelta(available.y)
                return Offset(0f, available.y)
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (pulled == 0f) return Velocity.Zero
                letGo(available.y)
                return available
            }
        }
    }
    val color = MaterialTheme.colorScheme.surfaceContainerLow
    Box(
        Modifier
            .fillMaxWidth()
            // The color runs on behind the navigation bar, as the keyboard's does.
            .drawBehind {
                if (size.height > 0) drawRect(color, size = Size(size.width, size.height + navigationBar.getBottom(this)))
            }
            .clipToBounds()
            // Insets read while measuring, so the keyboard's slide moves the panel without
            // composing the picker again every frame.
            .layout { measurable, constraints ->
                val full = fullHeight()
                val height = ((full - lift(ime) - pulled).coerceAtLeast(0f) * reveal.value).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(constraints.maxWidth, full))
                layout(constraints.maxWidth, height) { placeable.place(0, 0) }
            }
            .nestedScroll(pullFromList)
            .draggable(drag, Orientation.Vertical, onDragStopped = { letGo(it) }),
    ) {
        Column(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .padding(top = 8.dp)
                    .size(width = 32.dp, height = 4.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                    .align(Alignment.CenterHorizontally),
            )
            content(Modifier.fillMaxWidth().weight(1f), settled::value)
        }
    }
}

/**
 * The input as one rounded field with every button inside it, one touch target high. Built on
 * [BasicTextField], since Material's text field is never lower than 56dp.
 */
@Composable
private fun InputField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    enabled: Boolean,
    keyboardOptions: KeyboardOptions,
    keyboardActions: KeyboardActions,
    placeholder: @Composable () -> Unit,
    leadingButtons: @Composable () -> Unit,
    trailing: (@Composable () -> Unit)?,
    sendButton: @Composable () -> Unit,
    stripe: Boolean,
    outlined: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val fieldColor = if (enabled) colors.surfaceContainerHighest else colors.surfaceContainerHigh
    val textColor = if (enabled) colors.onSurface else colors.onSurface.copy(alpha = 0.38f)
    val placeholderColor = if (enabled) colors.onSurfaceVariant else colors.onSurfaceVariant.copy(alpha = 0.38f)
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = textColor),
        cursorBrush = SolidColor(colors.primary),
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        maxLines = 4,
        modifier = modifier.fillMaxWidth(),
        decorationBox = { innerTextField ->
            // At the bottom, so the buttons stay by the thumb while a long message grows upwards.
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier
                    .clip(RoundedCornerShape(FIELD_CORNER))
                    .background(fieldColor)
                    .buildStripe(stripe, fieldColor)
                    .then(if (outlined) Modifier.border(2.dp, colors.primary, RoundedCornerShape(FIELD_CORNER)) else Modifier)
                    .padding(horizontal = 4.dp),
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy((-8).dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) { leadingButtons() }
                // 12dp above and below a 24sp line: one line is as high as the buttons.
                Box(Modifier.weight(1f).padding(start = 4.dp, top = 12.dp, bottom = 12.dp)) {
                    if (value.text.isEmpty()) {
                        CompositionLocalProvider(LocalContentColor provides placeholderColor) {
                            ProvideTextStyle(MaterialTheme.typography.bodyLarge) { placeholder() }
                        }
                    }
                    innerTextField()
                }
                if (trailing != null) {
                    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) { trailing() }
                }
                sendButton()
            }
        },
    )
}

/**
 * Filled once there is something to send, and squarer while pressed (Expressive). While [planning]
 * it shows the clock of sending later.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SendButton(canSend: Boolean, waitLeft: Int, planning: Boolean, onSend: () -> Unit, modifier: Modifier = Modifier) {
    FilledIconButton(
        onClick = onSend,
        shapes = IconButtonDefaults.shapes(),
        enabled = canSend,
        // Spelled out: the defaults drew the arrow too faint to make out on the filled
        // button, and the empty one should look like the plain button it replaces.
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = Color.Transparent,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = modifier,
    ) {
        if (waitLeft > 0) {
            val wait = pluralStringResource(R.plurals.send_wait, waitLeft, waitLeft)
            Text(
                "$waitLeft",
                style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.semantics { contentDescription = wait },
            )
        } else if (planning) {
            Icon(painterResource(R.drawable.ic_schedule_send), contentDescription = stringResource(R.string.send_later))
        } else {
            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
        }
    }
}

private enum class InputPanel { Menu, RecentlySent, Saved, ChatModes, Scheduled }

/** What the input's Saved panel offers, newest first; [onEdit] opens where they are kept. */
class SavedTexts(val snippets: List<Snippet>, val messages: List<SavedMessage>, val onEdit: () -> Unit)

/** Opens the [InputMenu], and closes it or the panel picked from it. */
@Composable
private fun MenuDots(open: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    PanelToggle(open, enabled, onClick, modifier) {
        Icon(Icons.Default.MoreVert, contentDescription = stringResource(if (open) R.string.input_menu_close else R.string.input_menu))
    }
}

/** Where the dots sit across the input, so the menu can grow out of them. Read on a tap, not state. */
private class MenuAnchor {
    var input: LayoutCoordinates? = null
    var dots: LayoutCoordinates? = null
    var menu: LayoutCoordinates? = null

    /**
     * Whether [position], from the input's top left corner, lies on the dots or on the menu, as far
     * as it has grown: while growing it still lies partly over the input.
     */
    fun onMenuOrDots(position: Offset): Boolean {
        val input = input?.takeIf { it.isAttached } ?: return false
        return listOfNotNull(dots, menu).any { it.isAttached && input.localBoundingBoxOf(it).contains(position) }
    }

    /** The dots' middle from the input's top left corner, in px; unspecified while either is not laid out. */
    fun dotsCenter(): Offset {
        val input = input?.takeIf { it.isAttached } ?: return Offset.Unspecified
        val dots = dots?.takeIf { it.isAttached } ?: return Offset.Unspecified
        return input.localPositionOf(dots, Offset(dots.size.width / 2f, dots.size.height / 2f))
    }
}

/**
 * The menu growing out of the dots and back into them. [dots] is their middle from the input's top
 * left corner, below which the menu ends, so a reply or planned messages between the two are
 * allowed for. Over the chat it takes no room; otherwise it also unfolds, so what is above moves
 * along.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun GrowingFromDots(visible: Boolean, dots: Offset, overChat: Boolean, content: @Composable () -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(
        visible = visible,
        // On top of the reply and the field below it, where it starts out from the dots.
        modifier = Modifier.zIndex(1f).then(if (overChat) Modifier.takingNoHeight() else Modifier),
        enter = fadeIn(motion.defaultEffectsSpec()) +
            if (overChat) EnterTransition.None else expandVertically(motion.defaultSpatialSpec(), clip = false),
        exit = fadeOut(motion.fastEffectsSpec()) +
            if (overChat) ExitTransition.None else shrinkVertically(motion.fastSpatialSpec(), clip = false),
    ) {
        val scale by transition.animateFloat(
            transitionSpec = { if (targetState == EnterExitState.Visible) motion.defaultSpatialSpec() else motion.fastSpatialSpec() },
        ) { if (it == EnterExitState.Visible) 1f else 0f }
        // Scaled here rather than with scaleIn, whose pivot is a share of a size not known before
        // the menu is laid out, while the dots lie a set distance below it.
        Box(
            Modifier.graphicsLayer {
                scaleX = scale
                scaleY = scale
                transformOrigin = if (dots.isUnspecified || size.width == 0f || size.height == 0f) TransformOrigin(1f, 1f)
                else TransformOrigin(dots.x / size.width, 1f + dots.y / size.height)
            },
        ) { content() }
    }
}

/**
 * What the input does besides typing, as round buttons; left out when not given. The planned
 * messages are only there while there are any, [scheduled] of them. What does not fit in one row,
 * at least [MENU_ENTRY_MIN_WIDTH] an entry, goes on in the next, and the rows share the entries
 * evenly across the panel's width (see [menuRows]): six on a phone are three and three, not five
 * and a lone one.
 */
@Composable
private fun InputMenu(
    onPickPicture: (() -> Unit)?,
    onTakePhoto: (() -> Unit)?,
    onRecentlySent: (() -> Unit)?,
    onSaved: (() -> Unit)?,
    onChatModes: (() -> Unit)?,
    onSendLater: (() -> Unit)?,
    scheduled: Int,
    onScheduled: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val entries = listOfNotNull(
        onPickPicture?.let { MenuItem(R.drawable.ic_image, stringResource(R.string.input_pick_picture), it) },
        onTakePhoto?.let { MenuItem(R.drawable.ic_photo_camera, stringResource(R.string.input_camera), it) },
        onRecentlySent?.let { MenuItem(R.drawable.ic_history, stringResource(R.string.recently_sent), it) },
        onSaved?.let { MenuItem(R.drawable.ic_bookmark_border, stringResource(R.string.saved_title), it) },
        onSendLater?.let { MenuItem(R.drawable.ic_schedule_send, stringResource(R.string.send_later), it) },
        MenuItem(R.drawable.ic_schedule, stringResource(R.string.scheduled_menu, scheduled), onScheduled).takeIf { scheduled > 0 },
        onChatModes?.let { MenuItem(R.drawable.ic_shield, stringResource(R.string.chat_modes), it) },
    )
    InputPanelSurface(title = null, onClose = null, modifier) {
        BoxWithConstraints(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            val fit = (maxWidth / MENU_ENTRY_MIN_WIDTH).toInt().coerceAtLeast(1)
            val rows = menuRows(entries, fit)
            val perRow = rows.maxOfOrNull { it.size } ?: 1
            Column {
                rows.forEach { row ->
                    Row {
                        row.forEach { MenuEntry(it.icon, it.label, it.onClick, Modifier.weight(1f)) }
                        // Keeps a shorter last row in the columns above it.
                        repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

private class MenuItem(val icon: Int, val label: String, val onClick: () -> Unit)

/**
 * [entries] in as few rows of at most [fit] as they need, the longer rows first and at most one
 * longer than the others: seven in rows of three are 3, 2 and 2.
 */
internal fun <T> menuRows(entries: List<T>, fit: Int): List<List<T>> {
    if (entries.isEmpty()) return emptyList()
    val rows = (entries.size + fit - 1) / fit
    val shorter = entries.size / rows
    val longer = entries.size % rows
    val result = ArrayList<List<T>>(rows)
    var start = 0
    repeat(rows) { i ->
        val size = if (i < longer) shorter + 1 else shorter
        result += entries.subList(start, start + size)
        start += size
    }
    return result
}

/** Room for "Gespeichert" at the usual font size, and four columns on a 360dp phone. */
private val MENU_ENTRY_MIN_WIDTH = 80.dp

/** One of the menu's round buttons. */
@Composable
private fun MenuEntry(icon: Int, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(vertical = 8.dp),
    ) {
        Box(
            Modifier
                .size(52.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(icon), contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
        }
        Text(
            label,
            // At a large font size "Gespeichert" or "Moderation" outgrow the entry; hyphenated
            // they break where a reader expects.
            style = MaterialTheme.typography.labelMedium.copy(hyphens = Hyphens.Auto, lineBreak = LineBreak.Paragraph),
            textAlign = TextAlign.Center,
            maxLines = 2,
            modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
        )
    }
}

/** Opens and closes a panel above the input; drawn in the accent color while it is open. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PanelToggle(
    open: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        shapes = IconButtonDefaults.shapes(),
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = if (open) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        ),
        modifier = modifier,
        content = icon,
    )
}

/**
 * Slow mode, followers-only and the switches Twitch gives a mod, each one tap away. A wait set by
 * command that Twitch's own list lacks still shows, selected, among the others.
 */
@Composable
private fun ChatModesPanel(modes: RoomState, onChange: (RoomState) -> Unit, onClose: () -> Unit) {
    InputPanelSurface(R.string.chat_modes, onClose) {
        ModeTitle(R.string.chat_modes_slow)
        ChoiceRow(
            choices = (listOf(0) + ChatModes.SLOW_SECONDS + modes.slow).distinct().sorted(),
            selected = modes.slow,
            label = { if (it == 0) stringResource(R.string.chat_modes_off) else "${it}s" },
            onSelect = { onChange(modes.copy(slow = it)) },
        )
        ModeTitle(R.string.chat_modes_followers)
        ChoiceRow(
            choices = (listOf(-1) + ChatModes.FOLLOW_MINUTES + modes.followersOnly).distinct().sorted(),
            selected = modes.followersOnly,
            label = {
                when (it) {
                    -1 -> stringResource(R.string.chat_modes_off)
                    0 -> stringResource(R.string.chat_modes_any_follower)
                    else -> formatMinutes(it)
                }
            },
            onSelect = { onChange(modes.copy(followersOnly = it)) },
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp)
                .padding(top = 4.dp, bottom = 4.dp),
        ) {
            ModeChip(R.string.chat_modes_subs, modes.subsOnly) { onChange(modes.copy(subsOnly = it)) }
            ModeChip(R.string.mode_emotes, modes.emoteOnly) { onChange(modes.copy(emoteOnly = it)) }
            ModeChip(R.string.chat_modes_unique, modes.uniqueChat) { onChange(modes.copy(uniqueChat = it)) }
        }
    }
}

/**
 * A panel above the input with, if given, a [title]. With [onClose] it has a handle: dragged down
 * it follows the finger and closes once pulled far or flung; a short pull springs back.
 */
@Composable
private fun InputPanelSurface(
    title: Int?,
    onClose: (() -> Unit)?,
    // After the margin, so it sees the panel as far as it takes touches.
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    var pulled by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val closeAfter = with(density) { 64.dp.toPx() }
    val closeFaster = with(density) { 800.dp.toPx() }
    // Without onClose the drag is still taken, only to go nowhere: in the conversation's sheet it
    // would pull the whole sheet down.
    val drag = rememberDraggableState { delta -> if (onClose != null) pulled = (pulled + delta).coerceAtLeast(0f) }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp)
            .then(modifier)
            // Pulled down it sinks into its own edge instead of sliding under the input.
            .clipToBounds()
            // Before the layer, so the drag is measured where the finger is and not where the panel went.
            .draggable(
                state = drag,
                orientation = Orientation.Vertical,
                onDragStopped = { velocity ->
                    if (pulled > closeAfter || velocity > closeFaster) onClose?.invoke()
                    // Through the drag state, so touching it again stops the spring at once.
                    else drag.drag {
                        var last = pulled
                        animate(pulled, 0f) { value, _ -> dragBy(value - last); last = value }
                    }
                },
            )
            .graphicsLayer {
                translationY = pulled
                alpha = 1f - (pulled / (closeAfter * 2)).coerceAtMost(0.6f)
            },
    ) {
        Column(Modifier.padding(bottom = 4.dp)) {
            if (onClose != null) {
                Box(
                    Modifier
                        .padding(top = 8.dp)
                        .size(width = 32.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f))
                        .align(Alignment.CenterHorizontally),
                )
            }
            if (title != null) {
                Text(
                    stringResource(title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            } else {
                Spacer(Modifier.height(if (onClose != null) 4.dp else 8.dp))
            }
            content()
        }
    }
}

@Composable
private fun ModeTitle(res: Int) {
    Text(
        stringResource(res),
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp),
    )
}

/** One of several values as chips side by side, which scroll when they do not fit. */
@Composable
private fun ChoiceRow(choices: List<Int>, selected: Int, label: @Composable (Int) -> String, onSelect: (Int) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(choices, key = { it }) { choice ->
            FilterChip(
                selected = choice == selected,
                onClick = { if (choice != selected) onSelect(choice) },
                label = { Text(label(choice)) },
            )
        }
    }
}

@Composable
private fun ModeChip(label: Int, on: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = on,
        onClick = { onChange(!on) },
        label = { Text(stringResource(label)) },
        leadingIcon = if (on) {
            { Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) }
        } else null,
    )
}

/** The messages planned in the channel the input sends to, to take one back or drop it. */
@Composable
private fun ScheduledPanel(
    messages: List<ScheduledMessage>,
    canTakeBack: Boolean,
    onTakeBack: (ScheduledMessage) -> Unit,
    onDrop: (ScheduledMessage) -> Unit,
    onClose: () -> Unit,
) {
    InputPanelSurface(R.string.scheduled_title, onClose) {
        // Four and a half at most: the cut one shows there are more to scroll to.
        Column(Modifier.heightIn(max = 216.dp).verticalScroll(rememberScrollState())) {
            messages.forEach { message ->
                ScheduledBar(message, canTakeBack, onTakeBack = { onTakeBack(message) }, onDrop = { onDrop(message) })
            }
        }
    }
}

/** The user's last messages, one line each, to send one of them again. */
@Composable
private fun RecentlySentPanel(texts: List<String>, onPick: (String) -> Unit, onClose: () -> Unit) {
    InputPanelSurface(R.string.recently_sent, onClose) {
        if (texts.isEmpty()) {
            Text(
                stringResource(R.string.recently_sent_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        texts.forEach { text ->
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onPick(text) }
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
    }
}

/**
 * The user's snippets, then the messages they saved, one line each, to put one into the input.
 * Four and a half lines show at most: the cut one shows there are more to scroll to.
 */
@Composable
private fun SavedPanel(saved: SavedTexts, onPick: (String) -> Unit, onEdit: () -> Unit, onClose: () -> Unit) {
    InputPanelSurface(R.string.saved_title, onClose) {
        if (saved.snippets.isEmpty() && saved.messages.isEmpty()) {
            Text(
                stringResource(R.string.saved_panel_none),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
            )
        }
        // Lazy: up to 600 lines would all be laid out on every opening.
        LazyColumn(Modifier.heightIn(max = 196.dp)) {
            items(saved.snippets, key = { "s-" + it.id }) { snippet -> PanelLine(AnnotatedString(snippet.text)) { onPick(snippet.text) } }
            items(saved.messages, key = { "m-" + it.id }) { message ->
                val line = remember(message) {
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(message.displayName) }
                        append(": ")
                        append(message.text)
                    }
                }
                PanelLine(line) { onPick(message.typed) }
            }
        }
        TextButton(onClick = onEdit, modifier = Modifier.align(Alignment.End).padding(end = 8.dp)) {
            Text(stringResource(R.string.saved_panel_edit))
        }
    }
}

@Composable
private fun PanelLine(text: AnnotatedString, onClick: () -> Unit) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    )
}

/** A combined chat's target channel as its picture, with the others a tap away. */
@Composable
private fun SendChannelPicker(
    channels: List<String>,
    selected: String,
    info: Map<String, ChannelInfo>,
    imageLoader: ImageLoader,
    enabled: Boolean,
    onSelect: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, enabled = enabled) {
            Box(Modifier.semantics { contentDescription = info[selected]?.displayName ?: selected }) {
                ChannelAvatar(info[selected], imageLoader, 28.dp)
            }
        }
        DropdownMenuPopup(
            expanded = open,
            onDismissRequest = { open = false },
            popupPositionProvider = remember { OnTopOfAnchor() },
        ) {
            DropdownMenuGroup(shapes = MenuDefaults.groupShape(0, 1)) {
                MenuDefaults.DropdownMenuGroupLabel {
                    Text(stringResource(R.string.send_in_channel), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                channels.forEachIndexed { index, login ->
                    SelectableDropdownMenuItem(
                        selected = login == selected,
                        onClick = { open = false; onSelect(login) },
                        text = { Text(info[login]?.displayName ?: login, maxLines = 1) },
                        shapes = MenuDefaults.itemShape(index, channels.size),
                        leadingIcon = { ChannelAvatar(info[login], imageLoader, 28.dp) },
                        trailingContent = { if (login == selected) Icon(Icons.Default.Check, contentDescription = null) },
                    )
                }
            }
        }
    }
}

/**
 * Places a menu right on top of its anchor. Material keeps menus 48dp from the window edges, which
 * would float the send picker's menu far above the input.
 */
private class OnTopOfAnchor : DropdownMenuPopupPositionProvider {
    override var transformOrigin by mutableStateOf(TransformOrigin(0f, 1f))
        private set

    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val ltr = layoutDirection == LayoutDirection.Ltr
        // Grows out of the tapped picture's corner.
        transformOrigin = TransformOrigin(if (ltr) 0f else 1f, 1f)
        val x = if (ltr) anchorBounds.left else anchorBounds.right - popupContentSize.width
        return IntOffset(
            x.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
            (anchorBounds.top - popupContentSize.height).coerceAtLeast(0),
        )
    }
}

/** A timeout's rest: "4:32", "1:04:32", or whole days for the long ones Twitch allows (up to 14). */
@Composable
private fun timeLeft(seconds: Long): String {
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val secs = seconds % 60
    return when {
        hours >= 24 -> ((seconds + 86_399) / 86_400).toInt().let { pluralStringResource(R.plurals.timeout_days_left, it, it) }
        hours > 0 -> "%d:%02d:%02d".format(hours, minutes, secs)
        else -> "%d:%02d".format(minutes, secs)
    }
}

/** Shown instead of the placeholder while this restriction applies. */
private val ChatRestriction.hint: Int
    get() = when (this) {
        ChatRestriction.SubsOnly -> R.string.input_hint_subs_only
        ChatRestriction.FollowersOnly -> R.string.input_hint_followers_only
        ChatRestriction.EmoteOnly -> R.string.input_hint_emote_only
    }

@Composable
private fun SuggestionRow(
    suggestions: List<Suggestion>,
    imageLoader: ImageLoader,
    onClick: (Suggestion) -> Unit,
    bottomGap: Dp,
    chipCorner: (Suggestion) -> Dp = { CHIP_CORNER },
    chip: @Composable (Suggestion) -> Modifier = { Modifier },
) {
    // New suggestions start at the front: the list would keep the chip it showed first and hide
    // the best ones, which come before it.
    val state = remember(suggestions) { LazyListState() }
    LazyRow(
        state = state,
        contentPadding = PaddingValues(start = 8.dp, end = 8.dp, top = 4.dp, bottom = bottomGap),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        items(suggestions, key = {
            when (it) {
                is Suggestion.EmoteSuggestion -> "e:" + it.emote.name
                is Suggestion.UserSuggestion -> "u:" + it.name
                is Suggestion.CommandSuggestion -> "c:" + it.command.name
                is Suggestion.BotCommandSuggestion -> "b:" + it.command.typed.lowercase()
                is Suggestion.ArgumentSuggestion -> "a:" + it.value
                is Suggestion.EmojiSuggestion -> "j:" + it.emoji.value
            }
        }) { s ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = chip(s)
                    .heightIn(min = 36.dp)
                    // Read while drawing, so corners that change along a morph do not compose again.
                    .graphicsLayer {
                        shape = RoundedCornerShape(chipCorner(s))
                        clip = true
                    }
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest)
                    .clickable { onClick(s) }
                    .padding(horizontal = 10.dp),
            ) {
                when (s) {
                    is Suggestion.EmoteSuggestion -> {
                        AsyncImage(
                            model = s.emote.url,
                            contentDescription = null,
                            imageLoader = imageLoader,
                            onSuccess = EmoteSizes.onLoaded(s.emote),
                            modifier = Modifier.size(width = (26 * EmoteSizes.aspectRatio(s.emote)).coerceAtMost(60f).dp, height = 26.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(s.emote.name, style = MaterialTheme.typography.bodyMedium)
                    }
                    is Suggestion.UserSuggestion -> Text("@" + s.name, style = MaterialTheme.typography.bodyMedium)
                    is Suggestion.CommandSuggestion -> s.command.let { command ->
                        CommandChip("/" + command.name, command.arguments.joinToString(" ") { it.shown }, stringResource(command.about))
                    }
                    is Suggestion.BotCommandSuggestion -> s.command.let { command ->
                        CommandChip(command.typed, command.arguments, command.description, stringResource(botName(command.bot)))
                    }
                    is Suggestion.ArgumentSuggestion -> Text(s.value, style = MaterialTheme.typography.bodyMedium)
                    is Suggestion.EmojiSuggestion -> {
                        Text(s.emoji.value, fontSize = 20.sp)
                        Spacer(Modifier.width(6.dp))
                        Text(":${s.shortcode}:", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

fun botName(bot: Bot): Int = when (bot) {
    Bot.Supibot -> R.string.bot_supibot
    Bot.PotatBot -> R.string.bot_potatbot
    Bot.ChronophylosBot -> R.string.bot_chronophylosbot
    Bot.Fossabot -> R.string.bot_fossabot
    Bot.Moobot -> R.string.bot_moobot
    Bot.Nightbot -> R.string.bot_nightbot
    Bot.StreamElements -> R.string.bot_streamelements
    Bot.Streamlabs -> R.string.bot_streamlabs
}

/** The command a chip offers, which grows into the hint once picked; null for anything else. */
private val Suggestion.typedCommand: String?
    get() = when (this) {
        is Suggestion.CommandSuggestion -> "/" + command.name
        is Suggestion.BotCommandSuggestion -> command.typed
        else -> null
    }

/**
 * A command with what follows it and, below, what it does or answers, cut short so the chip stays
 * small. [source] names the bot it belongs to.
 */
@Composable
private fun CommandChip(typed: String, arguments: String, description: String, source: String? = null) {
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.widthIn(max = 220.dp).padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                buildAnnotatedString {
                    append(typed)
                    if (arguments.isNotEmpty()) withStyle(SpanStyle(color = faint)) { append(" " + arguments) }
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            if (source != null) {
                Text(
                    " \u00B7 $source",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
        if (description.isNotBlank()) {
            Text(
                description,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * How a bot command is written, with the argument the cursor is in picked out, and what the
 * command does. Several ways of writing it are split by "|", three at most; a tap opens all of
 * them, one per line, with the whole description.
 *
 * With [onTuck] it has a handle on top for [PullsDownBehindInput]. While [tucked] only that edge
 * shows, and a tap on it brings the hint back. [joined] squares its lower corners, where it runs
 * on into the input: it then reaches [FIELD_GAP] and [FIELD_CORNER] further down, behind the field,
 * so a chip growing into it disappears behind the field in one move. [surface] goes on the hint
 * itself, inside the gap to the screen's edges.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ArgumentHintBar(
    hint: ArgumentHint,
    modifier: Modifier = Modifier,
    tucked: Boolean = false,
    onTuck: ((Boolean) -> Unit)? = null,
    joined: Boolean = false,
    surface: Modifier = Modifier,
) {
    val motion = MaterialTheme.motionScheme
    val faint = MaterialTheme.colorScheme.onSurfaceVariant
    val current = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
    fun AnnotatedString.Builder.appendForm(form: UsageForm) {
        append(hint.command)
        form.arguments.forEachIndexed { index, argument ->
            append(" ")
            withStyle(if (index == form.current) current else SpanStyle(color = faint)) { append(argument.shown) }
        }
    }
    // Per command, so the next keystroke keeps it open.
    var open by remember(hint.command.lowercase()) { mutableStateOf(false) }
    var cutOff by remember(hint.command.lowercase()) { mutableStateOf(false) }
    val more = cutOff || hint.forms.size > MAX_FORMS_SHOWN
    val hide = stringResource(R.string.bot_hint_hide)
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp)
            .then(surface)
            .clip(if (joined) RoundedCornerShape(topStart = HINT_CORNER, topEnd = HINT_CORNER) else RoundedCornerShape(HINT_CORNER))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            // Only with something to tap: a disabled click would mark the hint disabled, and
            // TalkBack then refuses its action to pull it down.
            .then(
                if (!tucked && !more && !open) Modifier else Modifier.clickable(
                    onClickLabel = stringResource(
                        when {
                            tucked -> R.string.bot_hint_show
                            open -> R.string.bot_hint_collapse
                            else -> R.string.bot_hint_expand
                        },
                    ),
                ) { if (tucked) onTuck?.invoke(false) else open = !open },
            )
            // Pulling it down takes a drag, which TalkBack cannot do. Merged, so the action sits on
            // what TalkBack focuses even when there is nothing to tap.
            .semantics(mergeDescendants = true) {
                if (onTuck != null && !tucked) customActions = listOf(CustomAccessibilityAction(hide) { onTuck(true); true })
            },
    ) {
        // Outside the scrolling part, so an opened hint can still be pulled down by it.
        if (onTuck != null) {
            Box(Modifier.fillMaxWidth().height(HINT_PEEK), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(width = 32.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)),
                )
            }
        }
        Column(
            Modifier
                .fillMaxWidth()
                .animateContentSize(motion.defaultSpatialSpec())
                .heightIn(max = 280.dp)
                .verticalScroll(rememberScrollState(), enabled = open)
                .padding(start = 12.dp, end = 12.dp, top = if (onTuck != null) 0.dp else 6.dp, bottom = 6.dp),
        ) {
            if (open) {
                // One line each, so every way of writing it can be read.
                hint.forms.forEach { form ->
                    Text(buildAnnotatedString { appendForm(form) }, style = MaterialTheme.typography.bodyMedium)
                }
                if (hint.forms.isEmpty()) Text(hint.command, style = MaterialTheme.typography.bodyMedium)
            } else {
                val usage = buildAnnotatedString {
                    hint.forms.take(MAX_FORMS_SHOWN).forEachIndexed { i, form ->
                        if (i > 0) withStyle(SpanStyle(color = faint)) { append("  |  ") }
                        appendForm(form)
                    }
                    if (hint.forms.isEmpty()) append(hint.command)
                    if (hint.forms.size > MAX_FORMS_SHOWN) withStyle(SpanStyle(color = faint)) { append("  |  …") }
                }
                Text(
                    usage,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (it.hasVisualOverflow) cutOff = true },
                )
            }
            if (hint.description.isNotBlank()) {
                Text(
                    hint.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = faint,
                    maxLines = if (open) Int.MAX_VALUE else 1,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { if (!open && it.hasVisualOverflow) cutOff = true },
                    modifier = Modifier.padding(top = if (open) 4.dp else 0.dp),
                )
            }
        }
        if (joined) Spacer(Modifier.height(FIELD_GAP + FIELD_CORNER))
    }
}

private const val MAX_FORMS_SHOWN = 3

/**
 * Reports no height and places the content right above where it would be, so it lies over what is
 * above instead of pushing it away. Taps still reach it, as long as nothing above clips.
 */
private fun Modifier.takingNoHeight(): Modifier = takingNoHeightBut { 0 }

/**
 * Like [takingNoHeight], except that the content's lowest [kept] px take their room. Read after
 * the content is measured, which may have just changed it.
 */
private fun Modifier.takingNoHeightBut(kept: () -> Int): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minHeight = 0))
    val height = kept().coerceIn(0, placeable.height)
    layout(placeable.width, height) { placeable.place(0, height - placeable.height) }
}

private val FIELD_GAP = 4.dp
private val FIELD_CORNER = 24.dp

/**
 * The spring a command's chip grows into its hint with: bouncier than Material's spatial one,
 * whose overshoot is too slight to see on a move this short.
 */
private const val MORPH_BOUNCE = 0.6f
private const val HINT_SHOWS_AFTER_MS = 20
private val CHIP_CORNER = 18.dp
private val HINT_CORNER = 12.dp

/**
 * Cuts a chip growing into the hint, or back, to its outline with corners of [corner], which
 * follow the move. The lower ones lie behind the field on the hint's side.
 */
private class MorphClip(val corner: () -> Dp) : SharedTransitionScope.OverlayClip {
    private val path = Path()

    override fun getClipPath(
        sharedContentState: SharedTransitionScope.SharedContentState,
        bounds: Rect,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Path {
        val radius = with(density) { corner().coerceAtLeast(0.dp).toPx() }
        path.reset()
        path.addRoundRect(RoundRect(bounds, CornerRadius(radius)))
        return path
    }
}
private const val MORPH_STIFFNESS = Spring.StiffnessLow

/** How much of a tucked command hint still shows above the input field: its handle. */
private val HINT_PEEK = 14.dp

/** What lies over the chat above the input: a bot command's hint, the suggestions, and the draft they belong to. */
private data class CommandOverlay(val hint: ArgumentHint?, val suggestions: List<Suggestion>, val tucked: Boolean, val draft: Int)

/**
 * How far the hint for [command] is pulled down behind the input, from 0, all of it showing, to 1,
 * only its edge; a share rather than px, so a hint that grows or shrinks while tucked stays tucked.
 * Each hint has its own, which drags on the hint and, while it shows, on the field move. [draft] is
 * the draft it was made for, as counted by `Composer.draftShown`.
 */
private class HintPull(val command: String, val draft: Int) {
    var down by mutableFloatStateOf(0f)

    /** The px between all out and tucked, set while the hint is measured. */
    var travel = 1f

    val drag = DraggableState { delta -> down = (down + delta / travel).coerceIn(0f, 1f) }

    // Through the drag state, so touching it again stops the slide at once.
    suspend fun slide(to: Float, spec: AnimationSpec<Float>, velocity: Float = 0f) = drag.drag {
        animate(down, to, initialVelocity = velocity, animationSpec = spec) { value, _ -> down = value }
    }

    /** Whether [delta] px would move it, rather than push it past either end. */
    fun canMove(delta: Float) = (down + delta / travel).coerceIn(0f, 1f) != down

    /** Moves it by [delta] px, up to either end, and returns the px it moved, for the rest to go on. */
    fun moveBy(delta: Float): Float {
        val before = down
        drag.dispatchRawDelta(delta)
        return (down - before) * travel
    }

    /** Stops a slide, as a finger landing does. */
    suspend fun stop() = drag.drag(MutatePriority.UserInput) {}

    /** Settles where a drag let go, a fling deciding over the distance, and tells [onTuck] after. */
    suspend fun letGo(velocity: Float, spec: AnimationSpec<Float>, onTuck: (Boolean) -> Unit) {
        val tuck = if (abs(velocity) > TUCK_FLING_TRAVELS_PER_SECOND * travel) velocity > 0 else down > 0.5f
        slide(if (tuck) 1f else 0f, spec, velocity / travel)
        onTuck(tuck)
    }
}

/** A fling that would cross the hint's travel this many times a second decides on its own. */
private const val TUCK_FLING_TRAVELS_PER_SECOND = 8f

/**
 * Lets [content] be pulled down behind what lies below it until only its top [HINT_PEEK] show
 * above the input field, and up again. It shrinks from the bottom instead of moving, so whatever
 * is stacked above comes down with it. [onTuck] hears where a drag left it, once it has settled;
 * a change of [tucked] from elsewhere slides it there.
 *
 * [joined] fills the gap to the field and runs on behind its rounded corners, so hint and field
 * read as one surface. [onKept] gets, while measuring, the px it takes room for: none while it is
 * all out over the chat, and the edge once tucked, growing with the pull so the chat moves up
 * along with it instead of jumping at the end.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PullsDownBehindInput(
    pull: HintPull,
    tucked: Boolean,
    onTuck: (Boolean) -> Unit,
    joined: Boolean,
    onKept: (Int) -> Unit,
    content: @Composable () -> Unit,
) {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val density = LocalDensity.current
    // What shows above this layout once tucked: joined, the field's gap shows the rest.
    val edge = with(density) { (if (joined) HINT_PEEK - FIELD_GAP else HINT_PEEK).toPx() }
    val inset = with(density) { 8.dp.toPx() }
    val behindField = with(density) { (FIELD_GAP + FIELD_CORNER).toPx() }
    val color = MaterialTheme.colorScheme.surfaceContainerHighest
    // Set before it is first laid out: a hint coming back tucked, after turning the phone or with
    // the cursor back in the arguments, starts tucked instead of sliding down from all out. Each
    // hint sets it as it comes, so one going leaves it to the hint that may already replace it.
    DisposableEffect(pull) {
        pull.down = if (tucked) 1f else 0f
        onDispose { onKept(0) }
    }
    LaunchedEffect(tucked) {
        val target = if (tucked) 1f else 0f
        if (pull.down != target) pull.slide(target, spec)
    }
    // Joined, the hint's lowest part lies behind the field and takes no room here.
    val under = if (joined) behindField else 0f
    Box(
        Modifier
            .fillMaxWidth()
            // Cut below what shows, plus the part behind the field. Pulled down, that part shows
            // plain color instead of the hint's text, which the field's round corners would bare.
            .drawWithContent {
                val down = pull.down > 0f
                clipRect(bottom = size.height + if (down) 0f else under) { this@drawWithContent.drawContent() }
                if (down && joined) drawRect(color, Offset(inset, size.height - 1f), Size(size.width - 2 * inset, under + 1f))
            }
            // Read while measuring, so a drag moves it without composing the hint again.
            .layout { measurable, constraints ->
                val placeable = measurable.measure(constraints.copy(minHeight = 0))
                val above = placeable.height - under
                pull.travel = (above - edge).coerceAtLeast(1f)
                val share = pull.down.coerceIn(0f, 1f)
                val hidden = (share * (above - edge)).roundToInt().coerceAtLeast(0)
                onKept((share * edge).roundToInt())
                layout(placeable.width, (above - hidden).roundToInt().coerceAtLeast(0)) { placeable.place(0, 0) }
            }
            .draggable(pull.drag, Orientation.Vertical, onDragStopped = { pull.letGo(it, spec, onTuck) }),
    ) {
        content()
    }
}

/**
 * Slides [value] up out from behind the input while there is one, and back down, with Material 3's
 * motion. It leaves showing what it showed last, not empty.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun <T : Any> RisingFromInput(value: T?, modifier: Modifier = Modifier, content: @Composable (T) -> Unit) {
    val motion = MaterialTheme.motionScheme
    var shown by remember { mutableStateOf(value) }
    if (value != null) shown = value
    AnimatedVisibility(
        visible = value != null,
        modifier = modifier,
        enter = slideInVertically(motion.defaultSpatialSpec()) { it } + fadeIn(motion.defaultEffectsSpec()),
        exit = slideOutVertically(motion.fastSpatialSpec()) { it } + fadeOut(motion.fastEffectsSpec()),
    ) {
        shown?.let { content(it) }
    }
}

/**
 * Who the message being written answers, as a card: the person's picture, "Replying to name" and
 * what they wrote, in two lines; a tap shows a longer message whole.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ReplyCard(item: ChatItem, pictureUrl: String?, imageLoader: ImageLoader, onCancel: (() -> Unit)?) {
    val motion = MaterialTheme.motionScheme
    val name = item.displayName ?: item.login.orEmpty()
    val said = stringResource(R.string.replying_to, name, item.text)
    val nameColor = readableNameColor(item.color, item.login, isAppInDarkTheme(), background = MaterialTheme.colorScheme.surfaceContainerHigh)
    val label = stringResource(R.string.reply_card_label)
    var expanded by remember(item.id) { mutableStateOf(false) }
    var cutOff by remember(item.id) { mutableStateOf(false) }
    // Top, not centred: opening a long message would otherwise move the picture and the X down.
    Row(
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 8.dp, end = 8.dp, top = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clickable(
                enabled = cutOff || expanded,
                onClickLabel = stringResource(if (expanded) R.string.reply_card_collapse else R.string.reply_card_expand),
            ) { expanded = !expanded }
            .animateContentSize(motion.defaultSpatialSpec())
            .padding(start = 8.dp, end = if (onCancel != null) 0.dp else 12.dp),
    ) {
        Box(Modifier.padding(top = 8.dp)) {
            PersonAvatar(name = name, color = nameColor, pictureUrl = pictureUrl, imageLoader = imageLoader, size = 28.dp)
        }
        Column(Modifier.weight(1f).padding(vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = said }) {
            Text(
                buildAnnotatedString {
                    append("$label ")
                    withStyle(SpanStyle(color = nameColor, fontWeight = FontWeight.Bold)) { append(name) }
                },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.text,
                style = MaterialTheme.typography.bodySmall,
                maxLines = if (expanded) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (!expanded) cutOff = it.hasVisualOverflow },
            )
        }
        if (onCancel != null) IconButton(onClick = onCancel, modifier = Modifier.padding(top = 2.dp).size(40.dp)) {
            Icon(Icons.Default.Close, contentDescription = stringResource(R.string.cancel), modifier = Modifier.size(20.dp))
        }
    }
}

/**
 * The input area for guests: reading needs no account, writing does, so this explains that and
 * links to the login.
 */
@Composable
fun GuestBar(onLogIn: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = modifier.padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp),
    ) {
        Text(
            stringResource(R.string.guest_bar),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        FilledTonalButton(onClick = onLogIn) { Text(stringResource(R.string.guest_log_in)) }
    }
}
