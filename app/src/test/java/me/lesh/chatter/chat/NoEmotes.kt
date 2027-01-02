package me.lesh.chatter.chat

import me.lesh.chatter.emotes.Emote

object NoEmotes : EmoteSource {
    override fun lookup(channelId: String?, word: String): Emote? = null
    override fun lookupOwnTwitch(channelId: String?, word: String): Emote? = null
}
