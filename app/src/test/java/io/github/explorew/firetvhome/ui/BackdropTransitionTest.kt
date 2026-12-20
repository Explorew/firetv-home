package io.github.explorew.firetvhome.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackdropTransitionTest {
    @Test fun staleReadyImageNeverStartsDuringASlowFinalLoad() = waitForFinal("D")

    @Test fun finalFailureStillClearsThePreviousMovie() = waitForFinal(null)

    private fun waitForFinal(final: String?) = runBlocking {
        withTimeout(4000) {
            val started = CompletableDeferred<Unit>()
            val waiting = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val finished = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            flow {
                emit("B")
                started.await()
                emit("C")
                waiting.await()
                emit("D")
            }.fadeLatestBackdrop(load = { source ->
                when (source) {
                    "C" -> {
                        waiting.complete(Unit)
                        source
                    }
                    "D" -> {
                        release.complete(Unit)
                        finished.await()
                        final
                    }
                    else -> source
                }
            }) { image ->
                events.add("start $image")
                if (image == "B") {
                    started.complete(Unit)
                    release.await()
                    finished.complete(Unit)
                }
                events.add("end $image")
            }
            assertEquals(listOf("start B", "end B", "start $final", "end $final"), events)
        }
    }

    @Test fun obsoleteLoadIsCancelledAndNewestResultWaitsForTheCurrentFade() = runBlocking {
        withTimeout(4000) {
            val started = CompletableDeferred<Unit>()
            val first = CompletableDeferred<Unit>()
            val release = CompletableDeferred<Unit>()
            val events = mutableListOf<String>()
            flow {
                emit(1)
                first.await()
                emit(2)
                started.await()
                emit(3)
            }.fadeLatestBackdrop(load = { source ->
                if (source == 2) {
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        events.add("cancel 2")
                    }
                }
                if (source == 3) release.complete(Unit)
                source
            }) { image ->
                events.add("start $image")
                first.complete(Unit)
                release.await()
                events.add("end $image")
            }
            assertEquals(listOf("start 1", "cancel 2", "end 1", "start 3", "end 3"), events)
        }
    }

    @Test fun leavingTheScreenCancelsEvenAnActiveFade() = runBlocking {
        withTimeout(4000) {
            val started = CompletableDeferred<Unit>()
            var cleanedUp = false
            val screen = launch {
                flowOf("A").fadeLatestBackdrop(load = { it }) {
                    started.complete(Unit)
                    try {
                        awaitCancellation()
                    } finally {
                        cleanedUp = true
                    }
                }
            }
            started.await()
            screen.cancelAndJoin()
            assertTrue(cleanedUp)
        }
    }
}
