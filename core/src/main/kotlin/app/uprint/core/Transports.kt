package app.uprint.core

import java.io.File
import java.io.IOException
import java.net.*

interface Transport {
    val name: String
    fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit = {})
}

internal fun mapIo(e: Throwable, what: String): PrintException = when (e) {
    is PrintException -> e
    is ConnectException -> PrintException(ErrorKind.CONNECTION_REFUSED, "$what: connection refused (is this port enabled on the printer?)", e)
    is SocketTimeoutException -> PrintException(ErrorKind.TIMEOUT, "$what: timed out", e)
    is NoRouteToHostException, is UnknownHostException -> PrintException(ErrorKind.HOST_UNREACHABLE, "$what: printer not reachable (check Wi-Fi/IP)", e)
    else -> PrintException(ErrorKind.IO, "$what: ${e.message ?: e.javaClass.simpleName}", e)
}

/** Socket ownership includes cancellation unregistration and a whole-transfer deadline. */
private class Connection(host: String, port: Int, timeoutMs: Int, deadlineMs: Long, cancel: CancellationToken) : java.io.Closeable {
    val socket = Socket()
    private val unhook = cancel.onCancel { runCatching { socket.close() } }
    @Volatile var expired = false
    private val deadline = deadlines.schedule({ expired = true; runCatching { socket.close() } }, deadlineMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    init {
        try {
            cancel.throwIfCancelled()
            socket.connect(InetSocketAddress(host, port), timeoutMs)
            socket.tcpNoDelay = true
        } catch (e: Exception) {
            close()
            if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled", e)
            val mapped = mapIo(e, "Connect $host:$port")
            throw PrintException(mapped.kind, mapped.message ?: "Connect failed", e, DeliveryState.NOT_SENT)
        }
    }
    override fun close() { deadline.cancel(false); unhook(); runCatching { socket.close() } }
    companion object {
        val deadlines = java.util.concurrent.ScheduledThreadPoolExecutor(1) { r -> Thread(r, "print-deadline").apply { isDaemon = true } }.apply { removeOnCancelPolicy = true }
    }
}

/** Raw "JetDirect" socket printing (TCP 9100). Streams the spooled job and waits briefly for the printer to close. */
class RawTcpTransport(private val host: String, private val port: Int = 9100, private val connectTimeoutMs: Int = 5000, private val drainMs: Int = 4000, private val transferTimeoutMs: Long = 120000) : Transport {
    override val name = "RAW $host:$port"
    override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
        var documentWriteStarted = false
        try {
            cancel.throwIfCancelled()
            Connection(host, port, connectTimeoutMs, transferTimeoutMs, cancel).use { connection ->
                val s = connection.socket
                var sent = 0L
                job.inputStream().buffered().use { ins ->
                    val out = s.getOutputStream(); val buf = ByteArray(32 * 1024)
                    while (true) {
                        val n = ins.read(buf); if (n < 0) break
                        cancel.throwIfCancelled()
                        documentWriteStarted = true // set BEFORE write: a failing write can transmit a prefix
                        out.write(buf, 0, n); sent += n; progress(sent)
                        cancel.throwIfCancelled()
                    }
                    out.flush()
                }
                runCatching { s.shutdownOutput() }
                s.soTimeout = drainMs
                try { while (s.getInputStream().read() >= 0) { cancel.throwIfCancelled() } }
                catch (_: SocketTimeoutException) { /* RAW has no acceptance acknowledgement. */ }
                cancel.throwIfCancelled()
                if (connection.expired) throw PrintException(ErrorKind.TIMEOUT, "Transfer deadline exceeded")
            }
        } catch (e: Exception) {
            if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled", e)
            val mapped = mapIo(e, name)
            throw PrintException(mapped.kind, mapped.message ?: name, e,
                if (documentWriteStarted) DeliveryState.UNKNOWN else DeliveryState.NOT_SENT)
        }
    }
}

/** LPR/LPD client, RFC 1179. Note: Android apps cannot bind privileged source ports 721-731; most printers do not enforce this. */
class LpdTransport(private val host: String, private val port: Int = 515, private val queue: String = "raw", private val user: String = "uprint", private val connectTimeoutMs: Int = 5000, private val ioTimeoutMs: Int = 15000, private val transferTimeoutMs: Long = 120000) : Transport {
    override val name = "LPD $host:$port/$queue"
    private var counter = 0
    override fun send(job: File, jobName: String, cancel: CancellationToken, progress: (Long) -> Unit) {
        require(queue.matches(Regex("[A-Za-z0-9_.-]{1,127}"))) { "Invalid LPD queue" }
        require(user.matches(Regex("[A-Za-z0-9_.-]{1,64}"))) { "Invalid LPD user" }
        var documentWriteStarted = false
        try {
            cancel.throwIfCancelled()
            Connection(host, port, connectTimeoutMs, transferTimeoutMs, cancel).use { connection ->
                val s = connection.socket
                s.soTimeout = ioTimeoutMs
                val out = s.getOutputStream(); val inp = s.getInputStream()
                fun ack(step: String) {
                    val b = inp.read()
                    if (b < 0) throw PrintException(ErrorKind.PROTOCOL_REJECTED, "$name: connection closed during $step")
                    if (b != 0) throw PrintException(ErrorKind.PROTOCOL_REJECTED, "$name: printer rejected $step (code $b)")
                }
                val num = String.format(java.util.Locale.US, "%03d", Math.floorMod(counter++ + (System.nanoTime() % 1000).toInt(), 1000))
                val me = "android"
                val cleanName = jobName.filter { it.code in 33..126 }.take(30).ifEmpty { "job" }
                val df = "dfA$num$me"; val cf = "cfA$num$me"
                val control = "H$me\nP$user\nJ$cleanName\nN$cleanName\nl$df\nU$df\n".toByteArray(Charsets.US_ASCII)
                out.write("\u0002$queue\n".toByteArray()); out.flush(); ack("queue selection")
                out.write("\u0002${control.size} $cf\n".toByteArray()); out.flush(); ack("control file header")
                out.write(control); out.write(0); out.flush(); ack("control file")
                out.write("\u0003${job.length()} $df\n".toByteArray()); out.flush(); ack("data file header")
                var sent = 0L
                job.inputStream().buffered().use { ins ->
                    val buf = ByteArray(32 * 1024)
                    while (true) { cancel.throwIfCancelled(); val n = ins.read(buf); if (n < 0) break; documentWriteStarted = true; out.write(buf, 0, n); sent += n; progress(sent); cancel.throwIfCancelled() }
                }
                out.write(0); out.flush(); ack("data file")
            }
        } catch (e: Exception) {
            if (cancel.isCancelled) throw PrintException(ErrorKind.CANCELLED, "Job cancelled", e)
            val mapped = mapIo(e, name)
            throw PrintException(mapped.kind, mapped.message ?: name, e,
                if (documentWriteStarted) DeliveryState.UNKNOWN else DeliveryState.NOT_SENT)
        }
    }
}
