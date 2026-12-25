package dev.cmpwebview

/**
 * Runtime capability inspection, analogous to `androidx.web.WebFeature`.
 *
 * On Android, [WEB_CONTENT] and [WEB_SURFACE] report whether the installed System WebView APK
 * supports Google's `androidx.web` implementation. Other platforms report whether this library's
 * native engine is available.
 */
expect object WebFeature {
    /** Persistent session support (`WebContent`). */
    val WEB_CONTENT: String

    /** Compose presentation surface support (`WebSurface`). */
    val WEB_SURFACE: String

    /** Native engine is present (always true on platforms with a built-in WebView). */
    val NATIVE_ENGINE: String

    /** Named JS-to-Kotlin message handlers. */
    val JS_MESSAGE_BRIDGE: String

    /**
     * Returns whether [feature] is supported at runtime.
     *
     * Unknown feature names return `false`.
     */
    fun isFeatureSupported(feature: String): Boolean
}
