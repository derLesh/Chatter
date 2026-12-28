package me.lesh.chatter.net

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkLossTest {
    private var reported = 0

    private fun TestScope.networkLoss() = NetworkLoss(backgroundScope) { reported++ }

    private fun TestScope.pass(ms: Long) {
        advanceTimeBy(ms)
        runCurrent()
    }

    @Test
    fun aLossWithoutAnotherNetworkIsReportedOnce() = runTest {
        networkLoss().lost()
        pass(NetworkLoss.TAKEOVER_MS - 1)
        assertEquals(0, reported)
        pass(1)
        assertEquals(1, reported)
        pass(60_000)
        assertEquals(1, reported)
    }

    @Test
    fun mobileDataTakingOverFromWifiIsNoLoss() = runTest {
        val loss = networkLoss()
        loss.lost()
        pass(300)
        loss.available()
        pass(60_000)
        assertEquals(0, reported)
    }

    /** Flight mode ends Wi-Fi first and mobile data a moment later. */
    @Test
    fun losingTheNetworkThatTookOverIsReported() = runTest {
        val loss = networkLoss()
        loss.lost()
        pass(100)
        loss.available()
        pass(200)
        loss.lost()
        pass(NetworkLoss.TAKEOVER_MS)
        assertEquals(1, reported)
    }
}
