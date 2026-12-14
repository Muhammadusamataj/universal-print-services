package app.uprint.android

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock

/**
 * One fair lock per printer: submissions to the same device are serialized so two jobs (in-app or
 * from the Android PrintService, which share this process) can never interleave on the wire.
 */
internal object PrinterQueues {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()

    fun <T> withPrinter(id: String, block: () -> T): T {
        val lock = locks.computeIfAbsent(id) { ReentrantLock(true) }
        lock.lock()
        try { return block() } finally { lock.unlock() }
    }
}
