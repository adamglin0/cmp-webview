package dev.cmpwebview

import kotlinx.browser.document
import kotlinx.browser.window
import org.w3c.dom.HTMLIFrameElement
import org.w3c.dom.events.Event

/**
 * Browser engine that retains a single [HTMLIFrameElement] across [WebSurface] recompositions.
 *
 * Cross-origin pages cannot be scripted; [evaluateJavaScript] and JS bridges work for
 * same-origin documents and `srcdoc` HTML.
 */
internal class WebIFrameEngine(
    private val config: WebContentConfig,
) : WebEngine {
    private var listener: WebEngineListener? = null
    private val jsHandlers = linkedMapOf<String, JsMessageHandler>()
    private val history = mutableListOf<String>()
    private var historyIndex = -1
    private var messageListener: ((Event) -> Unit)? = null

    val iframe: HTMLIFrameElement = (document.createElement("iframe") as HTMLIFrameElement).apply {
        style.border = "none"
        style.display = "block"
        style.width = "100%"
        style.height = "100%"
        setAttribute("title", "cmp-webview")
        if (!config.javaScriptEnabled) {
            setAttribute("sandbox", "allow-same-origin allow-forms")
        }
    }

    val bridge: WebIFrameBridge = WebIFrameBridge(iframe)

    init {
        jsHandlers.putAll(config.jsMessageHandlers)
        iframe.onload = {
            val current = currentUrl()
            listener?.onUrlChanged(current)
            listener?.onTitleChanged(readTitle())
            listener?.onLoadingChanged(false, 1f)
            listener?.onHistoryChanged(historyIndex > 0, historyIndex < history.lastIndex)
            injectHandlers()
        }
        val listenerFn: (Event) -> Unit = { event ->
            handleWindowMessage(event)
        }
        messageListener = listenerFn
        window.addEventListener("message", listenerFn)
    }

    override fun setListener(listener: WebEngineListener?) {
        this.listener = listener
    }

    override fun loadUrl(url: String, headers: Map<String, String>) {
        val decision = listener?.onNavigationRequest(NavigationRequest(url)) ?: NavigationDecision.Allow
        if (decision == NavigationDecision.Cancel) return
        listener?.onLoadingChanged(true, 0f)
        pushHistory(url)
        iframe.src = url
    }

    override fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String) {
        listener?.onLoadingChanged(true, 0f)
        val url = baseUrl ?: "about:srcdoc"
        pushHistory(url)
        iframe.src = "about:blank"
        iframe.setAttribute("srcdoc", html)
    }

    override fun goBack() {
        if (historyIndex > 0) {
            historyIndex--
            iframe.src = history[historyIndex]
        }
    }

    override fun goForward() {
        if (historyIndex < history.lastIndex) {
            historyIndex++
            iframe.src = history[historyIndex]
        }
    }

    override fun reload() {
        try {
            iframe.contentWindow?.location?.reload()
        } catch (_: Throwable) {
            iframe.src = iframe.src
        }
    }

    override fun stopLoading() {
        try {
            iframe.contentWindow?.stop()
        } catch (_: Throwable) {
            // Cross-origin frames cannot be stopped from the parent.
        }
    }

    override fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit) {
        try {
            callback(Result.success(evaluateIFrameScript(iframe, script)))
        } catch (t: Throwable) {
            callback(Result.failure(t))
        }
    }

    override fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
        jsHandlers[name] = handler
        injectHandlers()
    }

    override fun removeJsMessageHandler(name: String) {
        jsHandlers.remove(name)
    }

    private var mountCounter = 0
    private var activeMount = 0

    /**
     * Registers a new [WebSurface] mount and returns its id. The newest mount owns the iframe;
     * releases from older mounts must not remove it.
     */
    fun beginMount(): Int {
        mountCounter += 1
        activeMount = mountCounter
        return activeMount
    }

    fun isActiveMount(mountId: Int): Boolean = mountId == activeMount

    /** Removes the iframe from whatever container currently holds it. */
    fun unmountIFrame() {
        iframe.parentElement?.removeChild(iframe)
    }

    override fun onSurfaceAttached(token: Any) {
        // Intentionally does not touch the DOM. [WebSurfaceBinding] claims the session after
        // [HtmlElementView] has already inserted the iframe, so removing it here blanked the
        // surface on the initial attach. Mount ownership is tracked with [beginMount].
    }

    override fun onSurfaceDetached() {
        // The surface that owned the session left and no replacement claimed it. The matching
        // HtmlElementView release removes the iframe if this mount is still the active one;
        // removing it here as well would race with a newer surface that has already mounted it.
    }

    override fun close() {
        messageListener?.let { window.removeEventListener("message", it) }
        messageListener = null
        iframe.onload = null
        iframe.parentElement?.removeChild(iframe)
        iframe.src = "about:blank"
        listener = null
        jsHandlers.clear()
    }

    private fun injectHandlers() {
        jsHandlers.keys.forEach { name ->
            try {
                evaluateIFrameScript(iframe, JsBridgeScripts.installHandler(name))
            } catch (_: Throwable) {
                // Cross-origin documents cannot be injected.
            }
        }
    }

    private fun handleWindowMessage(event: Event) {
        val parsed = parseBridgeMessage(event) ?: return
        val (name, payload) = parsed
        listener?.onJsMessage(name, payload)
    }

    private fun currentUrl(): String? =
        try {
            iframe.contentWindow?.location?.href ?: iframe.src
        } catch (_: Throwable) {
            iframe.src
        }

    private fun readTitle(): String? =
        try {
            iframe.contentDocument?.title
        } catch (_: Throwable) {
            null
        }

    private fun pushHistory(url: String) {
        if (historyIndex < history.lastIndex) {
            while (history.lastIndex > historyIndex) history.removeLast()
        }
        history += url
        historyIndex = history.lastIndex
        listener?.onHistoryChanged(historyIndex > 0, false)
    }
}

internal actual fun createPlatformWebEngine(config: WebContentConfig): WebEngine = WebIFrameEngine(config)
