package io.github.explorew.firetvhome.redirect

import io.github.explorew.firetvhome.redirect.HomeRecovery.Result
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRecoveryTest {
    private var allowed = true
    private var listed = true
    private var connected = false
    private var elapsed = 0L
    private val writes = mutableListOf<Boolean>()

    private fun run(rejectWrite: Int = 0, tick: (Long) -> Unit = {}) = runBlocking {
        HomeRecovery(
            allowed = { allowed },
            listed = { listed },
            connected = { connected },
            write = { on ->
                writes += on
                val ok = rejectWrite != writes.size
                if (ok) listed = on
                ok
            },
            sleep = { ms -> elapsed += ms; tick(elapsed) },
        ).run()
    }

    @Test fun healthyServiceIsNeverToggled() {
        connected = true
        assertEquals(Result.CONNECTED, run())
        assertEquals(0L, elapsed)
        assertTrue(writes.isEmpty())
    }

    @Test fun missingEntryIsRestoredAndVerified() {
        listed = false
        assertEquals(Result.CONNECTED, run { connected = it >= 750 })
        assertEquals(listOf(true), writes)
        assertEquals(750L, elapsed)
    }

    @Test fun slowStartupFinishesUndisturbed() {
        assertEquals(Result.CONNECTED, run { connected = it >= 3_000 })
        assertTrue(writes.isEmpty())
    }

    @Test fun stalledBindingGetsOneRetryAndChecksTheCallback() {
        assertEquals(Result.CONNECTED, run { connected = it >= 4_000 })
        assertEquals(listOf(false, true), writes)
    }

    @Test fun listedAloneNeverMeansSuccess() {
        listed = false
        assertEquals(Result.PENDING, run())
        assertEquals(listOf(true, false, true), writes)
        assertEquals(6_400L, elapsed)
    }

    @Test fun systemRevocationStopsFurtherWrites() {
        assertEquals(Result.REVOKED, run { listed = false })
        assertTrue(writes.isEmpty())
    }

    @Test fun rejectedWritesAreReported() {
        listed = false
        assertEquals(Result.REJECTED, run(rejectWrite = 1))
        assertEquals(listOf(true), writes)
    }

    @Test fun failedRestoreIsNotReportedAsPending() {
        assertEquals(Result.REJECTED, run(rejectWrite = 2))
        assertEquals(listOf(false, true), writes)
    }

    @Test fun pauseBeforeOrDuringStartupPreventsRepair() {
        allowed = false
        listed = false
        assertEquals(Result.STOPPED, run())
        allowed = true
        listed = true
        assertEquals(Result.STOPPED, run { allowed = false })
        assertTrue(writes.isEmpty())
    }

    @Test fun cancellationDuringRebindStillRestoresTheOriginalEntry() {
        val error = runCatching {
            run { if (!listed) throw CancellationException("activity destroyed") }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(listed)
        assertEquals(listOf(false, true), writes)
    }
}
