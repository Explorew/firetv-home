package io.github.explorew.firetvhome.redirect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeKeyGateTest {
    private val gate = HomeKeyGate()

    @Test fun inputsUsesTheHomeWindowWithoutAHomePress() {
        assertFalse(gate.consume(10))
        assertFalse(gate.consume(90))
        assertFalse(gate.consume(250))
    }

    @Test fun otherSystemDialogsDoNotArmTheRedirect() {
        assertFalse(gate.arm(null, 10))
        assertFalse(gate.arm("recentapps", 20))
        assertFalse(gate.arm("globalactions", 30))
        assertFalse(gate.consume(50))
    }

    @Test fun homeEventWinsAndImmediateInputIsLeftAlone() {
        assertTrue(gate.arm("homekey", 10))
        assertTrue(gate.consume(110))
        assertFalse(gate.consume(140))
        assertFalse(gate.consume(330))
    }

    @Test fun homeInsideInputsWorksWithoutANewWindow() {
        assertTrue(gate.arm("homekey", 10))
        assertTrue(gate.consume(330))
        assertFalse(gate.consume(400))
        assertTrue(gate.arm("homekey", 1_200))
        assertTrue(gate.consume(1_300))
    }

    @Test fun expiredSignalDoesNotStealInputs() {
        assertTrue(gate.arm("homekey", 100))
        assertFalse(gate.consume(1_101))
    }
}
