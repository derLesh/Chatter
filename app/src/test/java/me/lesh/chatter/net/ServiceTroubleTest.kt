package me.lesh.chatter.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ServiceTroubleTest {
    @Test
    fun aServiceIsToldOfOnceButNotToNobody() = runTest {
        val trouble = ServiceTrouble()
        trouble.report(ServiceTrouble.FFZ)
        val told = mutableListOf<String>()
        backgroundScope.launch { trouble.unreachable.collect { told += it } }
        runCurrent()
        repeat(2) { trouble.report(ServiceTrouble.FFZ) }
        runCurrent()
        assertEquals(listOf(ServiceTrouble.FFZ), told)
    }
}
