package me.lesh.chatter.service

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import me.lesh.chatter.BuildConfig
import me.lesh.chatter.auth.AuthState
import me.lesh.chatter.channels.ChannelRepository
import me.lesh.chatter.channels.LiveAlertChoices

/** What [ChatService] runs for. Without any of these Chatter has no service and no lasting notification. */
enum class BackgroundUse {
    /** There are channels in the list, whose chats stay connected. */
    Chat,

    /**
     * No channel is in the list, but a followed one is to be announced when it goes live. Only the
     * live check runs then, without a chat connection.
     */
    LiveChecks,
    ;

    companion object {
        /**
         * Nothing comes before everything it depends on is read: at the start an empty list would
         * read as the user leaving the last channel.
         */
        fun follow(auth: Flow<AuthState>, channels: ChannelRepository, liveNotifications: Flow<Boolean>): Flow<BackgroundUse?> =
            combine(auth, channels.savedChannels.filterNotNull(), channels.savedLiveAlerts, liveNotifications) { login, list, choices, on ->
                of(login, list, choices, on)
            }.distinctUntilChanged()

        /**
         * A guest gets no mentions or whispers and needs no service, except in the profiling builds,
         * which measure a night in the background as one. A refused login is no reason to stop: it is
         * renewed, or the next account takes over. Neither is one still being read.
         */
        fun of(
            auth: AuthState,
            list: List<String>,
            choices: LiveAlertChoices,
            liveNotifications: Boolean,
            guestsCount: Boolean = BuildConfig.PROFILING,
        ): BackgroundUse? = when {
            auth is AuthState.LoggedOut || (auth is AuthState.Guest && !guestsCount) -> null
            list.isNotEmpty() -> Chat
            auth is AuthState.Guest || !liveNotifications || !LiveAlerts.followedWanted(choices, list) -> null
            auth is AuthState.LoggedIn && !LiveAlerts.followsReadable(auth.account) -> null
            else -> LiveChecks
        }
    }
}
