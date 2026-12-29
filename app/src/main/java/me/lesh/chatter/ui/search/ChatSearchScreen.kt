package me.lesh.chatter.ui.search

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import coil3.ImageLoader
import kotlinx.coroutines.delay
import me.lesh.chatter.R
import me.lesh.chatter.channels.ChannelGroup
import me.lesh.chatter.channels.displayName
import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.ChatSearch
import me.lesh.chatter.chat.QuickFilter
import me.lesh.chatter.chat.SearchHit
import me.lesh.chatter.chat.narrowed
import me.lesh.chatter.ui.ChatSearchSession
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.SearchedChatter
import me.lesh.chatter.ui.chat.ChannelMark
import me.lesh.chatter.ui.chat.ChatStyle
import me.lesh.chatter.ui.chat.MessageGesture
import me.lesh.chatter.ui.chat.MessageRow
import me.lesh.chatter.ui.chat.nameOf
import me.lesh.chatter.ui.chat.rememberChatStyle

/**
 * The search of the messages loaded in [session]'s chat, or in every open chat. A tap on a result
 * jumps to it in the chat, and a tap on a name there narrows the search to that chatter. The
 * filters Chatterino knows can be typed too (see [ChatSearch]); the chips offer the common ones.
 */
@Composable
fun ChatSearchScreen(vm: MainViewModel, session: ChatSearchSession, onBack: () -> Unit) {
    val settings by vm.settings.collectAsStateWithLifecycle()
    val nicknames by vm.nicknames.collectAsStateWithLifecycle()
    val blockedLogins by vm.blockedLogins.collectAsStateWithLifecycle()
    val pages by vm.pages.collectAsStateWithLifecycle()
    val groups by vm.groups.collectAsStateWithLifecycle()
    val info by vm.channelInfo.collectAsStateWithLifecycle()
    val hiddenEmotes by vm.hiddenEmotes.collectAsStateWithLifecycle()
    val hiddenBadges by vm.hiddenBadgeKinds.collectAsStateWithLifecycle()
    val powerSave by vm.powerSaveMode.collectAsStateWithLifecycle()
    val saveData by vm.saveData.collectAsStateWithLifecycle()
    // As in the chat: the setting, battery saver and data saving all still the emotes.
    val loader = if (settings.animatedEmotes && !powerSave && !saveData) vm.imageLoader else vm.staticImageLoader
    val rewardNames by vm.rewardNames.collectAsStateWithLifecycle()
    val chatPartners by vm.chatPartners.collectAsStateWithLifecycle()
    val chatStyle = rememberChatStyle(
        settings,
        nicknames,
        rewardNames,
        powerSave = powerSave,
        saveData = saveData,
        hiddenEmotes = hiddenEmotes,
        hiddenBadges = hiddenBadges,
        blocked = blockedLogins,
    )

    // The page searched first keeps a message that is also on another page. A combined chat's
    // channels are open on their own too, so combined chats are left out of all channels.
    val searched = remember(session.page, session.allChannels, pages) {
        if (session.allChannels) listOf(session.page) + pages.filterNot { it == session.page || ChannelGroup.isKey(it) }
        else listOf(session.page)
    }
    val typed = remember(session.query) { ChatSearch.parse(session.query) }
    val search = remember(typed, session.quickFilters, session.from) { typed.narrowed(session.quickFilters, session.from?.login) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    // Not read while drawing, so a plain holder.
    val searchedFor = remember { object { var query = session.query } }
    val results by produceState<SearchResults?>(null, searched, session.allChannels, search, nicknames) {
        if (search.isEmpty) {
            searchedFor.query = session.query
            value = null
            return@produceState
        }
        // The next letter usually follows at once; a chip or a picked chatter searches right away.
        if (session.query != searchedFor.query) delay(TYPING_PAUSE_MS)
        searchedFor.query = session.query
        val key = "${session.page}|${session.allChannels}|$search"
        // A snapshot now and then rather than every chat's live list: those would all be kept up to
        // date and drawn ready ten times a second while the search is open.
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val hits = vm.searchChat(searched, search, nicknames)
                val shown = value
                if (shown == null || shown.key != key || !shown.sameAs(hits)) value = SearchResults(key, hits)
                delay(REFRESH_INTERVAL_MS)
            }
        }
    }
    // The channel of each result is only shown where channels mix.
    val mixed = session.allChannels || ChannelGroup.isKey(session.page)
    val marks = remember(mixed, info) {
        if (!mixed) emptyMap() else info.mapValues { (_, channel) -> ChannelMark(channel.avatarUrl, channel.displayName) }
    }
    val partnerMarks = remember(chatPartners) {
        chatPartners.mapValues { (_, partner) -> ChannelMark(partner.avatarUrl, partner.displayName) }
    }
    val markColor = MaterialTheme.colorScheme.tertiaryContainer
    val pageName = if (ChannelGroup.isKey(session.page)) groups[session.page]?.displayName(info) ?: session.page
    else info[session.page]?.displayName ?: session.page

    ChatSearchPage(
        session = session,
        scope = if (session.allChannels) stringResource(R.string.chat_search_all_channels) else pageName,
        offersAllChannels = pages.size > 1,
        nothingToSearch = search.isEmpty,
        results = results,
        marks = { item -> if (item.whisper != null) null else item.sourceRoomId?.let(partnerMarks::get) ?: marks[item.channel] },
        // Kept, as a new style rebuilds every row's line. A hold does nothing here, so it buzzes
        // nothing either.
        style = remember(chatStyle, search.words, markColor) {
            chatStyle.copy(searchMarks = search.words, searchMarkBackground = markColor, haptics = false)
        },
        imageLoader = loader,
        onChange = vm.chatSearch::change,
        onOpen = vm.chatSearch::openHit,
        onResolveHeld = vm::resolveHeld,
        onBack = onBack,
    )
}

/**
 * The [hits] of one search, newest first. [key] stands for what was searched, so the list can tell
 * another search from the same one run again.
 */
internal class SearchResults(val key: String, val hits: List<SearchHit>) {
    /** Whether [other] holds the same messages, unchanged, so the list needs no new results. */
    fun sameAs(other: List<SearchHit>): Boolean =
        hits.size == other.size && hits.indices.all { hits[it].page == other[it].page && hits[it].item === other[it].item }
}

/**
 * The search field with its filter chips and the [results]; null while the first search is still
 * running. [scope] names what is searched, a channel or all of them; [marks] gives the channel
 * shown in front of a result.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatSearchPage(
    session: ChatSearchSession,
    scope: String,
    offersAllChannels: Boolean,
    nothingToSearch: Boolean,
    results: SearchResults?,
    marks: (ChatItem) -> ChannelMark?,
    style: ChatStyle,
    imageLoader: ImageLoader,
    onChange: ((ChatSearchSession) -> ChatSearchSession) -> Unit,
    onOpen: (SearchHit) -> Unit,
    onResolveHeld: (ChatItem, Boolean) -> Unit,
    onBack: () -> Unit,
) {
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        mutableStateOf(TextFieldValue(session.query, TextRange(session.query.length)))
    }
    fun setQuery(query: String) {
        field = TextFieldValue(query, TextRange(query.length))
        onChange { it.copy(query = query) }
    }
    val focus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    // Only a new search asks for the keyboard; coming back from a result, the results matter.
    var focused by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (!focused && session.query.isEmpty()) focus.requestFocus()
        focused = true
    }
    val listState = rememberLazyListState()
    val removeFrom = stringResource(R.string.chat_search_from_remove)
    // Back at the top for other words or filters, but not on the way back from a result.
    var listedFor by rememberSaveable { mutableStateOf(results?.key) }
    LaunchedEffect(results) {
        val key = results?.key ?: return@LaunchedEffect
        if (key != listedFor) {
            listedFor = key
            listState.scrollToItem(0)
        }
    }
    val hits = results?.hits

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(stringResource(R.string.chat_search_title))
                        Text(
                            scope,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.back)) }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = field,
                onValueChange = {
                    field = it
                    if (it.text != session.query) onChange { open -> open.copy(query = it.text) }
                },
                singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = if (field.text.isEmpty()) null else {
                    {
                        IconButton(onClick = { setQuery("") }) {
                            Icon(Icons.Default.Close, stringResource(R.string.chat_search_clear))
                        }
                    }
                },
                placeholder = { Text(stringResource(R.string.chat_search_field)) },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).focusRequester(focus),
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            ) {
                session.from?.let { from ->
                    InputChip(
                        selected = true,
                        onClick = { onChange { it.copy(from = null) } },
                        label = { Text(stringResource(R.string.chat_search_from, from.name)) },
                        trailingIcon = { Icon(Icons.Default.Close, contentDescription = null, modifier = Modifier.size(InputChipDefaults.IconSize)) },
                        modifier = Modifier.semantics { onClick(label = removeFrom) { onChange { it.copy(from = null) }; true } },
                    )
                }
                if (offersAllChannels) {
                    FilterChip(
                        selected = session.allChannels,
                        onClick = { onChange { it.copy(allChannels = !it.allChannels) } },
                        label = { Text(stringResource(R.string.chat_search_all_channels)) },
                    )
                }
                QUICK_FILTER_LABELS.forEach { (filter, label) ->
                    FilterChip(
                        selected = filter in session.quickFilters,
                        onClick = { onChange { it.copy(quickFilters = if (filter in it.quickFilters) it.quickFilters - filter else it.quickFilters + filter) } },
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            when {
                nothingToSearch -> Intro()
                hits == null -> Unit
                hits.isEmpty() -> Centered(stringResource(R.string.chat_search_none))
                else -> {
                    Text(
                        pluralStringResource(R.plurals.chat_search_count, hits.size, hits.size),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    )
                    val rowStyle = style.copy(background = MaterialTheme.colorScheme.surface)
                    LazyColumn(state = listState, contentPadding = PaddingValues(bottom = 16.dp), modifier = Modifier.fillMaxSize()) {
                        items(hits, key = { it.item.channel + "/" + it.item.id }) { hit ->
                            // History rows are drawn faded in the chat; here they are results like any other.
                            val item = remember(hit.item) { if (hit.item.historical) hit.item.copy(historical = false) else hit.item }
                            MessageRow(
                                item = item,
                                style = rowStyle,
                                imageLoader = imageLoader,
                                onGesture = { tapped, gesture ->
                                    when (gesture) {
                                        MessageGesture.NameTap -> tapped.login?.let { login ->
                                            onChange { it.copy(from = SearchedChatter(login, style.nameOf(login, tapped.displayName))) }
                                        }
                                        MessageGesture.Tap, MessageGesture.Thread -> onOpen(hit)
                                        MessageGesture.Allow -> onResolveHeld(hit.item, true)
                                        MessageGesture.Deny -> onResolveHeld(hit.item, false)
                                        MessageGesture.Hold -> Unit
                                    }
                                },
                                channel = marks(item),
                            )
                        }
                    }
                }
            }
        }
    }
}

/** What is searched, before anything is typed or picked. */
@Composable
private fun Intro() {
    Text(
        stringResource(R.string.chat_search_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(16.dp),
    )
}

@Composable
private fun Centered(text: String) {
    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(Icons.Default.Search, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(40.dp))
            Text(text, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val REFRESH_INTERVAL_MS = 2_000L
private const val TYPING_PAUSE_MS = 200L

private val QUICK_FILTER_LABELS = listOf(
    QuickFilter.Team to R.string.chat_search_chip_team,
    QuickFilter.Mentions to R.string.chat_search_chip_mentions,
    QuickFilter.Links to R.string.chat_search_chip_links,
    QuickFilter.FirstMessages to R.string.chat_search_chip_first,
)
