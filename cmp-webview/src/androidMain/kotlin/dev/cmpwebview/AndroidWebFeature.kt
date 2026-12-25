package dev.cmpwebview

/**
 * Android capability checks. [WEB_CONTENT] and [WEB_SURFACE] delegate to
 * `androidx.web.WebFeature` so callers can see whether the installed System WebView APK
 * supports Google's session APIs. The library itself still works through the fallback engine.
 */
actual object WebFeature {
    actual val WEB_CONTENT: String = "WEB_CONTENT"
    actual val WEB_SURFACE: String = "WEB_SURFACE"
    actual val NATIVE_ENGINE: String = "NATIVE_ENGINE"
    actual val JS_MESSAGE_BRIDGE: String = "JS_MESSAGE_BRIDGE"

    actual fun isFeatureSupported(feature: String): Boolean = when (feature) {
        WEB_CONTENT -> androidxWebFeatureSupported(androidx.web.WebFeature.WEB_CONTENT)
        WEB_SURFACE -> androidxWebFeatureSupported(androidx.web.WebFeature.WEB_SURFACE)
        NATIVE_ENGINE, JS_MESSAGE_BRIDGE -> true
        else -> false
    }

    internal fun currentBackend(): AndroidWebBackend = selectAndroidWebBackend(
        webContentSupported = isFeatureSupported(WEB_CONTENT),
        webSurfaceSupported = isFeatureSupported(WEB_SURFACE),
    )
}

private fun androidxWebFeatureSupported(feature: String): Boolean =
    try {
        androidx.web.WebFeature.isFeatureSupported(feature)
    } catch (_: Throwable) {
        false
    }
