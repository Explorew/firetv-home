package io.github.explorew.firetvhome.data

import android.content.Context
import android.content.SharedPreferences
import java.util.UUID

/** Small typed wrapper over SharedPreferences; safe to construct anywhere. */
class Prefs(context: Context) {
    private val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("firetv_home", Context.MODE_PRIVATE)

    val deviceId: String
        get() = sp.getString(KEY_DEVICE_ID, null) ?: UUID.randomUUID().toString().also {
            sp.edit().putString(KEY_DEVICE_ID, it).apply()
        }

    var embyServer: String?
        get() = sp.getString("emby_server", null)
        set(value) = sp.edit().putString("emby_server", value).apply()

    var embyUserId: String?
        get() = sp.getString("emby_user_id", null)
        set(value) = sp.edit().putString("emby_user_id", value).apply()

    var embyUserName: String?
        get() = sp.getString("emby_user_name", null)
        set(value) = sp.edit().putString("emby_user_name", value).apply()

    var embyToken: String?
        get() = sp.getString("emby_token", null)
        set(value) = sp.edit().putString("emby_token", value).apply()

    var embyServerId: String?
        get() = sp.getString("emby_server_id", null)
        set(value) = sp.edit().putString("emby_server_id", value).apply()

    /** Package of the Emby client to open; null means detect automatically. */
    var embyClientPackage: String?
        get() = sp.getString("emby_client_package", null)
        set(value) = sp.edit().putString("emby_client_package", value).apply()

    /** Pinned apps, in display order. */
    var favoriteApps: List<String>
        get() = sp.getString("favorite_apps", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(value) = sp.edit().putString("favorite_apps", value.joinToString(",")).apply()

    var redirectEnabled: Boolean
        get() = sp.getBoolean("redirect_enabled", true)
        set(value) = sp.edit().putBoolean("redirect_enabled", value).apply()

    /** Request global key delivery only after an explicit choice on this device. */
    var directHome: Boolean
        get() = sp.getBoolean("direct_home", false)
        set(value) = sp.edit().putBoolean("direct_home", value).apply()

    /** Wall-clock millis until which the Home redirect is paused. */
    var redirectPausedUntil: Long
        get() = sp.getLong("redirect_paused_until", 0L)
        set(value) = sp.edit().putLong("redirect_paused_until", value).apply()

    /** Boot (minutes since epoch at boot) for which Home was already taken over. */
    var bootLaunchedFor: Long
        get() = sp.getLong("boot_launched_for", 0L)
        set(value) = sp.edit().putLong("boot_launched_for", value).apply()

    /** Wall-clock millis of the last uncaught crash; written synchronously. */
    var lastCrashAt: Long
        get() = sp.getLong("last_crash_at", 0L)
        set(value) {
            sp.edit().putLong("last_crash_at", value).commit()
        }

    var showBackdrops: Boolean
        get() = sp.getBoolean("show_backdrops", true)
        set(value) = sp.edit().putBoolean("show_backdrops", value).apply()

    var rememberRowFocus: Boolean
        get() = sp.getBoolean("remember_row_focus", false)
        set(value) = sp.edit().putBoolean("remember_row_focus", value).apply()

    /** Last few search terms, newest first. Stored with a separator that can't be typed. */
    var recentSearches: List<String>
        get() = sp.getString("recent_searches", "").orEmpty().split('\u0001').filter { it.isNotBlank() }
        set(value) = sp.edit().putString("recent_searches", value.distinct().take(8).joinToString("\u0001")).apply()

    /** Items (and shows) the user marked "not interested", newest first, capped. */
    var dismissedIds: List<String>
        get() = sp.getString("dismissed_ids", "").orEmpty().split(',').filter { it.isNotBlank() }
        set(value) = sp.edit().putString("dismissed_ids", value.distinct().take(500).joinToString(",")).apply()

    internal var discoverySelection: String?
        get() = sp.getString("discovery_selection", null)
        set(value) = sp.edit().putString("discovery_selection", value).apply()

    internal var detailReturn: String?
        get() = sp.getString("detail_return", null)
        set(value) = sp.edit().putString("detail_return", value).apply()

    var recommendationsJson: String?
        get() = sp.getString("rec_json", null)
        set(value) = sp.edit().putString("rec_json", value).apply()

    /** The last successful selection, including an empty result, for the next home visit. */
    var premieresJson: String?
        get() = sp.getString("premieres_json", null)
        set(value) = sp.edit().putString("premieres_json", value).apply()

    var recommendationsTime: Long
        get() = sp.getLong("rec_time", 0L)
        set(value) = sp.edit().putLong("rec_time", value).apply()

    // ---- push (home hub) ----------------------------------------------------------------
    // The hub token itself is stored encrypted by push/HubConfig, never in plain text here.

    var hubUrl: String?
        get() = sp.getString("hub_url", null)
        set(value) = sp.edit().putString("hub_url", value).apply()

    var hubTokenSealed: String?
        get() = sp.getString("hub_token_sealed", null)
        set(value) = sp.edit().putString("hub_token_sealed", value).apply()

    var hubLastSyncAt: Long
        get() = sp.getLong("hub_last_sync", 0L)
        set(value) = sp.edit().putLong("hub_last_sync", value).apply()

    var hubLastError: String?
        get() = sp.getString("hub_last_error", null)
        set(value) = sp.edit().putString("hub_last_error", value).apply()

    val isLoggedIn: Boolean
        get() = !embyServer.isNullOrBlank() && !embyToken.isNullOrBlank() && !embyUserId.isNullOrBlank()

    fun clearEmbySession() {
        sp.edit()
            .remove("emby_user_id")
            .remove("emby_user_name")
            .remove("emby_token")
            .remove("emby_server_id")
            .remove("rec_json")
            .remove("rec_time")
            .remove("premieres_json")
            .remove("dismissed_ids")
            .remove("discovery_selection")
            .remove("detail_return")
            .apply()
    }

    private companion object {
        const val KEY_DEVICE_ID = "device_id"
    }
}
