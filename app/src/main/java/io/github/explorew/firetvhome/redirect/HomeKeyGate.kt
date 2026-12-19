package io.github.explorew.firetvhome.redirect

/**
 * Inputs and Home share a window. Only a system Home signal authorizes a
 * redirect. Either event can arrive first, and a tab change can reuse the
 * window without a new accessibility event.
 */
internal class HomeKeyGate {
    enum class Action { NONE, COVER_WINDOW, WAIT_FOR_WINDOW, RETURN_HOME }

    private var windowAt: Long? = null
    private var signalAt: Long? = null
    private var returnedAt: Long? = null

    fun reset() {
        windowAt = null
        signalAt = null
        returnedAt = null
    }

    fun onSignal(reason: String?, now: Long): Action {
        if (reason != "homekey") return Action.NONE
        if (windowAt.recent(now, INPUT_COVER_MS)) return takeHome(now)
        if (signalAt.recent(now, SIGNAL_EXPIRY_MS)) return Action.NONE
        signalAt = now
        return Action.WAIT_FOR_WINDOW
    }

    fun onWindow(now: Long): Action {
        if (signalAt.recent(now, SIGNAL_EXPIRY_MS)) return takeHome(now)
        // A burst of events must neither prolong the blank frame on Inputs
        // nor put it back after we have already launched Home.
        if (windowAt.recent(now, INPUT_COVER_MS) || returnedAt.recent(now, 400L)) return Action.NONE
        windowAt = now
        return Action.COVER_WINDOW
    }

    fun onTimeout(now: Long): Action =
        if (signalAt.recent(now, SIGNAL_EXPIRY_MS)) takeHome(now) else Action.NONE

    private fun takeHome(now: Long): Action {
        windowAt = null
        signalAt = null
        returnedAt = now
        return Action.RETURN_HOME
    }

    private fun Long?.recent(now: Long, limit: Long) = this != null && now - this in 0L..limit

    companion object {
        // The stock Home notification may lag the window by about half a second.
        const val INPUT_COVER_MS = 650L
        const val WINDOW_WAIT_MS = 90L
        private const val SIGNAL_EXPIRY_MS = 1_000L
    }
}
