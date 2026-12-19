package io.github.explorew.firetvhome.redirect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReturnTest {
    private val pending = UpdateReturn()
    private val exit = 100_000L

    private fun consume(age: Long = 3_000, alreadyLaunched: Boolean = false, allowed: Boolean = true) =
        pending.consume(exit + age, alreadyLaunched) { allowed }

    @Test fun connectedBeforeUpdateBroadcast() {
        assertFalse(consume())
        pending.request(exit)
        assertTrue(consume())
        assertFalse(consume())
    }

    @Test fun broadcastBeforeConnectionReturnsOnce() {
        pending.request(exit)
        assertTrue(consume(age = 6_500))
        pending.request(exit)
        assertFalse(consume())
    }

    @Test fun normalHomeEventWinsTheRace() {
        pending.request(exit)
        assertFalse(consume(alreadyLaunched = true))
        assertFalse(consume())
    }

    @Test fun pauseLockOrPlaybackDoesNotDeferTheLaunch() {
        pending.request(exit)
        assertFalse(consume(allowed = false))
        assertFalse(consume())
    }

    @Test fun staleOrFutureExitDoesNotTriggerALaunch() {
        pending.request(exit)
        assertFalse(consume(age = 15_001))
        pending.request(exit + 4_000)
        assertFalse(consume(age = 3_000))
    }
}
