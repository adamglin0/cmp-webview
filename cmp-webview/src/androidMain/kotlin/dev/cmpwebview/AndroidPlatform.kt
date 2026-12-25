package dev.cmpwebview

internal actual fun createPlatformWebEngine(config: WebContentConfig): WebEngine {
    return if (WebFeature.currentBackend() != AndroidWebBackend.Fallback) {
        try {
            AndroidxWebEngine(config)
        } catch (_: Throwable) {
            FallbackWebEngine(config)
        }
    } else {
        FallbackWebEngine(config)
    }
}
