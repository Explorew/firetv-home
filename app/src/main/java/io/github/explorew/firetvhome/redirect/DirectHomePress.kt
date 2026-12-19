package io.github.explorew.firetvhome.redirect

/** Only Home reaches this state machine. Times are in the KeyEvent uptime clock. */
internal class DirectHomePress(private val longPressMs: Long) {
    enum class Action { PASS, ARM, CONSUME, SHORT, LONG }

    private var downAt: Long? = null
    private var held = false

    fun down(time: Long, repeat: Boolean, enabled: Boolean): Action {
        if (repeat || downAt == time) return if (downAt == time) Action.CONSUME else Action.PASS
        // A remote may disconnect before sending the previous up event.
        reset()
        if (!enabled) return Action.PASS
        downAt = time
        return Action.ARM
    }

    fun timeout(now: Long, enabled: Boolean): Action {
        val start = downAt ?: return Action.PASS
        if (held || now - start < longPressMs) return Action.CONSUME
        held = true
        return if (enabled) Action.LONG else Action.CONSUME
    }

    fun up(time: Long, eventTime: Long, canceled: Boolean, enabled: Boolean): Action {
        // Never take the second half of a press the system already owns.
        if (time != downAt) return Action.PASS
        val action = when {
            canceled || held || !enabled || eventTime < time -> Action.CONSUME
            eventTime - time >= longPressMs -> Action.LONG
            else -> Action.SHORT
        }
        reset()
        return action
    }

    fun reset() {
        downAt = null
        held = false
    }
}
