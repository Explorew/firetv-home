package io.github.explorew.firetvhome.core

/**
 * Decides whether a window that Amazon's launcher brought to the front is its
 * home screen (which we replace) or something we must leave alone, such as
 * search results, the quick-settings panel or a dialog.
 */
object HomeWindowMatcher {
    const val AMAZON_LAUNCHER = "com.amazon.tv.launcher"

    private val excluded = listOf(
        "setting", "quick", "notification", "profile", "dialog", "panel", "sleep",
        "search", "voice", "alexa", "keyboard", "overlay", "toast", "popup", "menu",
        "parental", "pin", "oobe", "registration", "signin", "login", "input", "sourcepicker",
    )

    fun isAmazonHome(packageName: String?, className: String?): Boolean {
        if (packageName != AMAZON_LAUNCHER) return false
        val cls = className?.trim().orEmpty()
        if (cls.isEmpty()) return false
        // Framework widget classes are menus, toasts and dialogs drawn over Home.
        if (cls.startsWith("android.") || cls.startsWith("androidx.")) return false
        val simple = cls.substringAfterLast('.').lowercase()
        return excluded.none { it in simple }
    }
}
