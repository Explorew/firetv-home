package io.github.explorew.firetvhome.art

import android.content.Context
import io.github.explorew.firetvhome.push.SecretBox

/**
 * The TMDb switch and the user's own key. The key is sealed by [SecretBox] (a key in the
 * Android Keystore), so a copy of the app's data is useless elsewhere. Nothing here is ever
 * built into the APK or the repository.
 */
class TmdbConfig(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val hasKey: Boolean get() = prefs.contains(KEY)

    var enabled: Boolean
        get() = prefs.getBoolean(ENABLED, false) && hasKey
        set(value) {
            prefs.edit().putBoolean(ENABLED, value).commit()
        }

    /** Null if there is none, or it can no longer be unsealed (the Keystore was wiped). */
    fun key(): TmdbKey? = prefs.getString(KEY, null)?.let(SecretBox::open)?.let(TmdbKey::parse)

    /** Saves [key] and switches TMDb art on. */
    fun save(key: TmdbKey) {
        prefs.edit().putString(KEY, SecretBox.seal(key.value)).putBoolean(ENABLED, true).commit()
    }

    fun clear() {
        prefs.edit().remove(KEY).putBoolean(ENABLED, false).commit()
    }

    private companion object {
        const val PREFS = "tmdb"
        const val KEY = "key_sealed"
        const val ENABLED = "enabled"
    }
}
