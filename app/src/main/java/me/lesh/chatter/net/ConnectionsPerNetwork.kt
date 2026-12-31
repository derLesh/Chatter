package me.lesh.chatter.net

import okhttp3.Dns
import okhttp3.Interceptor
import okhttp3.Response

/**
 * Sends no new request over a connection from before a network switch. A network that dies tells
 * nobody, and a request on a connection opened there waits until it times out.
 *
 * What already runs is left alone: after a switch the old network often works for a while.
 * `ConnectionPool.evictAll` leaves it alone too, but then further requests join it on HTTP/2.
 */
class ConnectionsPerNetwork : Interceptor {
    /** OkHttp shares a connection only between requests with the same [Dns] object. */
    private class NetworkDns : Dns by Dns.SYSTEM

    @Volatile private var dns = NetworkDns()

    /** Android's handle of the default network, null while there is none. */
    private var network: Long? = null

    @Synchronized
    fun setNetwork(network: Long?) {
        if (this.network != null && network != this.network) dns = NetworkDns()
        this.network = network
    }

    override fun intercept(chain: Interceptor.Chain): Response = chain.withDns(dns).proceed(chain.request())
}
