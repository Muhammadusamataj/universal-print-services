package app.uprint.android

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.usb.*
import androidx.core.content.ContextCompat
import app.uprint.core.*
import java.io.File

/**
 * USB printers (USB printer class 7) through an OTG cable. Printer keys are "usb:VVVV:PPPP" (vendor:product id).
 * Android asks the user once per connection to allow access to the device.
 */
object UsbPrinters {
    private const val ACTION_PERMISSION = "app.uprint.android.USB_PERMISSION"
    private const val PRINTER_CLASS = 7

    data class Found(val key: String, val label: String, val device: UsbDevice)

    fun keyOf(d: UsbDevice) = "usb:%04x:%04x".format(d.vendorId, d.productId)

    private fun printerInterface(d: UsbDevice): UsbInterface? =
        (0 until d.interfaceCount).map { d.getInterface(it) }.firstOrNull { it.interfaceClass == PRINTER_CLASS && bulkOut(it) != null }

    private fun bulkOut(i: UsbInterface): UsbEndpoint? = (0 until i.endpointCount).map { i.getEndpoint(it) }
        .firstOrNull { it.type == UsbConstants.USB_ENDPOINT_XFER_BULK && it.direction == UsbConstants.USB_DIR_OUT }

    fun list(ctx: Context): List<Found> {
        val mgr = ctx.getSystemService(UsbManager::class.java) ?: return emptyList()
        return mgr.deviceList.values.filter { printerInterface(it) != null }.map { d ->
            val name = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { "USB printer" }
            Found(keyOf(d), name, d)
        }
    }

    fun find(ctx: Context, key: String): UsbDevice? = list(ctx).firstOrNull { it.key == key }?.device

    fun hasPermission(ctx: Context, d: UsbDevice) = ctx.getSystemService(UsbManager::class.java)?.hasPermission(d) == true

    /** Shows Android's "Allow access to the USB device?" dialog; [onResult] runs on the main thread. */
    fun requestPermission(ctx: Context, d: UsbDevice, onResult: (Boolean) -> Unit) {
        val mgr = ctx.getSystemService(UsbManager::class.java) ?: return onResult(false)
        if (mgr.hasPermission(d)) return onResult(true)
        val app = ctx.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                runCatching { app.unregisterReceiver(this) }
                onResult(i.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false))
            }
        }
        ContextCompat.registerReceiver(app, receiver, IntentFilter(ACTION_PERMISSION), ContextCompat.RECEIVER_NOT_EXPORTED)
        // Explicit (package-scoped) intent; MUTABLE so the system can add EXTRA_PERMISSION_GRANTED.
        val pi = PendingIntent.getBroadcast(app, 0, Intent(ACTION_PERMISSION).setPackage(app.packageName), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        mgr.requestPermission(d, pi)
    }

    /** IEEE 1284 device ID via the printer-class GET_DEVICE_ID request, e.g. "MFG:HP;MDL:LaserJet 3390;CMD:PJL,PCL,POSTSCRIPT;". */
    fun deviceId(ctx: Context, d: UsbDevice): DeviceId? {
        val mgr = ctx.getSystemService(UsbManager::class.java) ?: return null
        val iface = printerInterface(d) ?: return null
        val conn = mgr.openDevice(d) ?: return null
        return try {
            if (!conn.claimInterface(iface, true)) return null
            val buf = ByteArray(1024)
            val n = conn.controlTransfer(0xA1, 0, 0, (iface.id shl 8) or iface.alternateSetting, buf, buf.size, 3000)
            if (n < 2) return null
            val len = (((buf[0].toInt() and 0xFF) shl 8) or (buf[1].toInt() and 0xFF)).coerceIn(2, n)
            DeviceId.parse(String(buf, 2, len - 2, Charsets.ISO_8859_1))
        } catch (e: Exception) { null } finally { runCatching { conn.releaseInterface(iface) }; conn.close() }
    }

    internal fun open(ctx: Context, key: String): Triple<UsbDeviceConnection, UsbInterface, UsbEndpoint> {
        fun notSent(msg: String): Nothing = throw PrintException(ErrorKind.HOST_UNREACHABLE, msg, delivery = DeliveryState.NOT_SENT)
        val d = find(ctx, key) ?: notSent("USB printer not connected. Plug it in with an OTG cable.")
        val mgr = ctx.getSystemService(UsbManager::class.java)!!
        if (!mgr.hasPermission(d)) notSent("USB access not allowed yet. Open PrintScan Pro, tap the printer and allow USB access.")
        val iface = printerInterface(d) ?: notSent("Device is not a USB printer")
        val ep = bulkOut(iface)!!
        val conn = mgr.openDevice(d) ?: notSent("Cannot open USB printer")
        if (!conn.claimInterface(iface, true)) { conn.close(); notSent("USB printer is busy") }
        return Triple(conn, iface, ep)
    }
}

class UsbPrinterTransport(private val ctx: Context, private val key: String) : Transport {
    override val name = "USB $key"
    override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
        cancel.throwIfCancelled()
        val (conn, iface, ep) = UsbPrinters.open(ctx, key)
        var started = false
        try {
            val buf = ByteArray(16 * 1024); var sent = 0L
            job.inputStream().buffered().use { input ->
                while (true) {
                    cancel.throwIfCancelled()
                    val n = input.read(buf); if (n < 0) break
                    var off = 0
                    while (off < n) {
                        cancel.throwIfCancelled()
                        started = true
                        // Printers pause the bulk pipe while busy (e.g. warming up); a long timeout avoids false failures.
                        val w = conn.bulkTransfer(ep, buf, off, n - off, 30_000)
                        if (w <= 0) throw PrintException(ErrorKind.IO, "USB transfer failed (printer stopped accepting data)")
                        off += w; sent += w; progress(sent)
                    }
                }
            }
        } catch (e: PrintException) {
            if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled", e)
            throw PrintException(e.kind, e.message ?: name, e, if (started) DeliveryState.UNKNOWN else DeliveryState.NOT_SENT)
        } catch (e: Exception) {
            throw PrintException(ErrorKind.IO, "USB: ${e.message}", e, if (started) DeliveryState.UNKNOWN else DeliveryState.NOT_SENT)
        } finally { runCatching { conn.releaseInterface(iface) }; conn.close() }
    }
}
