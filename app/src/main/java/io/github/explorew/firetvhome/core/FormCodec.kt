package io.github.explorew.firetvhome.core

import java.net.URLDecoder

object FormCodec {
    /** Parses `a=1&b=2` (query strings and application/x-www-form-urlencoded bodies). */
    fun parse(encoded: String): Map<String, String> {
        if (encoded.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (pair in encoded.split('&')) {
            if (pair.isEmpty()) continue
            val idx = pair.indexOf('=')
            val key = decode(if (idx >= 0) pair.substring(0, idx) else pair)
            val value = if (idx >= 0) decode(pair.substring(idx + 1)) else ""
            if (key.isNotEmpty() && key !in out) out[key] = value
        }
        return out
    }

    fun escapeHtml(s: String): String = buildString(s.length) {
        for (c in s) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&#39;")
                else -> append(c)
            }
        }
    }

    private fun decode(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (e: IllegalArgumentException) {
        s
    }
}
