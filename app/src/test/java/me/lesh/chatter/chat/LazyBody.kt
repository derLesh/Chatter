package me.lesh.chatter.chat

import me.lesh.chatter.badges.Badge

/** A body from one lambda per part. */
internal fun MessageBody.Companion.lazily(
    segments: () -> List<Segment>,
    badges: () -> List<Badge>,
    worthKeeping: () -> Boolean = { false },
) = from(object : MessageBody.Source {
    override fun segments() = segments()
    override fun badges() = badges()
    override fun worthKeeping() = worthKeeping()
})
