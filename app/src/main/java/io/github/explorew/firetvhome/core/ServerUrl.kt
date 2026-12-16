package io.github.explorew.firetvhome.core

/** Turns whatever the user pasted (web UI link, bare host, …) into an API base URL. */
object ServerUrl {
    private val suffixes = listOf("/web/index.html", "/web", "/emby")

    fun normalize(input: String): String {
        var s = input.trim()
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            // Emby's default plain-HTTP port; anything else is assumed to sit behind TLS.
            val scheme = if (Regex(":8096(?:/|$)").containsMatchIn(s)) "http" else "https"
            s = "$scheme://$s"
        }
        s = s.substringBefore('#').substringBefore('?').trimEnd('/')
        var changed = true
        while (changed) {
            changed = false
            for (suffix in suffixes) {
                if (s.endsWith(suffix, ignoreCase = true)) {
                    s = s.dropLast(suffix.length).trimEnd('/')
                    changed = true
                }
            }
        }
        return s
    }

    fun isValid(url: String): Boolean =
        Regex("^https?://[^\\s/]+(?:/[^\\s]*)?$", RegexOption.IGNORE_CASE).matches(url)
}
