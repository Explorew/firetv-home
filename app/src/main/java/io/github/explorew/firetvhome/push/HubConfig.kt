package io.github.explorew.firetvhome.push

import android.content.Context
import io.github.explorew.firetvhome.data.Prefs

/**
 * The paired hub: address in plain prefs, token sealed by [SecretBox].
 * Pairing input ("连接码") is `https://<hub>#<token>`, or the address and the token
 * separated by whitespace.
 */
class HubConfig(context: Context) {
    private val prefs = Prefs(context)

    fun connection(): HubConnection? {
        val url = prefs.hubUrl ?: return null
        val token = prefs.hubTokenSealed?.let(SecretBox::open) ?: return null
        return HubConnection(url, token)
    }

    val isPaired: Boolean get() = prefs.hubUrl != null && prefs.hubTokenSealed != null

    val address: String? get() = prefs.hubUrl

    fun save(connection: HubConnection) {
        prefs.hubUrl = connection.baseUrl
        prefs.hubTokenSealed = SecretBox.seal(connection.token)
        prefs.hubLastError = null
        prefs.hubLastSyncAt = 0L
    }

    fun clear() {
        prefs.hubUrl = null
        prefs.hubTokenSealed = null
        prefs.hubLastError = null
        prefs.hubLastSyncAt = 0L
    }

    companion object {
        private val TOKEN = Regex("^[A-Za-z0-9_-]{20,200}$")

        /** Parses a pasted connection code; null if it isn't one. */
        fun parse(input: String): HubConnection? {
            val text = input.trim()
            val (urlPart, tokenPart) = when {
                text.contains('#') -> text.substringBefore('#') to text.substringAfter('#')
                else -> text.split(Regex("\\s+")).let { parts -> (parts.getOrNull(0) ?: "") to (parts.getOrNull(1) ?: "") }
            }
            val url = urlPart.trim().trimEnd('/')
            val token = tokenPart.trim()
            if (!url.startsWith("https://") || url.length > 200 || url.contains(' ')) return null
            val host = url.removePrefix("https://").substringBefore('/')
            if (host.isEmpty() || url.removePrefix("https://$host").isNotEmpty()) return null
            if (!TOKEN.matches(token)) return null
            return HubConnection(url, token)
        }
    }
}
