package dev.cmpwebview

/**
 * A pending navigation that a [NavigationPolicy] may allow or cancel.
 *
 * @property url Destination URL.
 * @property isRedirect `true` when the engine classified this as a redirect.
 * @property isForMainFrame `true` when the navigation targets the top-level document.
 * @property headers Additional HTTP headers associated with the request, if known.
 */
data class NavigationRequest(
    val url: String,
    val isRedirect: Boolean = false,
    val isForMainFrame: Boolean = true,
    val headers: Map<String, String> = emptyMap(),
)

/**
 * Decision returned by a [NavigationPolicy].
 */
enum class NavigationDecision {
    /** Allow the WebView to continue the navigation. */
    Allow,

    /** Cancel the navigation and keep the current document. */
    Cancel,
}

/**
 * Intercepts navigations before the engine loads them.
 *
 * Return [NavigationDecision.Cancel] to block the request. The default policy allows every URL.
 */
fun interface NavigationPolicy {
    fun decide(request: NavigationRequest): NavigationDecision

    companion object {
        /** Policy that allows every navigation. */
        val AllowAll: NavigationPolicy = NavigationPolicy { NavigationDecision.Allow }
    }
}

/**
 * Handler invoked when page JavaScript posts a message through a named bridge.
 */
fun interface JsMessageHandler {
    fun onMessage(message: String)
}
