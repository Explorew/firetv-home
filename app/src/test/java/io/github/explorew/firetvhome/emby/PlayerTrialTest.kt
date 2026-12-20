package io.github.explorew.firetvhome.emby

import org.junit.Assert.*
import org.junit.Test

class PlayerTrialTest {
    private val playing = """{"UserId":"me","DeviceId":"one","Id":"dst","SupportsRemoteControl":true,
        "PlayableMediaTypes":["Video"],"SupportedCommands":["PlayMediaSource"],
        "NowPlayingItem":{"Id":"movie"},"PlayState":{"PositionTicks":700000000,"MediaSourceId":"a"}}"""
    private val idle = playing.replace("""{"Id":"movie"}""", "{}")
    private var sessions = "[]"
    private val posts = mutableListOf<Map<String, String>>()
    private var account = "me"
    private val trial = PlayerTrial({ account }, { "local" }) { path, query, body ->
        when (path) {
            "Sessions" -> {
                assertEquals(mapOf("ControllableByUserId" to account), query)
                sessions
            }
            "Users/me/Items/movie" -> """{"Id":"movie","Type":"Movie","RunTimeTicks":99999999999,
                "UserData":{"PlaybackPositionTicks":700000000},"MediaSources":[{"Id":"a"},{"Id":"b"}]}"""
            "Sessions/dst/Playing" -> {
                assertEquals("""{"MediaSourceId":"b","ControllingUserId":"me"}""", body)
                posts.add(query)
                ""
            }
            else -> error("unexpected route")
        }
    }
    private fun call(vararg args: String) = trial.execute(args.toList())

    @Test fun sendsOnlyRequestedVersionAndProgressAfterMatchingLocalPlayback() {
        call("inspect", "movie")
        sessions = "[$playing]"
        assertTrue(call("bind").contains("version=0"))
        sessions = "[$idle]"
        call("play","1")
        assertEquals(listOf(mapOf("StartPositionTicks" to "700000000",
            "ItemIds" to "movie", "PlayCommand" to "PlayNow")), posts)
    }

    @Test fun doesNotSurfaceRawReasonsOrIdentifiers() {
        assertEquals("restricted", classifyTrialResponse("Remote play disabled by policy", "private"))
        assertEquals("connection", classifyTrialResponse("session websocket disconnected"))
        assertEquals("conflict-only", classifyTrialResponse("Conflict"))
        assertEquals("unknown", classifyTrialResponse("private"))
    }

    @Test fun refusesUnknownAmbiguousAndUnrelatedTargets() {
        call("inspect", "movie")
        for (row in listOf("", "$playing,$playing", playing.replace("me\"", "another\""),
            playing.replace("one", "local"), playing.replace("movie", "different"), playing.replace("true","false"))) {
            sessions = "[$row]"
            assertThrows(TrialError::class.java) { call("bind") }
            assertThrows(TrialError::class.java) { call("play","0") }
        }
        assertTrue(posts.isEmpty())
    }

    @Test fun refusesBusyLostOrStaleSessionsAndInvalidVersion() {
        call("inspect", "movie")
        sessions = "[$playing]"
        call("bind")
        assertThrows(TrialError::class.java) { call("play","0") }
        sessions = "[$idle]"
        assertThrows(TrialError::class.java) { call("play","5") }
        sessions = "[]"
        assertThrows(TrialError::class.java) { call("play","0") }
        sessions = "[$idle]"
        account = "new"
        assertThrows(TrialError::class.java) { call("play","0") }
        assertTrue(posts.isEmpty())
    }
}
