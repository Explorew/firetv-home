package io.github.explorew.firetvhome.redirect

/**
 * The package-replaced broadcast and service connection can arrive in either order.
 * Owned by the main thread. No timer, disk state or retry on a later reconnection.
 */
internal class UpdateReturn {
    private var pendingExitAt: Long? = null
    private var lastExitAt = 0L

    fun request(exitAt: Long) {
        if (exitAt <= lastExitAt) return
        lastExitAt = exitAt
        pendingExitAt = exitAt
    }

    fun consume(now: Long, alreadyLaunched: Boolean, canReturn: () -> Boolean): Boolean {
        val exitAt = pendingExitAt ?: return false
        pendingExitAt = null
        return !alreadyLaunched && now - exitAt in 0L..15_000L && canReturn()
    }
}
