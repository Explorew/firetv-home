package io.github.explorew.firetvhome.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlTest {
    @Test
    fun stripsWebUiPathsAndFragments() {
        assertEquals(
            "https://emby.example.com",
            ServerUrl.normalize("https://emby.example.com/web/index.html#!/home"),
        )
        assertEquals("https://emby.example.com", ServerUrl.normalize("https://emby.example.com/emby/web/"))
        assertEquals("https://emby.example.com", ServerUrl.normalize("  https://emby.example.com/  "))
    }

    @Test
    fun addsSchemeWhenMissing() {
        assertEquals("https://emby.example.com", ServerUrl.normalize("emby.example.com"))
        assertEquals("http://192.168.1.10:8096", ServerUrl.normalize("192.168.1.10:8096"))
        assertEquals("http://nas.local:8096/sub", ServerUrl.normalize("nas.local:8096/sub/web"))
    }

    @Test
    fun keepsExplicitSchemeAndPort() {
        assertEquals("http://1.2.3.4:8920", ServerUrl.normalize("http://1.2.3.4:8920"))
        assertEquals("https://x.com:443/proxy", ServerUrl.normalize("https://x.com:443/proxy/emby"))
    }

    @Test
    fun validation() {
        assertTrue(ServerUrl.isValid("https://emby.example.com"))
        assertTrue(ServerUrl.isValid("http://192.168.1.10:8096"))
        assertFalse(ServerUrl.isValid(""))
        assertFalse(ServerUrl.isValid("https://"))
        assertFalse(ServerUrl.isValid("https://has space.com"))
    }

    @Test
    fun emptyStaysEmpty() {
        assertEquals("", ServerUrl.normalize("   "))
    }
}
