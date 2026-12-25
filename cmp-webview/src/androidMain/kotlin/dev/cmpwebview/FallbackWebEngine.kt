package dev.cmpwebview

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout

/**
 * Traditional `android.webkit.WebView` engine used when `androidx.web` is unavailable.
 *
 * The same [WebView] instance is retained across [WebSurface] attach/detach so moving the
 * surface or recreating the Activity host does not reload the page. If the view must be
 * destroyed, `saveState` / `restoreState` preserves history.
 */
@SuppressLint("SetJavaScriptEnabled")
internal class FallbackWebEngine(
    private val config: WebContentConfig,
) : WebEngine {
    private var listener: WebEngineListener? = null
    private var webView: WebView? = null
    private var savedState: Bundle? = null
    private val pending = PendingEngineCommands()
    private val jsHandlers = linkedMapOf<String, JsMessageHandler>()
    private var lastLoadedUrl: String? = null
    private var lastHtml: String? = null
    private var lastHtmlBase: String? = null

    init {
        jsHandlers.putAll(config.jsMessageHandlers)
    }

    override fun setListener(listener: WebEngineListener?) {
        this.listener = listener
    }

    fun obtainView(context: Context): WebView {
        val existing = webView
        if (existing != null) {
            if (existing.context === context || existing.context == context) {
                (existing.parent as? ViewGroup)?.removeView(existing)
                pending.markAttached()
                return existing
            }
            val state = Bundle()
            existing.saveState(state)
            savedState = state
            (existing.parent as? ViewGroup)?.removeView(existing)
            existing.destroy()
            webView = null
        }
        val view = WebView(context)
        configure(view)
        savedState?.let { view.restoreState(it) }
        webView = view
        pending.markAttached()
        return view
    }

    fun releaseView() {
        val view = webView ?: return
        val state = Bundle()
        view.saveState(state)
        savedState = state
        (view.parent as? ViewGroup)?.removeView(view)
        pending.markDetached()
    }

    override fun loadUrl(url: String, headers: Map<String, String>) {
        lastLoadedUrl = url
        lastHtml = null
        pending.runOrQueue {
            webView?.loadUrl(url, headers)
        }
    }

    override fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String) {
        lastHtml = html
        lastHtmlBase = baseUrl
        lastLoadedUrl = null
        pending.runOrQueue {
            webView?.loadDataWithBaseURL(baseUrl, html, mimeType, encoding, null)
        }
    }

    override fun goBack() {
        pending.runOrQueue { webView?.goBack() }
    }

    override fun goForward() {
        pending.runOrQueue { webView?.goForward() }
    }

    override fun reload() {
        pending.runOrQueue { webView?.reload() }
    }

    override fun stopLoading() {
        pending.runOrQueue { webView?.stopLoading() }
    }

    override fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit) {
        pending.runOrQueue {
            val view = webView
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
        pending.runOrQueue { webView?.removeJavascriptInterface(jsInterfaceName(name)) }
    }

    override fun onSurfaceAttached(token: Any) {
        // The WebView is created later by [obtainView]; keep commands queued until then.
    }

    override fun onSurfaceDetached() {
        releaseView()
    }

    override fun close() {
        pending.clear()
        webView?.apply {
            stopLoading()
            (parent as? ViewGroup)?.removeView(this)
            destroy()
        }
        webView = null
        savedState = null
        listener = null
    }

    private fun configure(view: WebView) {
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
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
        val view = webView ?: return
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

internal fun jsInterfaceName(handler: String): String = "CmpNative_$handler"

internal fun installNamedHandlerScript(name: String): String {
    val escaped = name.replace("\\", "\\\\").replace("'", "\\'")
    val native = jsInterfaceName(name)
    return """
        (function() {
          var name = '$escaped';
          if (!window[name]) { window[name] = {}; }
          window[name].postMessage = function(message) {
            var payload = (typeof message === 'string') ? message : JSON.stringify(message);
            $native.postMessage(payload);
          };
        })();
    """.trimIndent()
}
