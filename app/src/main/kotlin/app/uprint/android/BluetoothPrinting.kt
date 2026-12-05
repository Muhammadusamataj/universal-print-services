package app.uprint.android

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import app.uprint.core.*
import java.io.File
import java.util.UUID

/**
 * Bluetooth "serial port" (SPP/RFCOMM) printing: sends the same PCL/PostScript stream as RAW printing.
 * Works only with printers that accept PCL or PostScript over Bluetooth serial; most Bluetooth receipt/label printers use
 * other languages (ESC/POS, ZPL) and are not supported. The printer must be paired in Android Bluetooth settings first.
 */
object BluetoothPrinters {
    val SPP: UUID = UUID.fromString("00001101-0000-1000-8000-00805F9B34FB")

    data class Paired(val mac: String, val name: String, val looksLikePrinter: Boolean)

    /** Android 12+ needs the runtime BLUETOOTH_CONNECT permission; older versions only the install-time BLUETOOTH one. */
    fun hasPermission(ctx: Context) = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
        ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    fun paired(ctx: Context): List<Paired> {
        if (!hasPermission(ctx)) return emptyList()
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: return emptyList()
        return runCatching { adapter.bondedDevices.orEmpty() }.getOrDefault(emptySet()).map { d ->
            val printer = d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.IMAGING
            Paired(d.address, runCatching { d.name }.getOrNull() ?: d.address, printer)
        }.sortedByDescending { it.looksLikePrinter }
    }
}

class BluetoothPrinterTransport(private val ctx: Context, private val mac: String) : Transport {
    override val name = "Bluetooth $mac"

    @SuppressLint("MissingPermission")
    override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
        fun notSent(msg: String, e: Throwable? = null): Nothing = throw PrintException(ErrorKind.HOST_UNREACHABLE, msg, e, DeliveryState.NOT_SENT)
        cancel.throwIfCancelled()
        if (!BluetoothPrinters.hasPermission(ctx)) notSent("Bluetooth permission not granted. Open PrintScan Pro and allow Nearby devices.")
        val adapter = ctx.getSystemService(BluetoothManager::class.java)?.adapter ?: notSent("This phone has no Bluetooth")
        if (!adapter.isEnabled) notSent("Bluetooth is off")
        val device = runCatching { adapter.getRemoteDevice(mac) }.getOrElse { notSent("Invalid Bluetooth address", it) }
        val socket = runCatching { device.createRfcommSocketToServiceRecord(BluetoothPrinters.SPP) }.getOrElse { notSent("Cannot open Bluetooth connection", it) }
        val unhook = cancel.onCancel { runCatching { socket.close() } }
        var started = false
        try {
            runCatching { adapter.cancelDiscovery() }
            try { socket.connect() } catch (e: Exception) {
                if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled", e)
                notSent("Printer did not accept a Bluetooth connection (is it on, paired and in range?)", e)
            }
            val out = socket.outputStream
            val buf = ByteArray(4096); var sent = 0L
            job.inputStream().buffered().use { input ->
                while (true) {
                    cancel.throwIfCancelled()
                    val n = input.read(buf); if (n < 0) break
                    started = true
                    out.write(buf, 0, n); sent += n; progress(sent)
                }
            }
            out.flush()
            Thread.sleep(1500) // let the radio drain before closing; there is no acknowledgement in SPP
        } catch (e: PrintException) { throw e
        } catch (e: Exception) {
            if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled", e)
            throw PrintException(ErrorKind.IO, "Bluetooth: ${e.message}", e, if (started) DeliveryState.UNKNOWN else DeliveryState.NOT_SENT)
        } finally { unhook(); runCatching { socket.close() } }
    }
}
