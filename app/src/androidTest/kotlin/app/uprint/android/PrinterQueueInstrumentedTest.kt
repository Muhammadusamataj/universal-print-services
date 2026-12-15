package app.uprint.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Proves per-printer serialization: concurrent submissions to one printer never overlap. */
@RunWith(AndroidJUnit4::class)
class PrinterQueueInstrumentedTest {
    @Test(timeout = 20_000)
    fun submissionsToTheSamePrinterNeverOverlap() {
        val active = AtomicInteger(0)
        val maxActive = AtomicInteger(0)
        val threads = (1..4).map {
            Thread {
                repeat(25) {
                    PrinterQueues.withPrinter("printer-1") {
                        val now = active.incrementAndGet()
                        maxActive.updateAndGet { m -> maxOf(m, now) }
                        Thread.sleep(1)
                        active.decrementAndGet()
                    }
                }
            }
        }
        threads.forEach { it.start() }
        threads.forEach { it.join() }
        assertEquals(1, maxActive.get())
    }
}
