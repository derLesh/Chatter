package me.lesh.chatter.emotes

enum class EmoteProvider { Twitch, SevenTv, Bttv, Ffz }

/** The provider's name for messages and cards. Product names, not translated. */
val EmoteProvider.label: String
    get() = when (this) {
        EmoteProvider.Twitch -> "Twitch"
        EmoteProvider.SevenTv -> "7TV"
        EmoteProvider.Bttv -> "BetterTTV"
        EmoteProvider.Ffz -> "FrankerFaceZ"
    }

data class Emote(
    val name: String,
    val id: String,
    val url: String,
    val provider: EmoteProvider,
    /** width / height, to size the placeholder before the image loads. */
    val aspectRatio: Float = 1f,
    /** False if the provider does not report the size (BTTV); it is measured once loaded. */
    val sizeKnown: Boolean = true,
    /** Drawn on top of the previous emote instead of next to it. */
    val zeroWidth: Boolean = false,
    /** Channel emote rather than a global one. */
    val isChannel: Boolean = false,
    /** Twitch id of the channel a Twitch emote belongs to; null for Twitch's own and other providers. */
    val ownerId: String? = null,
    /** 7TV emote not approved for public listing. */
    val unlisted: Boolean = false,
    /** Creator or uploader, if the provider reports one. */
    val author: String? = null,
    /** FFZ's effect flags for an emote that changes the emote before it instead of showing itself; see [FfzEffects]. */
    val modifier: Int = 0,
    /** 7TV and BTTV say whether an emote moves; false too while unknown, and always for the other providers. */
    val animated: Boolean = false,
) {
    /** Largest size, for the emote card. */
    val largeUrl: String
        get() = when (provider) {
            EmoteProvider.Twitch -> url.replace("/2.0", "/3.0")
            EmoteProvider.SevenTv -> url.replace("/2x.webp", "/4x.webp")
            EmoteProvider.Bttv -> url.replace("/2x.webp", "/3x.webp")
            EmoteProvider.Ffz -> url.replace(Regex("/[12]$"), "/4")
        }

    /**
     * Smallest size, for saving data: a quarter of the pixels of [url], slightly soft on sharp
     * screens.
     */
    val smallUrl: String
        get() = when (provider) {
            EmoteProvider.Twitch -> url.replace("/2.0", "/1.0")
            EmoteProvider.SevenTv -> url.replace("/2x.webp", "/1x.webp")
            EmoteProvider.Bttv -> url.replace("/2x.webp", "/1x.webp")
            EmoteProvider.Ffz -> url.replace(Regex("/[24]$"), "/1")
        }

    /**
     * The provider's still file of [address], which is [url], [smallUrl] or [largeUrl], or null if there
     * is none or the emote is not known to move. Only for loading: links keep the ordinary address.
     */
    fun stillOf(address: String): String? = when (provider) {
        EmoteProvider.Twitch -> when {
            isCheermote -> address.replace("/animated/", "/static/").replace(".gif", ".png")
            // Those with a plain number are from before Twitch had animated emotes.
            id.startsWith("emotesv2_") -> address.replace("/default/", "/static/")
            else -> null
        }
        // Both answer 404 for an emote that does not move.
        EmoteProvider.SevenTv -> if (animated) address.replace("x.webp", "x_static.webp") else null
        EmoteProvider.Bttv -> if (animated) address.replace(Regex("/(?=[123]x\\.webp$)"), "/static/") else null
        EmoteProvider.Ffz -> address.replace("/animated/", "/")
    }.takeIf { it != address }

    private val isCheermote get() = "/animated/" in url

    /** The emote's page on the provider's website; Twitch has none. */
    val pageUrl: String?
        get() = when (provider) {
            EmoteProvider.Twitch -> null
            EmoteProvider.SevenTv -> "https://7tv.app/emotes/$id"
            EmoteProvider.Bttv -> "https://betterttv.com/emotes/$id"
            EmoteProvider.Ffz -> "https://www.frankerfacez.com/emoticon/$id"
        }
}

fun twitchEmoteUrl(id: String) = "https://static-cdn.jtvnw.net/emoticons/v2/$id/default/dark/2.0"

/**
 * FFZ's effect emotes: "Kappa ffzX" draws Kappa mirrored. The flags are FFZ's `modifier_flags`; only
 * those of the effects everyone has are drawn, the others come with FFZ's paid tier.
 */
object FfzEffects {
    const val FLIP_X = 2
    const val FLIP_Y = 4
    /** Twice as wide. */
    const val GROW_X = 8
    /** Grey, dark and harsh. */
    const val CURSED = 16384

    fun of(modifiers: List<Emote>): Int = modifiers.fold(0) { flags, e -> flags or e.modifier } and (FLIP_X or FLIP_Y or GROW_X or CURSED)
}
