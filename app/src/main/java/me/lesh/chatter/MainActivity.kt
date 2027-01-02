package me.lesh.chatter

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.BadParcelableException
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.DEFAULT_ARGS_KEY
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.MutableCreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.launch
import me.lesh.chatter.auth.LinkedToken
import me.lesh.chatter.settings.EmoteSize
import me.lesh.chatter.settings.ThemeMode
import me.lesh.chatter.ui.AppRoot
import me.lesh.chatter.ui.ChatCover
import me.lesh.chatter.ui.DevLink
import me.lesh.chatter.ui.LinkedLoginSheet
import me.lesh.chatter.ui.LocalTimeZone
import me.lesh.chatter.ui.LocalToday
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.chat.ImageViewerHost
import me.lesh.chatter.ui.chat.LinkGuard
import me.lesh.chatter.ui.chat.LocalPosts
import me.lesh.chatter.ui.chat.LocalSevenTvEdits
import me.lesh.chatter.ui.chat.TapWatchHost
import me.lesh.chatter.ui.rememberPhoneTimeZone
import me.lesh.chatter.ui.rememberToday
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.ui.theme.splashTheme
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_INBOX_TAB
import me.lesh.chatter.util.EXTRA_LIVE_CHANNEL
import me.lesh.chatter.util.EXTRA_MESSAGE
import me.lesh.chatter.util.EXTRA_PROFILING_ANIMATED_EMOTES
import me.lesh.chatter.util.EXTRA_PROFILING_CHANNEL
import me.lesh.chatter.util.EXTRA_PROFILING_DARK_THEME
import me.lesh.chatter.util.EXTRA_PROFILING_KEEP_SCREEN_ON
import me.lesh.chatter.util.EXTRA_PROFILING_LARGE_EMOTES
import me.lesh.chatter.util.EXTRA_PROFILING_PURE_BLACK
import me.lesh.chatter.util.EXTRA_PROFILING_SMOOTH_SCROLLING
import me.lesh.chatter.util.EXTRA_WHISPER_LOGIN

/** The extras that ask for a chat, a whisper or an inbox tab. */
private val REQUESTS = listOf(EXTRA_CHANNEL, EXTRA_LIVE_CHANNEL, EXTRA_WHISPER_LOGIN, EXTRA_INBOX_TAB)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels(
        // Without the intent's extras: SavedStateHandle would unpack them all, and a broken share crashes it.
        extrasProducer = { MutableCreationExtras(defaultViewModelCreationExtras).apply { this[DEFAULT_ARGS_KEY] = Bundle() } },
    ) {
        viewModelFactory { initializer { MainViewModel((application as ChatterApp).container, createSavedStateHandle()) } }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // No scrim behind the three-button navigation: the default one is a pale band over the
        // chat's bottom edge in a light theme. ChatterTheme sets the buttons' color to match the app.
        enableEdgeToEdge(navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        // A recreated activity gets its first intent again; handled twice, it would switch back to
        // that notification's channel after every rotation.
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            ChatterTheme(settings.themeMode, settings.dynamicColor, settings.pureBlack) {
                LinkGuard(settings) {
                    ImageViewerHost(vm.imageLoader, onShowing = { vm.setChatCovered(ChatCover.Picture, it) }) {
                        val zone = rememberPhoneTimeZone()
                        CompositionLocalProvider(
                            LocalPosts provides vm.posts,
                            LocalSevenTvEdits provides vm.sevenTv,
                            LocalTimeZone provides zone,
                            LocalToday provides rememberToday(zone),
                        ) {
                            TapWatchHost { AppRoot(vm) }
                        }
                    }
                    LinkedLoginSheet(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        vm.setUiVisible(true)
    }

    override fun onStop() {
        // When the phone turns, the next activity shows the same chat right away. Nobody has left it, so
        // the "New" line stays where it is.
        if (!isChangingConfigurations) vm.setUiVisible(false)
        // On every leave: it costs the start nothing here, and Android can forget it when the phone restarts.
        splashScreen.setSplashScreenTheme(splashTheme(vm.settings.value))
        super.onStop()
    }

    /**
     * Back out of the chat ends here once a notification, shortcut or share opened the window; opened
     * by its icon, Android keeps it. It is kept either way, or what is written in it would be gone.
     */
    override fun finishAfterTransition() {
        if (!moveTaskToBack(true)) super.finishAfterTransition()
    }

    /**
     * Handles a channel from a mention or live notification, the inbox from a shortcut, a login from
     * the Chatter website, or a picture shared from another app.
     */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // Recents start the task with its first intent again: it must not offer an old login, go back
        // to an old notification's chat or add the channel of a live notification again.
        val fromRecents = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (intent.action == Intent.ACTION_VIEW && !fromRecents) {
            LinkedToken.read(intent.dataString)?.let(vm.linkedLogin::offer)
        }
        // Recents would bring back a picture that was sent or closed long ago.
        if (intent.type?.startsWith("image/") == true && !fromRecents) {
            val shared = try {
                when (intent.action) {
                    Intent.ACTION_SEND -> listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
                    Intent.ACTION_SEND_MULTIPLE -> intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
                    else -> emptyList()
                }
            } catch (_: BadParcelableException) {
                // A sharing app can put a broken parcelable in the extra; ignore that share.
                emptyList()
            }
            if (shared.isNotEmpty()) {
                vm.formDrafts.makeWay()
                vm.pictureInput.openShared(shared)
            }
        }
        if (!fromRecents) openRequested(intent)
        // Any app can start this activity, so only the debug build follows these links.
        if (BuildConfig.DEBUG && !fromRecents) {
            intent.dataString?.let(DevLink::parse)?.let { vm.requestedDevLink.value = it }
        }
        // Any app can start this activity and must not add channels (a live notification only adds
        // a channel it can be posted for), so only profiling builds listen.
        if (BuildConfig.PROFILING) applyProfilingExtras(intent)
    }

    /** Opens the chat, whisper or inbox tab a notification or a shortcut names. */
    private fun openRequested(intent: Intent) {
        val channel = intent.getStringExtra(EXTRA_CHANNEL)
        val message = intent.getStringExtra(EXTRA_MESSAGE)
        if (REQUESTS.any(intent::hasExtra)) vm.formDrafts.makeWay()
        // What a notification asks for would open behind the look back at the year, and a chat behind
        // the settings, the inbox and the pictures being sent too.
        if (channel != null || intent.hasExtra(EXTRA_LIVE_CHANNEL)) vm.uncoverChat(channel ?: intent.getStringExtra(EXTRA_LIVE_CHANNEL))
        if (intent.hasExtra(EXTRA_WHISPER_LOGIN)) vm.closeRecap()
        when {
            channel != null && message != null -> vm.openMessage(channel, message)
            channel != null -> vm.requestedChannel.value = channel
        }
        intent.getStringExtra(EXTRA_LIVE_CHANNEL)?.let(vm.channelActions::openLive)
        val whisperLogin = intent.getStringExtra(EXTRA_WHISPER_LOGIN)
        val tab = intent.getIntExtra(EXTRA_INBOX_TAB, -1)
        if (whisperLogin != null) vm.inbox.openWhisper(whisperLogin, userId = null, displayName = null)
        else if (tab >= 0) vm.inbox.openTab(tab)
    }

    /** How the benchmarks set the app up from outside. */
    private fun applyProfilingExtras(intent: Intent) {
        val settings = (application as ChatterApp).container.settings
        lifecycleScope.launch {
            intent.booleanExtraOrNull(EXTRA_PROFILING_DARK_THEME)?.let { dark ->
                settings.setThemeMode(if (dark) ThemeMode.Dark else ThemeMode.Light)
            }
            intent.booleanExtraOrNull(EXTRA_PROFILING_PURE_BLACK)?.let { settings.setPureBlack(it) }
            intent.booleanExtraOrNull(EXTRA_PROFILING_ANIMATED_EMOTES)?.let { settings.setAnimatedEmotes(it) }
            intent.booleanExtraOrNull(EXTRA_PROFILING_SMOOTH_SCROLLING)?.let { settings.setSmoothScrolling(it) }
            intent.booleanExtraOrNull(EXTRA_PROFILING_KEEP_SCREEN_ON)?.let { settings.setKeepScreenOn(it) }
            intent.booleanExtraOrNull(EXTRA_PROFILING_LARGE_EMOTES)?.let { large ->
                settings.setEmoteSize(if (large) EmoteSize.Large else EmoteSize.Normal)
            }
        }
        intent.getStringExtra(EXTRA_PROFILING_CHANNEL)?.let(vm::readAsGuest)
    }

    private fun Intent.booleanExtraOrNull(name: String): Boolean? =
        if (hasExtra(name)) getBooleanExtra(name, false) else null
}
