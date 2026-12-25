package dev.cmpwebview

/**
 * A load or navigation failure reported by the platform WebView engine.
 *
 * @property url URL that failed, if the engine provided one.
 * @property code Platform-specific error code. `0` means the engine did not supply a code.
 * @property description Human-readable failure reason.
 */
data class WebError(
    val url: String?,
    val code: Int,
    val description: String,
)
