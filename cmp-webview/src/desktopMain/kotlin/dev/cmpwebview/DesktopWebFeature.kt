package dev.cmpwebview

import dev.cmpwebview.desktop.NativeWebViewRuntime

actual object WebFeature {
    actual val WEB_CONTENT: String = "WEB_CONTENT"
    actual val WEB_SURFACE: String = "WEB_SURFACE"
    actual val NATIVE_ENGINE: String = "NATIVE_ENGINE"
    actual val JS_MESSAGE_BRIDGE: String = "JS_MESSAGE_BRIDGE"

    actual fun isFeatureSupported(feature: String): Boolean = when (feature) {
        WEB_CONTENT, WEB_SURFACE, NATIVE_ENGINE, JS_MESSAGE_BRIDGE -> NativeWebViewRuntime.isAvailable()
        else -> false
    }
}
