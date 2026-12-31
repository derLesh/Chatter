package me.lesh.chatter.ui.onboarding

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Place
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.vectorResource
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import me.lesh.chatter.R
import me.lesh.chatter.ui.IntroPoint
import me.lesh.chatter.ui.IntroScreen

/**
 * Asks each account once, after the onboarding, whether others may see its 7TV badge and name
 * color; see [me.lesh.chatter.settings.OwnSevenTvStyle]. Skip and back answer no.
 */
@Composable
fun SevenTvStyleIntroScreen(onChoose: (allow: Boolean) -> Unit) {
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        onBackCompleted = { onChoose(false) },
    )
    IntroScreen(
        icon = ImageVector.vectorResource(R.drawable.ic_palette),
        title = R.string.seventv_style_intro_title,
        text = R.string.seventv_style_intro_text,
        allowLabel = R.string.seventv_style_intro_allow,
        onAllow = { onChoose(true) },
        laterLabel = R.string.onboarding_skip,
        onLater = { onChoose(false) },
        settingsHint = R.string.seventv_style_intro_settings_hint,
    ) {
        IntroPoint(ImageVector.vectorResource(R.drawable.ic_chat), R.string.seventv_style_intro_twitch_id)
        IntroPoint(Icons.Default.Place, R.string.seventv_style_intro_channel)
        IntroPoint(Icons.Default.Lock, R.string.seventv_style_intro_messages)
        IntroPoint(ImageVector.vectorResource(R.drawable.ic_visibility), R.string.seventv_style_intro_others)
    }
}
