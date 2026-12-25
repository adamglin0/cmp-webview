package dev.cmpwebview

/**
 * Selects the Android engine used by [WebContent].
 *
 * Lives in commonMain so host-side unit tests can cover fallback decisions without a device.
 */
enum class AndroidWebBackend {
    /** Google `androidx.web` session + `WebSurface`. */
    AndroidXSurface,

    /** Google `androidx.web.WebContent` presented through `AndroidView`. */
    AndroidXContent,

    /** Traditional `android.webkit.WebView` with state preservation. */
    Fallback,
}

/**
 * Chooses [AndroidWebBackend] from runtime `androidx.web.WebFeature` checks.
 */
fun selectAndroidWebBackend(
    webContentSupported: Boolean,
    webSurfaceSupported: Boolean,
): AndroidWebBackend = when {
    webContentSupported && webSurfaceSupported -> AndroidWebBackend.AndroidXSurface
    webContentSupported -> AndroidWebBackend.AndroidXContent
    else -> AndroidWebBackend.Fallback
}
