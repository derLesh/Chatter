package me.lesh.chatter.ui.chat

import androidx.compose.ui.graphics.Color
import me.lesh.chatter.settings.TimestampFormat
import me.lesh.chatter.ui.theme.NameColorPalette

/** A style in which no value matters; a test copies it with those it looks at. */
internal val plainStyle = ChatStyle(
    fontSize = 14f,
    timestamps = TimestampFormat.Off,
    dark = true,
    secondaryText = Color.Gray,
    linkColor = Color.Blue,
    mentionBackground = Color.Red,
    alternateBackground = null,
    noticeBackground = Color.Red,
    firstMessageBackground = Color.Red,
    accent = Color.Blue,
    nameColors = NameColorPalette.HslLuma,
    nicknames = emptyMap(),
    haptics = false,
    imageHosts = emptyList(),
)
