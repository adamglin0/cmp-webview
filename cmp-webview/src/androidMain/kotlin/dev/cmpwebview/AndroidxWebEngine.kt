package dev.cmpwebview

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.web.compose.WebViewBridge

/**
 * Engine backed by Google's `androidx.web.WebContent`.
 *
 * Session APIs (`loadUrl`, JS evaluation, history) are applied to the currently attached
 * [WebViewBridge] / [WebView]. Commands issued while detached are queued and flushed on attach.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class AndroidxWebEngine(
    private val config: WebContentConfig,
) : WebEngine {
    val androidxContent: androidx.web.WebContent = androidx.web.WebContent { }

    private var listener: WebEngineListener? = null
    private var currentView: WebView? = null
    private val pending = PendingEngineCommands()
    private val jsHandlers = linkedMapOf<String, JsMessageHandler>()
    private var initialLoadConsumed = false

    init {
        jsHandlers.putAll(config.jsMessageHandlers)
    }

    override fun setListener(listener: WebEngineListener?) {
        this.listener = listener
    }

    fun bindView(view: WebView) {
        currentView = view
        configure(view)
        pending.markAttached()
        initialLoadConsumed = true
    }

    fun unbindView() {
        currentView = null
        pending.markDetached()
    }

    fun detachContent() {
        unbindView()
        try {
            androidxContent.detach()
        } catch (_: IllegalStateException) {
            // Already detached or closed.
        }
    }

    override fun loadUrl(url: String, headers: Map<String, String>) {
        pending.runOrQueue { currentView?.loadUrl(url, headers) }
    }

    override fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String) {
        pending.runOrQueue { currentView?.loadDataWithBaseURL(baseUrl, html, mimeType, encoding, null) }
    }

    override fun goBack() {
        pending.runOrQueue { currentView?.goBack() }
    }

    override fun goForward() {
        pending.runOrQueue { currentView?.goForward() }
    }

    override fun reload() {
        pending.runOrQueue { currentView?.reload() }
    }

    override fun stopLoading() {
        pending.runOrQueue { currentView?.stopLoading() }
    }

    override fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit) {
        pending.runOrQueue {
            val view = currentView
            if (view == null) {
                callback(Result.failure(IllegalStateException("WebView is not attached")))
            } else {
                view.evaluateJavascript(script) { value -> callback(Result.success(value)) }
            }
        }
    }

    override fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
        jsHandlers[name] = handler
        pending.runOrQueue { installHandler(name) }
    }

    override fun removeJsMessageHandler(name: String) {
        jsHandlers.remove(name)
        pending.runOrQueue { currentView?.removeJavascriptInterface(jsInterfaceName(name)) }
    }

    override fun onSurfaceAttached(token: Any) {
        // Binding happens from WebSurface once the native view exists.
    }

    override fun onSurfaceDetached() {
        unbindView()
    }

    override fun close() {
        pending.clear()
        currentView = null
        listener = null
        androidxContent.close()
    }

    private fun configure(view: WebView) {
        view.settings.javaScriptEnabled = config.javaScriptEnabled
        view.settings.domStorageEnabled = config.domStorageEnabled
        config.userAgent?.let { view.settings.userAgentString = it }
        jsHandlers.keys.forEach { name ->
            view.addJavascriptInterface(JsBridge(name), jsInterfaceName(name))
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val decision = listener?.onNavigationRequest(
                    NavigationRequest(
                        url = request.url.toString(),
                        isRedirect = request.isRedirect,
                        isForMainFrame = request.isForMainFrame,
                    ),
                ) ?: NavigationDecision.Allow
                return decision == NavigationDecision.Cancel
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                listener?.onUrlChanged(url)
                listener?.onLoadingChanged(true, 0f)
                listener?.onHistoryChanged(view.canGoBack(), view.canGoForward())
            }

            override fun onPageFinished(view: WebView, url: String?) {
                listener?.onUrlChanged(url)
                listener?.onTitleChanged(view.title)
                listener?.onLoadingChanged(false, 1f)
                listener?.onHistoryChanged(view.canGoBack(), view.canGoForward())
                jsHandlers.keys.forEach { installHandler(it) }
            }

            override fun onReceivedError(
                view: WebView,
                request: WebResourceRequest,
                error: WebResourceError,
            ) {
                if (request.isForMainFrame) {
                    listener?.onError(
                        WebError(
                            url = request.url.toString(),
                            code = error.errorCode,
                            description = error.description?.toString() ?: "WebView error",
                        ),
                    )
                }
            }
        }
        view.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                listener?.onLoadingChanged(newProgress < 100, newProgress / 100f)
            }

            override fun onReceivedTitle(view: WebView, title: String?) {
                listener?.onTitleChanged(title)
            }
        }
    }

    private fun installHandler(name: String) {
        val view = currentView ?: return
        view.addJavascriptInterface(JsBridge(name), jsInterfaceName(name))
        view.evaluateJavascript(installNamedHandlerScript(name), null)
    }

    private inner class JsBridge(private val name: String) {
        @JavascriptInterface
        fun postMessage(message: String) {
            listener?.onJsMessage(name, message)
        }
    }
}

internal fun WebViewBridge.asAndroidBridge(): AndroidWebViewBridge =
    AndroidWebViewBridge(webView = this, androidxBridge = this)
