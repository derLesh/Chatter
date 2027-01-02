package me.lesh.chatter.chat

import me.lesh.chatter.stats.TalkedTo
import me.lesh.chatter.stats.UsedEmote

/** For tests that never look at Chatter's own lines; one that does overrides those it looks at. */
object NoNotices : ChatNotices {
    override fun chatCleared() = ""
    override fun timeout(name: String, seconds: Int) = ""
    override fun ban(name: String) = ""
    override fun notConfirmed() = ""
    override fun messagesMissing() = ""
    override fun messagesMaybeMissing() = ""
    override fun chatNotOpened(channel: String) = ""
    override fun nicknameInCommand(nickname: String, logins: List<String>) = ""
}

object NoStats : ChatStats {
    override fun countReceived(channel: String) = Unit
    override fun countMention(by: TalkedTo?) = Unit
    override fun countSent(channel: String, emotes: Collection<UsedEmote>, people: Collection<TalkedTo>, at: Long) = Unit
}
