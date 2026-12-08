package me.lesh.chatter.chat

import me.lesh.chatter.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TwitchCommandsTest {
    private val commands = TwitchCommands { "about $it" }

    private fun names(typed: String, role: ChatRole) = commands.suggest(typed, role).map { it.name }

    private fun hint(text: String, role: ChatRole = ChatRole.Moderator) =
        commands.hint(BotUsage.typed(text, text.length)!!, role)

    @Test
    fun onlyWhatTheRoleCanRunIsOffered() {
        val viewer = names("/", ChatRole.Viewer)
        assertTrue(viewer.containsAll(listOf("me", "w", "color", "clip", "marker", "block")))
        assertFalse("ban" in viewer)

        val mod = names("/", ChatRole.Moderator)
        assertTrue(mod.containsAll(viewer + listOf("ban", "timeout", "warn", "restrict", "shield", "announceblue")))
        assertFalse(mod.any { it in listOf("mod", "vip", "mods", "vips", "raid", "commercial") })

        assertEquals(TwitchCommands.ALL.map { it.name }, names("/", ChatRole.Broadcaster))
        // A VIP's badge only spares them slow mode.
        assertEquals(viewer, names("/", ChatRole.Vip))
    }

    @Test
    fun theNameIsMatchedFromItsStart() {
        assertEquals(
            listOf("unban", "untimeout", "unmonitor", "unrestrict", "uniquechat", "uniquechatoff", "unblock"),
            names("/un", ChatRole.Moderator),
        )
        assertEquals(listOf("timeout"), names("/TI", ChatRole.Moderator))
        assertEquals(emptyList<String>(), names("ban", ChatRole.Moderator))
    }

    @Test
    fun theHintFollowsTheArgumentBeingTyped() {
        val user = hint("/timeout ")!!
        assertEquals("/timeout", user.command)
        assertEquals("about ${R.string.cmd_about_timeout}", user.description)
        assertEquals(0, user.forms.single().current)
        assertTrue(user.namesSomeone)

        val length = hint("/timeout northlight ")!!
        assertEquals(1, length.forms.single().current)
        assertFalse(length.namesSomeone)
        assertEquals(listOf("1m", "10m", "1h", "1d", "1w"), length.choices)

        // The reason takes every word that follows.
        val reason = hint("/timeout northlight 10m spam in ")!!
        assertEquals(2, reason.forms.single().current)
        assertEquals(emptyList<String>(), reason.choices)
    }

    @Test
    fun usualValuesAreTwitchsOwn() {
        assertEquals(listOf("3", "5", "10", "20", "30", "60", "120"), hint("/slow ")!!.choices)
        assertEquals(listOf("10m", "30m", "1h", "1d", "1w", "30d", "90d"), hint("/followers ")!!.choices)
        assertEquals(listOf("10m", "1h", "1d", "1w"), hint("/followers 1")!!.choices)
        assertEquals(listOf("30", "60", "90", "120", "150", "180"), hint("/commercial ", ChatRole.Broadcaster)!!.choices)
        assertEquals(listOf("CadetBlue", "Chocolate", "Coral"), hint("/color c", ChatRole.Viewer)!!.choices)
        // Unlike a choice, another value is fine too, but nothing follows it.
        assertNull(hint("/slow 45 ")!!.forms.single().current)
    }

    @Test
    fun everyValueOfferedIsOneTheCommandTakes() {
        for (command in TwitchCommands.ALL) {
            command.arguments.forEachIndexed { index, argument ->
                for (value in argument.usual) {
                    val typed = (listOf("/" + command.name) + List(index) { "northlight" } + value).joinToString(" ")
                    val parsed = CommandParser.parse(typed)
                    assertFalse(typed, parsed is ChatCommand.Usage || parsed is ChatCommand.Unknown)
                }
            }
        }
        assertEquals(
            CommandParser.parse("/followers 43200"),
            CommandParser.parse("/followers 30d"),
        )
    }

    @Test
    fun aHintNeedsArgumentsAndTheRole() {
        assertNull(hint("/clear "))
        assertNull(hint("/ban ", ChatRole.Viewer))
        assertNull(hint("/commercial ", ChatRole.Moderator))
        assertNull(hint("/dance "))
        // Editors wear no badge, so anyone can try to set a marker.
        assertEquals(0, hint("/marker ", ChatRole.Viewer)!!.forms.single().current)
    }

    @Test
    fun everyCommandOfferedIsOneChatterRuns() {
        for (command in TwitchCommands.ALL) {
            val parsed = CommandParser.parse("/${command.name} northlight 30 now")
            assertFalse(command.name, parsed is ChatCommand.Unknown)
        }
        assertEquals(TwitchCommands.ALL.size, TwitchCommands.ALL.map { it.name }.toSet().size)
    }
}
