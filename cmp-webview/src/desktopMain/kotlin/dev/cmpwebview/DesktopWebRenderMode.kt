package dev.cmpwebview

import java.util.Locale

/**
 * How Desktop [WebSurface] hosts the native OS WebView.
 *
 * [Auto] picks [Underlay] on macOS when Skiko is using Metal and WindowServer transparency can
 * be enabled. Every other desktop configuration uses [Heavyweight].
 */
enum class DesktopWebRenderMode {
    /** Choose underlay compositing when the current macOS Metal stack supports it. */
    Auto,

    /**
     * Place `WKWebView` beneath a transparent Skiko Metal layer and punch a Compose hole so
     * later Compose siblings can draw and receive input above the page.
     */
    Underlay,

    /** Host the native view in a [androidx.compose.ui.awt.SwingPanel] `Canvas`. */
    Heavyweight,
}

internal data class DesktopRenderEnvironment(
    val osName: String,
    val skikoRenderApi: String?,
    val underlayDisabled: Boolean,
    val nativeAvailable: Boolean,
)

internal fun currentDesktopRenderEnvironment(
    nativeAvailable: Boolean,
    osName: String = System.getProperty("os.name").orEmpty(),
    skikoRenderApi: String? = System.getProperty("skiko.renderApi"),
    underlayDisabled: Boolean = isMacUnderlayDisabled(),
): DesktopRenderEnvironment = DesktopRenderEnvironment(
    osName = osName,
    skikoRenderApi = skikoRenderApi,
    underlayDisabled = underlayDisabled,
    nativeAvailable = nativeAvailable,
)

internal fun isMacUnderlayDisabled(
    property: String? = System.getProperty("cmp.webview.macos.disableUnderlay"),
    env: String? = System.getenv("CMP_WEBVIEW_MACOS_DISABLE_UNDERLAY"),
): Boolean {
    fun truthy(value: String?): Boolean {
        val normalized = value?.trim()?.lowercase(Locale.US) ?: return false
        return normalized == "1" || normalized == "true" || normalized == "yes"
    }
    return truthy(property) || truthy(env)
}

internal fun isMacOsName(osName: String): Boolean =
    osName.lowercase(Locale.US).contains("mac")

internal fun isMetalRenderApi(skikoRenderApi: String?): Boolean {
    val api = skikoRenderApi?.trim()?.uppercase(Locale.US).orEmpty()
    // Compose Desktop on macOS defaults to Metal when the property is unset.
    return api.isEmpty() || api == "METAL"
}

/**
 * Resolves the Desktop render mode for [requested].
 *
 * Underlay is macOS + Metal only. Software / OpenGL Skiko, an explicit opt-out, a missing native
 * engine, or a non-macOS host all resolve to [DesktopWebRenderMode.Heavyweight].
 */
internal fun resolveDesktopWebRenderMode(
    requested: DesktopWebRenderMode,
    environment: DesktopRenderEnvironment,
): DesktopWebRenderMode {
    if (requested == DesktopWebRenderMode.Heavyweight) {
        return DesktopWebRenderMode.Heavyweight
    }
    val underlayPossible = environment.nativeAvailable &&
        isMacOsName(environment.osName) &&
        isMetalRenderApi(environment.skikoRenderApi) &&
        !environment.underlayDisabled
    return if (underlayPossible) DesktopWebRenderMode.Underlay else DesktopWebRenderMode.Heavyweight
}
