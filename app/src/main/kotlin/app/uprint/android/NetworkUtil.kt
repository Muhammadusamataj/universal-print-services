package app.uprint.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address
import java.net.InetAddress

/**
 * Printers often sit on Wi-Fi without internet (office LAN, a printer's own Wi-Fi Direct network). Android then keeps
 * mobile data as the default network, and connections to 192.168.x.x go out over mobile data and fail.
 * These helpers find the Wi-Fi network and route printing through it.
 */
object NetworkUtil {
    private val lock = Any()
    private var bindCount = 0

    @Suppress("DEPRECATION")
    private fun wifiNetworks(cm: ConnectivityManager): List<Network> =
        cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }

    /** The gateway of the connected Wi-Fi network: on a printer's Wi-Fi Direct network this is the printer itself. */
    fun wifiGateway(ctx: Context): String? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return null
        return wifiNetworks(cm).firstNotNullOfOrNull { n ->
            cm.getLinkProperties(n)?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway?.hostAddress
        }
    }

    /** Wi-Fi network whose subnet contains [host] (only for literal IPv4 addresses; hostnames use the default network). */
    private fun wifiFor(cm: ConnectivityManager, host: String): Network? {
        if (!host.matches(Regex("""\d{1,3}(\.\d{1,3}){3}"""))) return null
        val target = runCatching { InetAddress.getByName(host).address }.getOrNull() ?: return null
        return wifiNetworks(cm).firstOrNull { n ->
            cm.getLinkProperties(n)?.linkAddresses.orEmpty().any { la ->
                val a = la.address.address
                a.size == 4 && sameSubnet(a, target, la.prefixLength)
            }
        }
    }

    internal fun sameSubnet(a: ByteArray, b: ByteArray, prefix: Int): Boolean {
        var bits = prefix
        for (i in 0 until 4) {
            val m = when { bits >= 8 -> 0xFF; bits <= 0 -> 0; else -> (0xFF shl (8 - bits)) and 0xFF }
            if ((a[i].toInt() and m) != (b[i].toInt() and m)) return false
            bits -= 8
        }
        return true
    }

    /**
     * Runs [block] with the app's connections routed through the Wi-Fi network that contains [host], if that network
     * is not already the default. Nested/concurrent calls share the binding.
     */
    fun <T> onPrinterNetwork(ctx: Context, host: String, block: () -> T): T {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return block()
        val wifi = wifiFor(cm, host)
        if (wifi == null || wifi == cm.activeNetwork) return block()
        synchronized(lock) { if (bindCount++ == 0) cm.bindProcessToNetwork(wifi) }
        try { return block() } finally { synchronized(lock) { if (--bindCount == 0) cm.bindProcessToNetwork(null) } }
    }
}
