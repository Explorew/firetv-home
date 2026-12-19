package io.github.explorew.firetvhome.redirect

import io.github.explorew.firetvhome.redirect.DirectHomePress.Action.*
import org.junit.Assert.assertEquals
import org.junit.Test

class DirectHomePressTest {
    private val press = DirectHomePress(500)

    @Test fun shortPressReturnsImmediatelyOnReleaseOnlyOnce() {
        assertEquals(ARM, press.down(100, false, true))
        assertEquals(SHORT, press.up(100, 239, false, true))
        assertEquals(PASS, press.up(100, 239, false, true))
        assertEquals(PASS, press.timeout(600, true))
    }

    @Test fun disabledDownBelongsToTheSystemEvenIfEnabledBeforeUp() {
        assertEquals(PASS, press.down(100, false, false))
        assertEquals(PASS, press.down(100, true, true))
        assertEquals(PASS, press.up(100, 300, false, true))
    }

    @Test fun longPressConsumesRepeatsAndDoesNotReturnHome() {
        assertEquals(ARM, press.down(100, false, true))
        assertEquals(CONSUME, press.down(100, true, true))
        assertEquals(CONSUME, press.timeout(599, true))
        assertEquals(LONG, press.timeout(600, true))
        assertEquals(CONSUME, press.down(100, true, true))
        assertEquals(CONSUME, press.timeout(700, true))
        assertEquals(CONSUME, press.up(100, 800, false, true))
    }

    @Test fun slowHandlerStillRecognizesHoldOnRelease() {
        press.down(10, false, true)
        assertEquals(LONG, press.up(10, 510, false, true))
        assertEquals(PASS, press.timeout(520, true))
    }

    @Test fun canceledAndPausedPressNeverNavigate() {
        press.down(10, false, true)
        assertEquals(CONSUME, press.up(10, 90, true, true))
        press.down(100, false, true)
        assertEquals(CONSUME, press.up(100, 200, false, false))
        press.down(300, false, true)
        assertEquals(CONSUME, press.timeout(800, false))
        assertEquals(CONSUME, press.up(300, 900, false, true))
    }

    @Test fun lostReleaseAndStaleTimerCannotStealNextPress() {
        press.down(10, false, true)
        assertEquals(ARM, press.down(500, false, true))
        assertEquals(PASS, press.up(10, 511, false, true))
        assertEquals(CONSUME, press.timeout(512, true))
        assertEquals(SHORT, press.up(500, 550, false, true))
    }

    @Test fun reconnectDoesNotAdoptOrphanRepeatsOrReleases() {
        press.down(10, false, true)
        press.reset()
        assertEquals(PASS, press.down(10, true, true))
        assertEquals(PASS, press.up(10, 50, false, true))
        assertEquals(PASS, press.timeout(600, true))
    }

    @Test fun rapidTapsAreIndependent() {
        for (t in listOf(10L, 130L, 245L)) {
            assertEquals(ARM, press.down(t, false, true))
            assertEquals(SHORT, press.up(t, t + 90, false, true))
        }
    }
}
