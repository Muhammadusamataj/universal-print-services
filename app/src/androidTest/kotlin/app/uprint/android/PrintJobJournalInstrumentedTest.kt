package app.uprint.android

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.uprint.core.PrinterEndpoint
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Exercises the crash-safe journal on real DataStore: transitions and stale-job recovery. */
@RunWith(AndroidJUnit4::class)
class PrintJobJournalInstrumentedTest {
    @Test
    fun recordsTransitionsAndMarksAStaleJobUnknown() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        val journal = PrintJobJournal(ctx)
        val printer = SavedPrinter(
            PrinterEndpoint(id = "journal-test", name = "Journal Test", host = "127.0.0.1"),
            null,
            "generic-pcl5",
        )
        runBlocking {
            journal.acknowledgeUnknown()
            val id = journal.start(printer, "journal-test.pdf", 2, 1)
            assertEquals(JournalEntry.State.RUNNING, journal.flow.first().first { it.id == id }.state)

            journal.update(id, JournalEntry.State.ACCEPTED, "IPP pending")
            assertEquals(JournalEntry.State.ACCEPTED, journal.flow.first().first { it.id == id }.state)

            journal.update(id, JournalEntry.State.PRINTED, "IPP completed")
            assertEquals(JournalEntry.State.PRINTED, journal.flow.first().first { it.id == id }.state)

            // A job still RUNNING after a process restart is unconfirmed, never silently retried.
            val stale = journal.start(printer, "stale.pdf", 1, 1)
            journal.markStaleUnknown()
            assertEquals(JournalEntry.State.UNKNOWN, journal.flow.first().first { it.id == stale }.state)
            journal.acknowledgeUnknown()
        }
    }
}
