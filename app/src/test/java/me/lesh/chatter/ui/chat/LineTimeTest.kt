package me.lesh.chatter.ui.chat

import me.lesh.chatter.chat.ChatItem
import me.lesh.chatter.chat.MessageKind
import me.lesh.chatter.settings.TimestampFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

/** The time in front of a message. */
class LineTimeTest {
    private val inBerlin = plainStyle.copy(timestamps = TimestampFormat.Short, timeZone = ZoneId.of("Europe/Berlin"))

    private val message = ChatItem(
        id = "1",
        channel = "forsen",
        kind = MessageKind.Chat,
        timestamp = Instant.parse("2026-12-28T18:05:00Z").toEpochMilli(),
        login = "bob",
        displayName = "Bob",
        text = "hi",
    )

    private fun time(style: ChatStyle) = buildLine(message, style, onName = null, channel = null).text.text.take(5)

    @Test
    fun aLineShowsTheHourOfItsStylesTimeZone() {
        val inTokyo = inBerlin.copy(timeZone = ZoneId.of("Asia/Tokyo"))
        assertEquals(listOf("19:05", "03:05", "19:05"), listOf(inBerlin, inTokyo, inBerlin).map(::time))
        assertNotEquals("rows are drawn anew when their style changes", inBerlin, inTokyo)
    }
}
