package app.uprint.android

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

data class Found(val name: String, val host: String, val port: Int, val serviceType: String)

/** mDNS/DNS-SD discovery. Discovery is optional: manual IP entry never depends on it. A found device is NOT automatically print-compatible. */
object Discovery {
    private val TYPES = listOf("_pdl-datastream._tcp.", "_printer._tcp.", "_ipp._tcp.")

    @Suppress("DEPRECATION")
    fun scan(ctx: Context): Flow<Found> = callbackFlow {
        val nsd = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
        val lock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).createMulticastLock("uprint").apply { setReferenceCounted(false); acquire() }
        // The legacy resolveService() rejects concurrent requests (FAILURE_ALREADY_ACTIVE), which silently dropped
        // printers when several answered at once. Queue them and resolve one at a time, retrying a busy failure.
        val pending = Channel<Pair<NsdServiceInfo, String>>(Channel.UNLIMITED)
        launch {
            for ((service, type) in pending) {
                for (attempt in 0 until 3) {
                    val r = resolve(nsd, service)
                    if (r is NsdServiceInfo) { r.host?.hostAddress?.let { trySend(Found(r.serviceName, it, r.port, type)) }; break }
                    if (r != NsdManager.FAILURE_ALREADY_ACTIVE) break
                    kotlinx.coroutines.delay(300)
                }
            }
        }
        val listeners = TYPES.map { type ->
            object : NsdManager.DiscoveryListener {
                override fun onServiceFound(s: NsdServiceInfo) { pending.trySend(s to type) }
                override fun onServiceLost(s: NsdServiceInfo) {}
                override fun onDiscoveryStarted(t: String) {}
                override fun onDiscoveryStopped(t: String) {}
                override fun onStartDiscoveryFailed(t: String, e: Int) {}
                override fun onStopDiscoveryFailed(t: String, e: Int) {}
            }
        }
        TYPES.forEachIndexed { i, t -> runCatching { nsd.discoverServices(t, NsdManager.PROTOCOL_DNS_SD, listeners[i]) } }
        awaitClose { pending.close(); listeners.forEach { runCatching { nsd.stopServiceDiscovery(it) } }; runCatching { lock.release() } }
    }

    /** Returns the resolved service, an NsdManager failure code (Int), or null on timeout. */
    @Suppress("DEPRECATION")
    private suspend fun resolve(nsd: NsdManager, s: NsdServiceInfo): Any? = withTimeoutOrNull(5000) {
        suspendCancellableCoroutine { c ->
            nsd.resolveService(s, object : NsdManager.ResolveListener {
                override fun onResolveFailed(i: NsdServiceInfo, e: Int) { if (c.isActive) c.resume(e) }
                override fun onServiceResolved(i: NsdServiceInfo) { if (c.isActive) c.resume(i) }
            })
        }
    }
}
