package dev.cmpwebview

internal class FakeWebEngine : WebEngine {
    var engineListener: WebEngineListener? = null
    var closed: Boolean = false
    var attachCount: Int = 0
    var detachCount: Int = 0
    var lastUrl: String? = null
    var lastHtml: String? = null
    var lastScript: String? = null
    var historyIndex: Int = -1
    val history = mutableListOf<String>()
    val handlers = linkedMapOf<String, JsMessageHandler>()
    var jsResult: String? = "\"ok\""

    override fun setListener(listener: WebEngineListener?) {
        this.engineListener = listener
    }

    override fun loadUrl(url: String, headers: Map<String, String>) {
        val decision = engineListener?.onNavigationRequest(NavigationRequest(url, headers = headers))
            ?: NavigationDecision.Allow
        if (decision == NavigationDecision.Cancel) return
        lastUrl = url
        lastHtml = null
        if (historyIndex < history.lastIndex) {
            while (history.lastIndex > historyIndex) history.removeLast()
        }
        history += url
        historyIndex = history.lastIndex
        engineListener?.onLoadingChanged(true, 0.2f)
        engineListener?.onUrlChanged(url)
        engineListener?.onTitleChanged("Title for $url")
        engineListener?.onHistoryChanged(historyIndex > 0, false)
        engineListener?.onLoadingChanged(false, 1f)
    }

    override fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String) {
        lastHtml = html
        lastUrl = baseUrl ?: "about:blank"
        engineListener?.onUrlChanged(lastUrl)
        engineListener?.onTitleChanged("HTML")
        engineListener?.onLoadingChanged(false, 1f)
    }

    override fun goBack() {
        if (historyIndex > 0) {
            historyIndex--
            lastUrl = history[historyIndex]
            engineListener?.onUrlChanged(lastUrl)
            engineListener?.onHistoryChanged(historyIndex > 0, historyIndex < history.lastIndex)
        }
    }

    override fun goForward() {
        if (historyIndex < history.lastIndex) {
            historyIndex++
            lastUrl = history[historyIndex]
            engineListener?.onUrlChanged(lastUrl)
            engineListener?.onHistoryChanged(historyIndex > 0, historyIndex < history.lastIndex)
        }
    }

    override fun reload() {
        lastUrl?.let { loadUrl(it, emptyMap()) }
    }

    override fun stopLoading() {
        engineListener?.onLoadingChanged(false, 0f)
    }

    override fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit) {
        lastScript = script
        callback(Result.success(jsResult))
    }

    override fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
        handlers[name] = handler
    }

    override fun removeJsMessageHandler(name: String) {
        handlers.remove(name)
    }

    override fun onSurfaceAttached(token: Any) {
        attachCount++
    }

    override fun onSurfaceDetached() {
        detachCount++
    }

    override fun close() {
        closed = true
        engineListener = null
    }

    fun emitJs(name: String, message: String) {
        engineListener?.onJsMessage(name, message)
    }

    fun emitError(description: String) {
        engineListener?.onError(WebError(lastUrl, 1, description))
    }
}

internal fun testContent(
    engine: FakeWebEngine = FakeWebEngine(),
    config: WebContentConfig = WebContentConfig.Default,
): Pair<WebContent, FakeWebEngine> = WebContent(config, engine) to engine
