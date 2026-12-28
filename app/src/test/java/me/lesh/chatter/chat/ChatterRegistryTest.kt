package me.lesh.chatter.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class ChatterRegistryTest {
    @Test
    fun aModNoMoreIsOfferedOnlyThoseWhoWrote() {
        val registry = ChatterRegistry()
        registry.remember("forsen", "writer", "Writer", null)
        registry.setPresent("forsen", mapOf("lurker" to "Lurker"))
        registry.setPresent("xqc", mapOf("lurker" to "Lurker"))
        registry.keepPresentOnly(setOf("xqc"))
        assertEquals(listOf("Writer"), registry.names("forsen"))
        assertEquals(listOf("Lurker"), registry.names("xqc"))
    }
}
