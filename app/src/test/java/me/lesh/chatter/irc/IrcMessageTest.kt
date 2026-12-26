package me.lesh.chatter.irc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.random.Random

class IrcMessageTest {
    @Test
    fun parsesPrivmsgWithTags() {
        val msg = IrcMessage.parse(
            "@badges=moderator/1,subscriber/12;color=#FF0000;display-name=Lukas;emotes=25:0-4;id=abc " +
                ":lukas!lukas@lukas.tmi.twitch.tv PRIVMSG #forsen :Kappa hello there",
        )!!
        assertEquals("PRIVMSG", msg.command)
        assertEquals("forsen", msg.channel)
        assertEquals("lukas", msg.nick)
        assertEquals("Kappa hello there", msg.trailing)
        assertEquals("moderator/1,subscriber/12", msg.tag("badges"))
        assertEquals("Lukas", msg.tag("display-name"))
    }

    @Test
    fun unescapesTagValues() {
        val msg = IrcMessage.parse("@system-msg=5\\sraiders\\sfrom\\:\\sx\\\\y;empty= :tmi.twitch.tv USERNOTICE #a")!!
        assertEquals("5 raiders from; x\\y", msg.tag("system-msg"))
        assertNull(msg.tag("empty"))
        assertEquals("", msg.tags["empty"])
    }

    @Test
    fun readsTagsInPlace() {
        val msg = IrcMessage.parse("@first-msg=1;tmi-sent-ts=1700000000123;bits=;turbo;id=x :u!u@u PRIVMSG #a :hi")!!
        assertEquals(true, msg.tagIs("first-msg", "1"))
        assertEquals(false, msg.tagIs("first-msg", "10"))
        assertEquals(false, msg.tagIs("missing", "1"))
        assertEquals(1700000000123L, msg.tagLong("tmi-sent-ts"))
        assertNull(msg.tagLong("bits"))
        assertNull(msg.tagLong("turbo"))
        assertNull(msg.tagLong("id"))
        // A name that is only the start of another tag's name is not that tag.
        assertNull(msg.tagLong("tmi"))
    }

    @Test
    fun parsesMessagesWithoutTagsOrPrefix() {
        val ping = IrcMessage.parse("PING :tmi.twitch.tv")!!
        assertEquals("PING", ping.command)
        assertEquals(listOf("tmi.twitch.tv"), ping.params)

        val notice = IrcMessage.parse(":tmi.twitch.tv NOTICE * :Login authentication failed")!!
        assertNull(notice.channel)
        assertEquals("Login authentication failed", notice.trailing)
    }

    @Test
    fun clearChatWithoutTargetHasNoTrailing() {
        val msg = IrcMessage.parse("@room-id=1 :tmi.twitch.tv CLEARCHAT #channel")!!
        assertEquals("channel", msg.channel)
        assertNull(msg.trailing)
    }

    @Test
    fun rejectsGarbage() {
        assertNull(IrcMessage.parse(""))
        assertNull(IrcMessage.parse("@onlytags"))
    }

    @Test
    fun escapeRoundTrip() {
        val value = "a b;c\\d"
        val line = "@x=${IrcMessage.escapeTagValue(value)} :n PRIVMSG #c :t"
        assertEquals(value, IrcMessage.parse(line)!!.tag("x"))
    }

    // ---- tags looked up in the line ------------------------------------------------------------

    @Test
    fun aTagIsNotFoundInsideAnotherOnesName() {
        val msg = IrcMessage.parse("@user-id=5;badges=vip/1;badge-info=;id=abc :n PRIVMSG #c :t")!!
        assertEquals("abc", msg.tag("id"))
        assertEquals("vip/1", msg.tag("badges"))
        assertNull(msg.tag("badge"))
        assertNull(msg.tag("badge-info"))
        assertNull(msg.tag("missing"))
    }

    @Test
    fun aTagWithoutValueCountsAsEmpty() {
        val msg = IrcMessage.parse("@flag;last=1 :n PRIVMSG #c :t")!!
        assertNull(msg.tag("flag"))
        assertEquals("1", msg.tag("last"))
        assertEquals(mapOf("flag" to "", "last" to "1"), msg.tags)
    }

    @Test
    fun aLineWithoutTagsHasNone() {
        val msg = IrcMessage.parse(":n PRIVMSG #c :t")!!
        assertNull(msg.tag("id"))
        assertEquals(emptyMap<String, String>(), msg.tags)
    }

    @Test
    fun aLineIsReadInPlaceInsideAFrame() {
        val frame = "@id=1 :a!a@a PRIVMSG #c :first\r\n@id=2;color=#FF0000 :b!b@b PRIVMSG #c :second\r\n"
        val second = frame.indexOf("@id=2")
        val msg = IrcMessage.parse(frame, second, frame.length - 2)!!
        assertEquals("2", msg.tag("id"))
        assertEquals("#FF0000", msg.tag("color"))
        assertEquals("b", msg.nick)
        assertEquals("b!b@b", msg.prefix)
        assertEquals("second", msg.trailing)
    }
    @Test
    fun tagValuesStayInsideTheirLineInAMultiMessageFrame() {
        val lines = listOf(
            "@id=1;flag;last=plain :a!a@a PRIVMSG #c :no escapes",
            "@id=2;escaped=hello\\sworld\\:;last=tail\\\\ :b!b@b PRIVMSG #c :with escapes",
            "@id=3;last :server NOTICE #c :a=1; b\\sc",
        )
        val frame = lines.joinToString("\r\n", postfix = "\r\n")
        var start = 0
        val messages = lines.map { line ->
            IrcMessage.parse(frame, start, start + line.length)!!.also { start += line.length + 2 }
        }
        assertEquals("plain", messages[0].tag("last"))
        assertEquals(mapOf("id" to "1", "flag" to "", "last" to "plain"), messages[0].tags)
        assertEquals("hello world;", messages[1].tag("escaped"))
        assertEquals("tail\\", messages[1].tag("last"))
        assertEquals("tail\\", messages[1].tags["last"])
        assertNull(messages[2].tag("last"))
        assertEquals(mapOf("id" to "3", "last" to ""), messages[2].tags)
    }

    @Test
    fun theFirstOfARepeatedTagCounts() {
        val msg = IrcMessage.parse("@id=1;color=;id=2;color=#FF0000 :n PRIVMSG #c :t")!!
        assertEquals("1", msg.tag("id"))
        assertNull(msg.tag("color"))
    }

    @Test
    fun aSemicolonAtTheEndOpensNoOtherTag() {
        val closed = IrcMessage.parse("@id=1; :n PRIVMSG #c :t")!!
        assertEquals("1", closed.tag("id"))
        assertEquals(false, closed.tagIs("", ""))
        val doubled = IrcMessage.parse("@id=1;; :n PRIVMSG #c :t")!!
        assertEquals(true, doubled.tagIs("", ""))
    }

    /** Lines with everything odd at once, against a lookup that splits them the plain way. */
    @Test
    fun everyTagReadsAsInASplitLine() {
        val random = Random(1)
        val names = listOf("id", "badge", "badges", "badge-info", "user-id", "tmi-sent-ts", "")
        val values = listOf("", "1", "1700000000123", "1234567890123456789", "a\\sb", "x\\:\\\\y\\", "a=b", "=", "vip/1,sub/2")
        repeat(20_000) {
            val section = List(random.nextInt(1, 10)) {
                val name = names.random(random)
                if (random.nextInt(5) == 0) name else "$name=${values.random(random)}"
            }.joinToString(";").ifEmpty { "id" }
            val before = "@id=9;color=before :n PRIVMSG #c :t\r\n"
            val line = "@$section :n PRIVMSG #c :id=8;color=after"
            val msg = IrcMessage.parse(before + line, before.length)!!
            for (name in names + "color") {
                val raw = section.removeSuffix(";").split(';').firstOrNull { tag -> tag.substringBefore('=') == name }
                    ?.substringAfter('=', "")
                val about = "\"$name\" in $line"
                assertEquals(about, raw?.let(::unescaped)?.ifEmpty { null }, msg.tag(name))
                assertEquals(about, raw?.takeIf { digits -> digits.length <= 18 }?.toLongOrNull(), msg.tagLong(name))
                for (value in values) assertEquals(about, raw == value, msg.tagIs(name, value))
            }
        }
    }

    private fun unescaped(value: String): String = value.replace(Regex("""\\(.?)""")) {
        when (val c = it.groupValues[1]) {
            "s" -> " "
            ":" -> ";"
            else -> c
        }
    }
}
