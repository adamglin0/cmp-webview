package dev.cmpwebview

/**
 * Platform engine callbacks consumed by [WebContent].
 */
internal interface WebEngineListener {
    fun onUrlChanged(url: String?)
    fun onTitleChanged(title: String?)
    fun onLoadingChanged(isLoading: Boolean, progress: Float)
    fun onHistoryChanged(canGoBack: Boolean, canGoForward: Boolean)
    fun onError(error: WebError)
    fun onNavigationRequest(request: NavigationRequest): NavigationDecision
    fun onJsMessage(handlerName: String, message: String)
}

/**
 * Platform-native browsing engine owned by a [WebContent] session.
 *
 * Implementations must keep the underlying native view/engine alive across [onSurfaceAttached] /
 * [onSurfaceDetached] so that moving a [WebSurface] does not reload the page.
 */
internal interface WebEngine {
    fun setListener(listener: WebEngineListener?)

    fun loadUrl(url: String, headers: Map<String, String>)

    fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String)

    fun goBack()

    fun goForward()

    fun reload()

    fun stopLoading()

    fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit)

    fun addJsMessageHandler(name: String, handler: JsMessageHandler)

    fun removeJsMessageHandler(name: String)

    /** Called when a [WebSurface] claims this session. */
    fun onSurfaceAttached(token: Any)

    /** Called when the claiming [WebSurface] leaves composition and no replacement has claimed it. */
    fun onSurfaceDetached()

    fun close()
}

/**
 * Creates the platform engine for [config]. Implemented in each platform source set.
 */
internal expect fun createPlatformWebEngine(config: WebContentConfig): WebEngine
