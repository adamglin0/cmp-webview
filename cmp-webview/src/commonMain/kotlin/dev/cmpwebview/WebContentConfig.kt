package dev.cmpwebview

/**
 * Immutable configuration for a [WebContent] session.
 *
 * Build instances with [Builder] or the [WebContentConfig] DSL function. Settings are applied
 * when the platform engine is created and persist for the lifetime of the session.
 */
class WebContentConfig internal constructor(
    val javaScriptEnabled: Boolean,
    val domStorageEnabled: Boolean,
    val userAgent: String?,
    val initialUrl: String?,
    val initialHtml: String?,
    val initialHtmlBaseUrl: String?,
    val additionalHttpHeaders: Map<String, String>,
    val navigationPolicy: NavigationPolicy,
    val jsMessageHandlers: Map<String, JsMessageHandler>,
) {
    /**
     * Mutable builder used by [WebContent.Builder] and [retainWebContent].
     */
    class Builder {
        /** Enable JavaScript execution. Defaults to `true`. */
        var javaScriptEnabled: Boolean = true

        /** Enable DOM / `localStorage` storage. Defaults to `true`. */
        var domStorageEnabled: Boolean = true

        /** Optional custom User-Agent string. `null` keeps the platform default. */
        var userAgent: String? = null

        /** URL loaded as soon as the engine is ready. Ignored when [initialHtml] is set. */
        var initialUrl: String? = null

        /** HTML document loaded as soon as the engine is ready. Takes precedence over [initialUrl]. */
        var initialHtml: String? = null

        /** Base URL used with [initialHtml]. */
        var initialHtmlBaseUrl: String? = null

        internal val additionalHttpHeaders: MutableMap<String, String> = linkedMapOf()
        internal val jsMessageHandlers: MutableMap<String, JsMessageHandler> = linkedMapOf()

        /** Policy consulted for every navigation. Defaults to [NavigationPolicy.AllowAll]. */
        var navigationPolicy: NavigationPolicy = NavigationPolicy.AllowAll

        /** Adds a header sent with the initial URL load and later [WebContent.loadUrl] calls that omit headers. */
        fun addHttpHeader(name: String, value: String) {
            additionalHttpHeaders[name] = value
        }

        /** Replaces the additional HTTP headers map. */
        fun setAdditionalHttpHeaders(headers: Map<String, String>) {
            additionalHttpHeaders.clear()
            additionalHttpHeaders.putAll(headers)
        }

        /**
         * Registers a JS-to-Kotlin handler.
         *
         * Page script posts with `window.<name>.postMessage(...)` (string or JSON-serializable).
         */
        fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
            jsMessageHandlers[name] = handler
        }

        /** Builds an immutable [WebContentConfig]. */
        fun build(): WebContentConfig = WebContentConfig(
            javaScriptEnabled = javaScriptEnabled,
            domStorageEnabled = domStorageEnabled,
            userAgent = userAgent,
            initialUrl = initialUrl,
            initialHtml = initialHtml,
            initialHtmlBaseUrl = initialHtmlBaseUrl,
            additionalHttpHeaders = additionalHttpHeaders.toMap(),
            navigationPolicy = navigationPolicy,
            jsMessageHandlers = jsMessageHandlers.toMap(),
        )
    }

    companion object {
        /** Empty configuration with library defaults. */
        val Default: WebContentConfig = Builder().build()
    }
}

/**
 * DSL entry point for [WebContentConfig].
 */
fun WebContentConfig(block: WebContentConfig.Builder.() -> Unit): WebContentConfig =
    WebContentConfig.Builder().apply(block).build()
