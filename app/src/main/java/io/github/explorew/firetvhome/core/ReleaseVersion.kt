package io.github.explorew.firetvhome.core

object ReleaseVersion {
    /** Release tags are `v<versionCode>`, e.g. `v42`. */
    fun codeFromTag(tag: String?): Int? =
        tag?.trim()?.removePrefix("v")?.removePrefix("V")?.toIntOrNull()?.takeIf { it > 0 }
}
