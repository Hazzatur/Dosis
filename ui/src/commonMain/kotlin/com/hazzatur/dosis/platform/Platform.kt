package com.hazzatur.dosis.platform

/** Facts about the platform the shared UI runs on. Built by each app's host (Android: AndroidServices). */
data class Platform(
    /** "android", "desktop" or "web". */
    val name: String,
    /** Debug build: allows http:// sync servers on the LAN and shows developer-only rows (was BuildConfig.DEBUG). */
    val isDebug: Boolean,
    /** The app version ("0.8.0"), or "" where the host can't tell (shown on the licenses screen when not blank). */
    val version: String = "",
) {
    val isAndroid: Boolean get() = name == ANDROID
    val isDesktop: Boolean get() = name == DESKTOP
    val isWeb: Boolean get() = name == WEB

    companion object {
        const val ANDROID = "android"
        const val DESKTOP = "desktop"
        const val WEB = "web"
    }
}
