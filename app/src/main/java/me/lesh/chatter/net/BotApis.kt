package me.lesh.chatter.net

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import me.lesh.chatter.chat.Bot
import me.lesh.chatter.chat.BotCommand
import me.lesh.chatter.chat.BotCommands
import me.lesh.chatter.chat.BotLists
import me.lesh.chatter.chat.BotUsage
import me.lesh.chatter.chat.ChannelBot
import okhttp3.OkHttpClient

// ---- Supibot -------------------------------------------------------------------

@Serializable
data class SupibotCommands(val data: List<SupibotCommand> = emptyList())

@Serializable
data class SupibotCommand(
    val name: String,
    val aliases: List<String> = emptyList(),
    val description: String? = null,
    val flags: List<String> = emptyList(),
)

/** Null for a name Supibot does not know. */
@Serializable
data class SupibotDetail(val data: SupibotCommandDetail? = null)

/**
 * [dynamicDescription] is the long help, one line of HTML each, with examples in "<code>" like
 * "$cookie donate (user)". A param is typed as "name:value" anywhere after the command.
 */
@Serializable
data class SupibotCommandDetail(
    val name: String,
    val prefix: String = "$",
    val aliases: List<String> = emptyList(),
    val description: String? = null,
    val dynamicDescription: List<String>? = null,
    val params: List<SupibotParam> = emptyList(),
)

@Serializable
data class SupibotParam(val name: String, val type: String = "")

/** One row per name the channel ever had. */
@Serializable
data class SupibotChannels(val data: List<SupibotChannel> = emptyList())

@Serializable
data class SupibotChannel(val mode: String = "")

// ---- PotatBot ------------------------------------------------------------------

@Serializable
data class PotatCommand(
    val name: String,
    val aliases: List<String> = emptyList(),
    val description: String = "",
    val category: String = "",
    /** Starts with the command and its default prefix: "#mymostused <user> in:<channel>". */
    val usage: String = "",
    /** 1 is everyone; more is the people who run the bot. */
    val level: Int = 1,
    val userRequires: String = "NONE",
    val isDisabled: Boolean = false,
    /** Null for every platform. */
    val availablePlatforms: List<String>? = null,
)

/** [data] is empty for a channel PotatBot is not in. */
@Serializable
data class PotatChannels(val data: List<PotatChannelEntry> = emptyList())

@Serializable
data class PotatChannelEntry(val channel: PotatChannel? = null)

@Serializable
data class PotatChannel(
    val state: String = "",
    val settings: PotatChannelSettings = PotatChannelSettings(),
    val commands: List<PotatChannelCommand> = emptyList(),
)

/** [prefix] is one text, or a list of them when the channel set several. */
@Serializable
data class PotatChannelSettings(val prefix: JsonElement? = null)

/** A command the channel added. Without a [name] it is a pattern PotatBot reacts to anywhere. */
@Serializable
data class PotatChannelCommand(
    val name: String? = null,
    val response: String = "",
    val help: String? = null,
    /** "RESPONSE" answers with [response]; "COMMAND" runs another command. */
    val type: String = "",
    val active: Boolean = true,
    @SerialName("user_requires") val userRequires: String = "NONE",
    /** Set when a channel point reward starts it instead of a message. */
    @SerialName("reward_id") val rewardId: JsonElement? = null,
)

// ---- ChronophylosBot -------------------------------------------------------------

/** [channel] is the one channel the bot is in; its commands are not that channel's own. */
@Serializable
data class ChronophylosCommands(val channel: String = "", val commands: List<ChronophylosCommand> = emptyList())

/**
 * [name] carries its "!". A group that can be pinged is listed as a command too. [usage] repeats
 * the name before each way of writing it: "!p <join|leave> <name> | !p list".
 */
@Serializable
data class ChronophylosCommand(
    val name: String,
    val aliases: List<String> = emptyList(),
    val permission: String = "everyone",
    val description: String = "",
    val usage: String = "",
)

// ---- StreamElements --------------------------------------------------------------

@Serializable
data class StreamElementsChannel(@SerialName("_id") val id: String)

@Serializable
data class StreamElementsCommand(
    val command: String,
    val aliases: List<String> = emptyList(),
    val reply: String = "",
    val enabled: Boolean = false,
    val hidden: Boolean = false,
    /** 100 is everyone; more is subs, mods and the streamer. */
    val accessLevel: Int = 100,
)

// ---- Fossabot -------------------------------------------------------------------

@Serializable
data class FossabotChannel(val channel: FossabotChannelId)

@Serializable
data class FossabotChannelId(val id: String)

@Serializable
data class FossabotCommands(val commands: List<FossabotCommand> = emptyList())

@Serializable
data class FossabotCommand(
    val name: String,
    val aliases: List<String> = emptyList(),
    val response: String = "",
    @SerialName("enabled_online") val enabledOnline: Boolean = true,
    @SerialName("enabled_offline") val enabledOffline: Boolean = true,
    /** Empty for a command everyone may use. */
    @SerialName("role_ids") val roleIds: List<String> = emptyList(),
)

// ---- Nightbot ---------------------------------------------------------------------

@Serializable
data class NightbotChannel(val channel: NightbotChannelId)

@Serializable
data class NightbotChannelId(@SerialName("_id") val id: String)

@Serializable
data class NightbotCommands(val commands: List<NightbotCommand> = emptyList())

@Serializable
data class NightbotCommand(val name: String, val message: String = "", val userLevel: String = "everyone")

// ---- Moobot ---------------------------------------------------------------------

/** Empty for a name Moobot does not know. */
@Serializable
data class MoobotMeta(val status: MoobotStatus? = null, val channel: MoobotChannel? = null)

@Serializable
data class MoobotStatus(val joined: Boolean = false)

@Serializable
data class MoobotChannel(val userid: String)

@Serializable
data class MoobotCommands(val list: List<MoobotCommand> = emptyList())

/** [identifier] is the name without "!". An alias names the command it stands for in [command]. */
@Serializable
data class MoobotCommand(
    val identifier: String,
    val type: String = "",
    val response: String = "",
    val command: String? = null,
)

// ---- Streamlabs -------------------------------------------------------------------

/** [token] stands for the channel in every other request. */
@Serializable
data class StreamlabsUser(val token: String)

/** Streamlabs is on most channels for its alerts; [enabled] says whether its bot is in the chat. */
@Serializable
data class StreamlabsCloudbot(val enabled: Boolean = false)

/** The channel's own commands have a [response], Streamlabs' built-in ones a [description]. */
@Serializable
data class StreamlabsCommand(
    val command: String,
    val response: String? = null,
    val description: String? = null,
    val permission: StreamlabsPermission? = null,
    @SerialName("static_permission") val staticPermission: StreamlabsPermission? = null,
)

/** One bit per group of people; the lowest is everyone. */
@Serializable
data class StreamlabsPermission(val level: Int = 1)

/** Only commands that everyone in the chat may use; the others would only answer with silence. */
internal object BotCommandLists {
    /** Supibot's own and restricted commands ("system", "developer", "whitelist") are left out. */
    fun supibot(list: SupibotCommands): List<BotCommand> = list.data
        .filter { c -> c.flags.none { it in SUPIBOT_HIDDEN_FLAGS } }
        .map { SupibotGuide.applyTo(command(it.name, it.aliases, it.description.orEmpty())) }

    /**
     * A boolean param is offered as "name:true", the others as "name:" for the value to follow.
     * What [SupibotGuide] says about the command wins over what is read from its examples.
     */
    fun supibotHelp(detail: SupibotDetail): BotCommand? {
        val command = detail.data ?: return null
        val examples = command.dynamicDescription.orEmpty().flatMap { line ->
            CODE.findAll(line).map { unescapeHtml(it.groupValues[1].replace(TAG, "")) }.toList()
        }
        val names = (listOf(command.name) + command.aliases).map { command.prefix + it }
        val params = command.params.filter { it.name.isNotBlank() && ' ' !in it.name }
        val paramNames = params.map { it.name }
        return command(
            command.name,
            command.aliases,
            command.description.orEmpty(),
            parameters = params.map { if (it.type == "boolean") "${it.name}:true" else "${it.name}:" },
        ).copy(
            usage = BotUsage.fromExamples(examples, names, paramNames),
            // Only what the help shows for the alias itself: "$remindme" reminds the one who writes it.
            aliasUsages = command.aliases.associateWith {
                BotUsage.fromExamples(examples, listOf(command.prefix + it), paramNames, subcommands = false)
            },
        ).let(SupibotGuide::applyTo)
    }

    /** Null where Supibot is not, or only reads along. */
    fun supibotIn(channels: SupibotChannels): ChannelBot? =
        if (channels.data.any { it.mode in SUPIBOT_ANSWERING }) ChannelBot(prefixes = listOf("$")) else null

    fun potatBot(list: List<PotatCommand>): List<BotCommand> = list
        .filter { it.level <= 1 && it.userRequires == "NONE" && !it.isDisabled && it.category !in POTAT_HIDDEN_CATEGORIES }
        .filter { it.availablePlatforms?.contains("TWITCH") != false }
        // PotatBot lists phrases like ", prefix" among the aliases.
        .map { c -> command(c.name, c.aliases.filter { ' ' !in it }, c.description, c.usage) }

    /**
     * Null where PotatBot is not. A command the channel added is typed after the prefix, unless
     * its name starts with a sign of its own: "!obliterate" is typed just so.
     */
    fun potatBotIn(channels: PotatChannels): ChannelBot? {
        val channel = channels.data.firstOrNull()?.channel?.takeIf { it.state == "JOINED" } ?: return null
        val prefix = channel.settings.prefix
        val prefixes = (if (prefix is JsonArray) prefix.toList() else listOfNotNull(prefix))
            .mapNotNull { text -> (text as? JsonPrimitive)?.takeIf { it.isString }?.content }
            .filter { it.isNotBlank() }
            .ifEmpty { listOf(POTAT_DEFAULT_PREFIX) }
        val commands = channel.commands
            .filter { it.active && it.userRequires == "NONE" && it.rewardId == null }
            .mapNotNull { c ->
                val name = c.name?.takeIf { it.isNotBlank() && ' ' !in it } ?: return@mapNotNull null
                val typed = when {
                    name.startsWith(POTAT_ANY_PREFIX) -> prefixes.map { it + name.removePrefix(POTAT_ANY_PREFIX) }
                    name.first().isLetterOrDigit() -> prefixes.map { it + name }
                    else -> listOf(name)
                }
                command(typed.first(), typed.drop(1), c.help ?: c.response.takeIf { c.type == "RESPONSE" }.orEmpty())
            }
        return ChannelBot(prefixes, commands.filter { BotCommands.startsLikeCommand(it.name) })
    }

    /** Null in every channel but the one the list names. An alias like "@grok" is no command. */
    fun chronophylosBotIn(list: ChronophylosCommands, login: String): ChannelBot? {
        if (!list.channel.equals(login, ignoreCase = true)) return null
        return ChannelBot(
            commands = list.commands
                .filter { it.permission == "everyone" && BotCommands.startsLikeCommand(it.name) }
                .map { c -> command(c.name, c.aliases.filter { BotCommands.startsLikeCommand(it) }, c.description, c.usage) },
        )
    }

    fun streamElements(list: List<StreamElementsCommand>): ChannelBot = ChannelBot(
        commands = list
            .filter { it.enabled && !it.hidden && it.accessLevel <= STREAM_ELEMENTS_EVERYONE }
            .map { c -> command("!${c.command}", c.aliases.map { "!$it" }, c.reply, STREAM_ELEMENTS_TAKES.usage(c.reply)) },
    )

    fun fossabot(list: FossabotCommands): ChannelBot = ChannelBot(
        commands = list.commands
            .filter { (it.enabledOnline || it.enabledOffline) && it.roleIds.isEmpty() }
            .map { c -> command("!${c.name}", c.aliases.map { "!$it" }, c.response, FOSSABOT_TAKES.usage(c.response)) },
    )

    /** Nightbot names carry their "!"; one without a sign is a word it reacts to, not a command. */
    fun nightbot(list: NightbotCommands): ChannelBot = ChannelBot(
        commands = list.commands
            .filter { it.name.length > 1 && BotCommands.startsLikeCommand(it.name) && it.userLevel == "everyone" }
            .map { command(it.name, emptyList(), it.message, NIGHTBOT_TAKES.usage(it.message)) },
    )

    /** Moobot lists only what everyone may use. An alias is kept with the command it stands for. */
    fun moobot(list: MoobotCommands): ChannelBot {
        val aliases = list.list.filter { it.type == "alias" && it.command != null }.groupBy({ it.command!! }, { "!${it.identifier}" })
        return ChannelBot(
            commands = list.list
                .filter { it.type == "custom" && it.identifier.isNotBlank() && ' ' !in it.identifier }
                .map { c -> command("!${c.identifier}", aliases[c.identifier].orEmpty(), c.response) },
        )
    }

    /** As with Nightbot, the names carry their "!". */
    fun streamlabs(list: List<StreamlabsCommand>): ChannelBot = ChannelBot(
        commands = list
            .filter { it.command.length > 1 && BotCommands.startsLikeCommand(it.command) }
            .filter { c -> (c.permission ?: c.staticPermission)?.let { it.level and STREAMLABS_EVERYONE != 0 } != false }
            .map { command(it.command, emptyList(), it.response ?: it.description.orEmpty(), STREAMLABS_TAKES.usage(it.response.orEmpty())) },
    )

    /**
     * How a bot's answer takes what follows the command: [target] matches the one it is aimed at,
     * who is the sender when no name follows; [word] the number of a word; [rest] the word from
     * which on it takes the rest, without a number for all of it. Android's regex wants "}" escaped.
     */
    internal class AnswerVariables(private val target: Regex, private val word: Regex, private val rest: Regex?) {
        /** "[user]" when only aimed at someone, else "<user> <2>" up to a "<text>" for the rest. */
        fun usage(answer: String): String {
            val aimed = target.containsMatchIn(answer)
            // A number past MAX_WORD is left out, so "${100000000:}" cannot build a hundred million arguments.
            val restFrom = rest?.findAll(answer)
                ?.mapNotNull { match -> match.groupValues.getOrNull(1).let { if (it.isNullOrEmpty()) 1 else it.toIntOrNull() } }
                ?.filter { it in 1..MAX_WORD }
                ?.minOrNull()
            // Every number counts, so "${1:3}" takes the words up to the third.
            val words = word.findAll(answer).flatMap { match -> match.groupValues.drop(1).mapNotNull { it.toIntOrNull() } }
                .filter { it in 1..MAX_WORD && (restFrom == null || it < restFrom) }
            val last = maxOf(words.maxOrNull() ?: 0, (restFrom ?: 1) - 1)
            val arguments = (1..last).map { if (it == 1 && aimed) "<user>" else "<$it>" }.toMutableList()
            if (restFrom != null) arguments += "<text>"
            if (arguments.isEmpty() && aimed) arguments += "[user]"
            return arguments.joinToString(" ")
        }

        private companion object {
            const val MAX_WORD = 9
        }
    }

    /** Nightbot's list shows its variables as "[touser]", "[query]" or "[eval [1]]". Its "[user]" is the sender. */
    private val NIGHTBOT_TAKES = AnswerVariables(Regex("""\[touser\b"""), Regex("""\[(\d)\b"""), Regex("""\[query(?:string)?\b"""))

    /** Fossabot's "$(user)" is the name that follows, or the sender. */
    private val FOSSABOT_TAKES = AnswerVariables(
        Regex("""\$\((?:to)?user(?:\.\w+)?\)"""),
        Regex("""\$\(index(\d+)"""),
        Regex("""\$\((?:fromindex(\d+)|query)\b"""),
    )

    /**
     * StreamElements' "${user}" is the name that follows, or the sender; "${2:}" is the rest from the
     * second word. It reads "$(user)" the same way.
     */
    private val STREAM_ELEMENTS_TAKES = AnswerVariables(
        Regex("""\$[\{(](?:to)?user(?:\.\w+)?[\})]"""),
        Regex("""\$[\{(](\d+)(?::(\d+))?[\})]"""),
        Regex("""\$[\{(](\d+):[\})]"""),
    )

    /** Streamlabs' "{touser.name}" is the name that follows, or the sender. */
    private val STREAMLABS_TAKES = AnswerVariables(Regex("""\{touser(?:\.\w+)?\}"""), Regex("""\{(\d)\}"""), rest = null)

    /** The text is cut: a chip shows one line of it, the opened hint all, and answers can be a whole page. */
    private fun command(name: String, aliases: List<String>, text: String, usage: String = "", parameters: List<String> = emptyList()) =
        BotCommand(name, aliases, text.replace(WHITESPACE, " ").trim().take(DESCRIPTION_CHARS), BotUsage.withoutCommand(usage), parameters)

    private fun unescapeHtml(text: String) = text
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&amp;", "&")

    private val SUPIBOT_HIDDEN_FLAGS = setOf("system", "developer", "whitelist")
    private val SUPIBOT_ANSWERING = setOf("Write", "VIP", "Moderator")
    private val POTAT_HIDDEN_CATEGORIES = setOf("development", "deprecated")
    /** Stands for whichever prefix the channel has. */
    private const val POTAT_ANY_PREFIX = "{any}"
    private const val POTAT_DEFAULT_PREFIX = "#"
    private const val STREAM_ELEMENTS_EVERYONE = 100
    private const val STREAMLABS_EVERYONE = 1
    private const val DESCRIPTION_CHARS = 500
    private val WHITESPACE = Regex("\\s+")
    private val CODE = Regex("<code>(.*?)</code>")
    private val TAG = Regex("<[^>]+>")
}

/** The public command lists of the chat bots Chatter suggests commands for. None needs a login. */
class BotApi(private val http: OkHttpClient) : BotLists {
    override suspend fun everywhere(bot: Bot): List<BotCommand> = when (bot) {
        Bot.Supibot -> BotCommandLists.supibot(http.getJson("https://supinic.com/api/bot/command/list"))
        Bot.PotatBot -> BotCommandLists.potatBot(http.getJson("https://api.potat.app/help"))
        // ChronophylosBot's list says which channel it is in, so it is read for the channel.
        Bot.ChronophylosBot, Bot.Fossabot, Bot.Moobot, Bot.Nightbot, Bot.StreamElements, Bot.Streamlabs -> emptyList()
    }

    override suspend fun help(bot: Bot, name: String): BotCommand? = when (bot) {
        Bot.Supibot -> BotCommandLists.supibotHelp(
            http.getJsonOrNull("https://supinic.com/api/bot/command/detail/$name?includeDynamicDescription=true") ?: SupibotDetail(),
        )
        else -> null
    }

    override suspend fun inChannel(bot: Bot, login: String): ChannelBot? = when (bot) {
        Bot.Supibot -> BotCommandLists.supibotIn(http.getJson("https://supinic.com/api/bot/channel/previousList?username=$login"))
        Bot.PotatBot -> BotCommandLists.potatBotIn(http.getJsonOrNull("https://api.potat.app/channels/$login") ?: PotatChannels())
        Bot.ChronophylosBot -> BotCommandLists.chronophylosBotIn(http.getJson("https://twitch.chronophylos.com/commands.json"), login)
        Bot.Fossabot -> fossabot(login)
        Bot.Moobot -> moobot(login)
        Bot.Nightbot -> nightbot(login)
        Bot.StreamElements -> streamElements(login)
        Bot.Streamlabs -> streamlabs(login)
    }

    private suspend fun streamElements(login: String): ChannelBot? {
        val channel = http.getJsonOrNull<StreamElementsChannel>("https://api.streamelements.com/kappa/v2/channels/$login") ?: return null
        return BotCommandLists.streamElements(http.getJson("https://api.streamelements.com/kappa/v2/bot/commands/${channel.id}/public"))
    }

    private suspend fun fossabot(login: String): ChannelBot? {
        val channel = http.getJsonOrNull<FossabotChannel>("https://api.fossabot.com/v2/cached/channels/by-slug/$login") ?: return null
        return BotCommandLists.fossabot(http.getJson("https://api.fossabot.com/v2/cached/channels/${channel.channel.id}/commands"))
    }

    private suspend fun moobot(login: String): ChannelBot? {
        val meta = http.getJson<MoobotMeta>("https://api.moo.bot/1/channel/meta?name=$login")
        val channel = meta.channel?.takeIf { meta.status?.joined == true } ?: return null
        return BotCommandLists.moobot(http.getJson("https://api.moo.bot/1/channel/public/commands/list?channel=${channel.userid}"))
    }

    private suspend fun nightbot(login: String): ChannelBot? {
        val channel = http.getJsonOrNull<NightbotChannel>("https://api.nightbot.tv/1/channels/t/$login") ?: return null
        return BotCommandLists.nightbot(
            http.getJson("https://api.nightbot.tv/1/commands", headers = mapOf("Nightbot-Channel" to channel.channel.id)),
        )
    }

    private suspend fun streamlabs(login: String): ChannelBot? {
        val user = try {
            http.getJson<StreamlabsUser>("$STREAMLABS/user/$login")
        } catch (e: HttpException) {
            // Streamlabs answers 401 for a name it does not know.
            if (e.code == 401 || e.code == 404) return null else throw e
        }
        if (!http.getJson<StreamlabsCloudbot>("$STREAMLABS/${user.token}/cloudbot/status").enabled) return null
        return BotCommandLists.streamlabs(http.getJson("$STREAMLABS/${user.token}/cloudbot/commands"))
    }

    private companion object {
        const val STREAMLABS = "https://streamlabs.com/api/v6"
    }
}
