package io.github.explorew.firetvhome.redirect

import io.github.explorew.firetvhome.redirect.HomeKeyGate.Action.COVER_WINDOW
import io.github.explorew.firetvhome.redirect.HomeKeyGate.Action.NONE
import io.github.explorew.firetvhome.redirect.HomeKeyGate.Action.RETURN_HOME
import io.github.explorew.firetvhome.redirect.HomeKeyGate.Action.WAIT_FOR_WINDOW
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeKeyGateTest {
    private val gate = HomeKeyGate()

    @Test fun directReturnClearsPendingFallbackForTheNextInput() {
        assertEquals(WAIT_FOR_WINDOW, gate.onSignal("homekey", 10))
        gate.reset()
        assertEquals(NONE, gate.onTimeout(100))
        assertEquals(COVER_WINDOW, gate.onWindow(110))
        assertEquals(NONE, gate.onTimeout(200))
    }

    @Test fun inputAloneNeverRedirectsOrExtendsTheCover() {
        assertEquals(COVER_WINDOW, gate.onWindow(10))
        assertEquals(NONE, gate.onWindow(90))
        assertEquals(NONE, gate.onWindow(250))
        assertEquals(NONE, gate.onTimeout(670))
    }

    @Test fun unrelatedDialogsDoNotArmTheRedirect() {
        assertEquals(NONE, gate.onSignal(null, 10))
        assertEquals(NONE, gate.onSignal("recentapps", 20))
        assertEquals(NONE, gate.onSignal("globalactions", 30))
        assertEquals(COVER_WINDOW, gate.onWindow(50))
        assertEquals(NONE, gate.onTimeout(100))
    }

    @Test fun lateHomeSignalUsesTheWindowImmediately() {
        assertEquals(COVER_WINDOW, gate.onWindow(100))
        assertEquals(RETURN_HOME, gate.onSignal("homekey", 625))
        assertEquals(NONE, gate.onWindow(645))
        assertEquals(NONE, gate.onTimeout(715))
    }

    @Test fun earlyHomeSignalUsesTheFirstWindowExactlyOnce() {
        assertEquals(WAIT_FOR_WINDOW, gate.onSignal("homekey", 10))
        assertEquals(RETURN_HOME, gate.onWindow(60))
        assertEquals(NONE, gate.onWindow(80))
        assertEquals(NONE, gate.onTimeout(100))
    }

    @Test fun homeInsideInputsWorksWithoutANewWindow() {
        assertEquals(COVER_WINDOW, gate.onWindow(100))
        assertEquals(WAIT_FOR_WINDOW, gate.onSignal("homekey", 2_100))
        assertEquals(RETURN_HOME, gate.onTimeout(2_100 + HomeKeyGate.WINDOW_WAIT_MS))
        assertEquals(NONE, gate.onTimeout(2_320))
    }

    @Test fun inputAfterHomeCannotReuseItsSignal() {
        assertEquals(WAIT_FOR_WINDOW, gate.onSignal("homekey", 0))
        assertEquals(RETURN_HOME, gate.onTimeout(90))
        assertEquals(NONE, gate.onWindow(125))
        assertEquals(COVER_WINDOW, gate.onWindow(800))
        assertEquals(NONE, gate.onTimeout(1_000))
    }

    @Test fun expiredSignalDoesNotStealInputs() {
        assertEquals(WAIT_FOR_WINDOW, gate.onSignal("homekey", 100))
        assertEquals(NONE, gate.onTimeout(1_101))
        assertEquals(COVER_WINDOW, gate.onWindow(1_102))
        assertEquals(NONE, gate.onTimeout(1_200))
    }

    @Test fun windowBurstDoesNotPostponeHomeOrRestartTheCover() {
        assertEquals(COVER_WINDOW, gate.onWindow(100))
        assertEquals(NONE, gate.onWindow(700))
        assertEquals(WAIT_FOR_WINDOW, gate.onSignal("homekey", 800))
        assertEquals(RETURN_HOME, gate.onTimeout(890))
        assertEquals(NONE, gate.onWindow(900))
    }
}
