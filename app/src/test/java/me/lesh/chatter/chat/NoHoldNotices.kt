package me.lesh.chatter.chat

/** For tests that build the whole chat but never see a held message of the user's. */
object NoHoldNotices : OwnHoldNotices {
    override fun allowed() = ""
    override fun denied() = ""
}
