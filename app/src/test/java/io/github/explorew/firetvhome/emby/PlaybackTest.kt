package io.github.explorew.firetvhome.emby

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class PlaybackTest {
    @Test fun kodiStartsFromZeroAndDoesNotRequestTheOtherPlayersSubtitles() {
        val kodi = PlayRequest(VideoPlayer.KODI)
        assertEquals(0, kodi.startMs)
        assertNull(kodi.subtitleIndex)
        assertThrows(IllegalArgumentException::class.java) { PlayRequest(VideoPlayer.KODI, 1000) }
        assertThrows(IllegalArgumentException::class.java) { PlayRequest(VideoPlayer.KODI, subtitleIndex = 7) }
        assertThrows(IllegalArgumentException::class.java) { PlayRequest(VideoPlayer.JUST, -1) }
        assertEquals(7, PlayRequest(VideoPlayer.JUST, 1000, 7).subtitleIndex)
    }

    @Test fun vimuAcceptsSubtitlesAndExplicitTimestamps() {
        val request = PlayRequest(VideoPlayer.VIMU, 83000, 0)
        assertEquals("net.gtvbox.videoplayer", request.player.packageName)
        assertEquals(83000, request.startMs)
        assertEquals(0, request.subtitleIndex)
        assertEquals(0, PlayRequest(VideoPlayer.VIMU).startMs)
        assertThrows(IllegalArgumentException::class.java) { PlayRequest(VideoPlayer.VIMU, -1) }
    }

    @Test fun onlyOfferBookmarksBeforeTheEndOfTheSelectedCut() {
        assertFalse(canResume(0, 0L))
        assertFalse(canResume(80000, 800000000L))
        assertFalse(canResume(81000, 800000000L))
        assertTrue(canResume(79999, 800000000L))
        assertTrue(canResume(4200000, 80000000000L))
        assertTrue(canResume(10000, 0L))
    }

    private fun movie(id: String) = Version(Json.parseToJsonElement("""
        {"Id":"$id","Size":4500000000,"RunTimeTicks":36000000000,"Bitrate":10103000,
        "MediaStreams":[{"Type":"Video","Width":3840,"Height":1608,"Codec":"hevc"},
         {"Type":"Subtitle","Index":9,"IsExternal":true,"Codec":"srt","Language":"chi"}]}
    """).jsonObject)

    @Test fun selectionSurvivesNewOrderingAndFailsClosedOnMissingOrDuplicateVersions() {
        val old = listOf(movie("high"), movie("small"))
        val key = old[1].key
        assertSame(old[1], matchVersion(key, old.reversed()))
        assertThrows(CheckFailure::class.java) { matchVersion(key, old.take(1)) }
        assertThrows(CheckFailure::class.java) { matchVersion(key, old + movie(key)) }
    }
    @Test fun separatesFileAverageFromMetadataAndKeepsCroppedDimensions() {
        val v = movie("sample")
        assertEquals(10_000_000L, v.average)
        assertEquals(10_103_000L, v.rate)
        assertEquals(4_500_000_000L, v.bytes)
        assertTrue(v.label.contains("3840×1608"))
        assertFalse(v.detail.contains("sample"))
        assertEquals(9L, v.chinese!!.n("Index"))
        assertTrue(v.detail.contains("4.50 GB"))
        assertTrue(v.detail.contains("10.10 Mbps"))
        assertEquals("", v.format) // 4K alone doesn't imply HDR.
    }
    @Test fun separatesHdrMetadataAndDoesNotExtractEmbeddedTracks() {
        fun source(kind: String) = Version(Json.parseToJsonElement("""
            {"MediaStreams":[{"Type":"Video","ExtendedVideoType":"$kind"},
            {"Type":"Audio","Channels":6,"Codec":"eac3"},
            {"Type":"Subtitle","Index":1,"Codec":"srt","Language":"chi","IsExternal":false}]}
        """).jsonObject)
        val v = source("DolbyVision")
        assertEquals("Dolby Vision", v.format)
        assertEquals("HDR10+", source("Hdr10Plus").format)
        assertEquals("HDR10", source("Hdr10").format)
        assertEquals("HLG", source("HyperLogGamma").format)
        assertEquals("EAC3 6ch", v.sound)
        assertNull(v.chinese)
        assertEquals(1, v.subCount)
    }
    @Test fun refusesChangedServerOrSourceBeforeReadingVideo() {
        var host = "first"
        var calls = 0
        val selection = movie("original")
        val item = Playable("owner",host,"movie",listOf(selection),0)
        val playback = Playback({ "owner" }, { host }) { path, _, _ ->
            check(path == "Items/movie/PlaybackInfo")
            calls++
            Response.Builder().protocol(Protocol.HTTP_1_1).message("OK")
                .request(Request.Builder().url("https://example.invalid/").build())
                .code(200).body("""{"MediaSources":[{"Id":"other"}]}""".toResponseBody()).build()
        }
        assertThrows(CheckFailure::class.java) { playback.prepare(item, selection, null) }
        host = "second"
        assertThrows(CheckFailure::class.java) { playback.prepare(item, selection, null) }
        assertEquals(1, calls)
    }
    @Test fun checksActualFileSizeAndRequestedOffset() {
        assertEquals(5000L, validateRange(206, "bytes 900-999/5000", 5000, 900))
        assertThrows(CheckFailure::class.java) { validateRange(206, "bytes 0-1023/6000", 5000, 0) }
        assertThrows(CheckFailure::class.java) { validateRange(200, null, 5000, 0) }
        assertThrows(CheckFailure::class.java) { validateRange(206, "bytes 0-99/5000", 5000, 100) }
    }
    @Test fun selectedSrtFollowsTheSpecificVersionAndIndex() {
        val source = """{"Id":"cut","Container":"mkv","SupportsDirectStream":true,"Size":4096,"MediaStreams":[
            {"Type":"Subtitle","Index":2,"IsExternal":true,"Language":"chi","Codec":"srt"},
            {"Type":"Subtitle","Index":7,"IsExternal":true,"Language":"eng","Codec":"srt"}]}"""
        val requests = mutableListOf<String>()
        val playback = Playback({ "owner" }, { "host" }) { path, query, range ->
            requests.add(path)
            val builder = Response.Builder().protocol(Protocol.HTTP_1_1).message("OK")
                .request(Request.Builder().url("https://example.invalid/").build()).code(200)
            val body = when (path) {
                "Users/owner/Items/movie" -> """{"Id":"movie","Type":"Movie","Overview":"一段简介",
                    "MediaSources":[$source],"UserData":{"PlaybackPositionTicks":700000000}}""".toResponseBody()
                "Items/movie/PlaybackInfo" -> """{"MediaSources":[$source]}""".toResponseBody()
                "Videos/movie/stream.mkv" -> {
                    assertEquals("cut", query["MediaSourceId"])
                    assertEquals("bytes=0-1023", range)
                    builder.code(206).header("Content-Range", "bytes 0-1023/4096")
                    (byteArrayOf(26,69,-33,-93) + ByteArray(1020)).toResponseBody()
                }
                "Videos/movie/cut/Subtitles/7/Stream.srt" -> "1\n00:00:01,000 --> 00:00:03,000\nHello".toResponseBody()
                else -> error("Unexpected request")
            }
            builder.body(body).build()
        }
        val movie = playback.inspect("movie")
        assertEquals("一段简介", movie.metadata?.overview)
        assertEquals(70000, movie.resumeMs)
        playback.prepare(movie, movie.versions.single(), 7)
        assertEquals(4, requests.size)
        assertEquals("Videos/movie/cut/Subtitles/7/Stream.srt", requests.last())
    }

    @Test fun transfersOnlyTheRequestedRangeAndSuppliedSubtitle() {
        val http = OkHttpClient()
        val live = PlayerStream("mkv", 6, "example".toByteArray()) { range ->
            check(range == "bytes=2-4")
            Response.Builder().protocol(Protocol.HTTP_1_1).message("Partial Content")
                .request(Request.Builder().url("https://example.invalid/").build())
                .header("Content-Range","bytes 2-4/6").code(206).body("cde".toResponseBody()).build()
        }
        try {
            assertTrue(live.address.startsWith("http://127.0.0.1:"))
            http.newCall(Request.Builder().url(live.address).header("Range","bytes=2-4").build()).execute().use {
                assertEquals(206, it.code)
                assertEquals("cde", it.body!!.string())
            }
            http.newCall(Request.Builder().url(live.sub!!).build()).execute().use {
                assertEquals("example", it.body!!.string())
            }
        } finally { live.close() }
        assertTrue(live.stats().contains("open=false"))
    }
}
