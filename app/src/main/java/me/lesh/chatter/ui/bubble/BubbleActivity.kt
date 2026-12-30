package me.lesh.chatter.ui.bubble

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import me.lesh.chatter.ChatterApp
import me.lesh.chatter.ui.ChatCover
import me.lesh.chatter.ui.LocalTimeZone
import me.lesh.chatter.ui.MainViewModel
import me.lesh.chatter.ui.MessageJump
import me.lesh.chatter.ui.chat.ImageViewerHost
import me.lesh.chatter.ui.chat.LinkGuard
import me.lesh.chatter.ui.chat.LocalPosts
import me.lesh.chatter.ui.chat.TapWatchHost
import me.lesh.chatter.ui.rememberPhoneTimeZone
import me.lesh.chatter.ui.theme.ChatterTheme
import me.lesh.chatter.util.EXTRA_CHANNEL
import me.lesh.chatter.util.EXTRA_MESSAGE

/**
 * One channel's chat as an Android chat bubble. A separate activity with its own [MainViewModel],
 * since the bubble has its own draft, reply and scroll position, and closing it must not affect the
 * main window.
 */
class BubbleActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels {
        viewModelFactory { initializer { MainViewModel((application as ChatterApp).container, createSavedStateHandle(), inBubble = true) } }
    }

    private val channel: String? get() = intent?.getStringExtra(EXTRA_CHANNEL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again when recreated, or every rotation would scroll back to the mention.
        if (savedInstanceState == null) requestJump(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            ChatterTheme(settings.themeMode, settings.dynamicColor, settings.pureBlack) {
                LinkGuard(settings) {
                    ImageViewerHost(vm.imageLoader, onShowing = { vm.setChatCovered(ChatCover.Picture, it) }) {
                        CompositionLocalProvider(LocalPosts provides vm.posts, LocalTimeZone provides rememberPhoneTimeZone()) {
                            TapWatchHost { BubbleScreen(vm, channel) }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // [channel] reads the activity's intent, which Android does not replace on its own.
        setIntent(intent)
        requestJump(intent)
    }

    private fun requestJump(intent: Intent?) {
        val message = intent?.getStringExtra(EXTRA_MESSAGE) ?: return
        channel?.let { vm.requestedMessage.value = MessageJump(it, message) }
    }

    override fun onStart() {
        super.onStart()
        // While open, the bubble's channel counts as read: its mentions stop accumulating and its
        // notification goes away.
        channel?.let { vm.selectChannel(it) }
        vm.setUiVisible(true)
        // selectChannel stops early for the channel the bubble was already on.
        vm.readShownChannels()
    }

    override fun onStop() {
        vm.setUiVisible(false)
        super.onStop()
    }

    override fun onDestroy() {
        // Before the view model goes, which stops a message still waiting to be sent.
        if (!isChangingConfigurations) vm.bubbleClosed(forGood = isFinishing)
        super.onDestroy()
    }
}
