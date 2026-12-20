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

class SourceCheckTest {
    private fun movie(id: String) = Version(Json.parseToJsonElement("""
        {"Id":"$id","Size":4500000000,"RunTimeTicks":36000000000,"Bitrate":10103000,
        "MediaStreams":[{"Type":"Video","Width":3840,"Height":1608,"Codec":"hevc"},
         {"Type":"Subtitle","Index":9,"IsTextSubtitleStream":true,"Codec":"srt","Language":"chi"}]}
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
        assertTrue(v.info().contains("3840x1608"))
        assertFalse(v.info().contains("sample"))
        assertEquals(9L, v.textSubs.single().n("Index"))
    }
    @Test fun checksActualFileSizeAndRequestedOffset() {
        assertEquals(5000L, validateRange(206, "bytes 900-999/5000", 5000, 900))
        assertThrows(CheckFailure::class.java) { validateRange(206, "bytes 0-1023/6000", 5000, 0) }
        assertThrows(CheckFailure::class.java) { validateRange(200, null, 5000, 0) }
        assertThrows(CheckFailure::class.java) { validateRange(206, "bytes 0-99/5000", 5000, 100) }
    }
    @Test fun transfersOnlyTheRequestedRangeAndSuppliedSubtitle() {
        val http = OkHttpClient()
        val live = ShortStream("mkv", 6, "example".toByteArray()) { range ->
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
