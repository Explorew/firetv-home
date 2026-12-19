package io.github.explorew.firetvhome.redirect

/**
 * Some Fire TVs use a single activity for both Home and Inputs. The system
 * closes dialogs with reason "homekey" only for Home. A window event or the
 * short fallback may use that signal once, whichever arrives first.
 */
internal class HomeKeyGate {
    private var pressedAt: Long? = null

    fun arm(reason: String?, now: Long): Boolean {
        if (reason != "homekey") return false
        pressedAt = now
        return true
    }

    fun consume(now: Long): Boolean {
        val at = pressedAt ?: return false
        pressedAt = null
        return now - at in 0..1_000L
    }
}
