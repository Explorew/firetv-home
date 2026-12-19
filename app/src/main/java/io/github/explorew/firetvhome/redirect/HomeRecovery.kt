package io.github.explorew.firetvhome.redirect

import kotlinx.coroutines.delay

/** A single bounded attempt, shared by Settings, resume, boot and package replacement. */
internal class HomeRecovery(
    private val allowed: () -> Boolean,
    private val listed: () -> Boolean,
    private val connected: () -> Boolean,
    private val write: (Boolean) -> Boolean,
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    enum class Result { CONNECTED, PENDING, REVOKED, REJECTED, STOPPED }

    suspend fun run(): Result {
        if (!allowed()) return Result.STOPPED
        if (connected()) return Result.CONNECTED
        if (!listed() && !write(true)) return Result.REJECTED

        // The OS may still be binding. Toggling now can interrupt a healthy startup.
        val first = awaitConnection()
        if (first != Result.PENDING) return first

        // Only touch our service, once. If the activity is destroyed during the
        // delay, the synchronous finally still restores the entry we removed.
        if (!write(false)) return Result.REJECTED
        val restored: Boolean
        try {
            sleep(400)
        } finally {
            restored = write(true)
        }
        if (!restored) return Result.REJECTED
        return awaitConnection()
    }

    private suspend fun awaitConnection(): Result {
        repeat(12) {
            sleep(250)
            if (!allowed()) return Result.STOPPED
            if (!listed()) return Result.REVOKED
            if (connected()) return Result.CONNECTED
        }
        return Result.PENDING
    }
}
