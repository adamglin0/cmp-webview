package dev.cmpwebview

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.ObjCSignatureOverride
import platform.Foundation.NSError
import platform.Foundation.NSMutableURLRequest
import platform.Foundation.NSURL
import platform.Foundation.NSURLRequest
import platform.Foundation.addValue
import platform.WebKit.WKNavigation
import platform.WebKit.WKNavigationAction
import platform.WebKit.WKNavigationActionPolicy
import platform.WebKit.WKNavigationDelegateProtocol
import platform.WebKit.WKScriptMessage
import platform.WebKit.WKScriptMessageHandlerProtocol
import platform.WebKit.WKUIDelegateProtocol
import platform.WebKit.WKUserContentController
import platform.WebKit.WKUserScript
import platform.WebKit.WKUserScriptInjectionTime
import platform.WebKit.WKWebView
import platform.WebKit.WKWebViewConfiguration
import platform.WebKit.javaScriptEnabled
import platform.darwin.NSObject

@OptIn(ExperimentalForeignApi::class)
internal class IosWebEngine(
    private val config: WebContentConfig,
) : WebEngine {
    private var listener: WebEngineListener? = null
    private val jsHandlers = linkedMapOf<String, JsMessageHandler>()
    private val navigationDelegate = NavigationDelegate()
    private val uiDelegate = UiDelegate()
    private val scriptHandler = ScriptMessageHandler()

    val webView: WKWebView

    init {
        jsHandlers.putAll(config.jsMessageHandlers)
        val configuration = WKWebViewConfiguration()
        configuration.preferences.javaScriptEnabled = config.javaScriptEnabled
        webView = WKWebView(frame = platform.CoreGraphics.CGRectMake(0.0, 0.0, 0.0, 0.0), configuration = configuration)
        webView.navigationDelegate = navigationDelegate
        webView.UIDelegate = uiDelegate
        config.userAgent?.let { webView.customUserAgent = it }
        jsHandlers.keys.forEach { registerHandler(it) }
    }

    val bridge: IosWebViewBridge = IosWebViewBridge(webView)

    override fun setListener(listener: WebEngineListener?) {
        this.listener = listener
    }

    override fun loadUrl(url: String, headers: Map<String, String>) {
        val nsUrl = NSURL.URLWithString(url) ?: return
        val request = NSMutableURLRequest(uRL = nsUrl)
        headers.forEach { (key, value) ->
            request.addValue(value, forHTTPHeaderField = key)
        }
        webView.loadRequest(request)
    }

    override fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String) {
        val base = baseUrl?.let { NSURL.URLWithString(it) }
        webView.loadHTMLString(html, baseURL = base)
    }

    override fun goBack() {
        if (webView.canGoBack) webView.goBack()
    }

    override fun goForward() {
        if (webView.canGoForward) webView.goForward()
    }

    override fun reload() {
        webView.reload()
    }

    override fun stopLoading() {
        webView.stopLoading()
    }

    override fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit) {
        webView.evaluateJavaScript(script) { result, error ->
            if (error != null) {
                callback(Result.failure(RuntimeException(error.localizedDescription)))
            } else {
                callback(Result.success(result?.toString()))
            }
        }
    }

    override fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
        jsHandlers[name] = handler
        registerHandler(name)
    }

    override fun removeJsMessageHandler(name: String) {
        jsHandlers.remove(name)
        webView.configuration.userContentController.removeScriptMessageHandlerForName(name)
    }

    override fun onSurfaceAttached(token: Any) {
        webView.navigationDelegate = navigationDelegate
        webView.UIDelegate = uiDelegate
    }

    override fun onSurfaceDetached() {
        webView.removeFromSuperview()
    }

    override fun close() {
        webView.stopLoading()
        webView.navigationDelegate = null
        webView.UIDelegate = null
        jsHandlers.keys.toList().forEach { name ->
            webView.configuration.userContentController.removeScriptMessageHandlerForName(name)
        }
        webView.removeFromSuperview()
        listener = null
        jsHandlers.clear()
    }

    private fun registerHandler(name: String) {
        val controller: WKUserContentController = webView.configuration.userContentController
        controller.removeScriptMessageHandlerForName(name)
        controller.addScriptMessageHandler(scriptHandler, name)
        val source = JsBridgeScripts.installHandler(name)
        val script = WKUserScript(
            source = source,
            injectionTime = WKUserScriptInjectionTime.WKUserScriptInjectionTimeAtDocumentEnd,
            forMainFrameOnly = true,
        )
        controller.addUserScript(script)
    }

    private inner class NavigationDelegate : NSObject(), WKNavigationDelegateProtocol {
        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didStartProvisionalNavigation: WKNavigation?) {
            listener?.onUrlChanged(webView.URL?.absoluteString)
            listener?.onLoadingChanged(true, 0.1f)
            listener?.onHistoryChanged(webView.canGoBack, webView.canGoForward)
        }

        @ObjCSignatureOverride
        override fun webView(webView: WKWebView, didFinishNavigation: WKNavigation?) {
            listener?.onUrlChanged(webView.URL?.absoluteString)
            listener?.onTitleChanged(webView.title)
            listener?.onLoadingChanged(false, 1f)
            listener?.onHistoryChanged(webView.canGoBack, webView.canGoForward)
            jsHandlers.keys.forEach { name ->
                webView.evaluateJavaScript(JsBridgeScripts.installHandler(name), completionHandler = null)
            }
        }

        @ObjCSignatureOverride
        override fun webView(
            webView: WKWebView,
            didFailNavigation: WKNavigation?,
            withError: NSError,
        ) {
            listener?.onError(
                WebError(
                    url = webView.URL?.absoluteString,
                    code = withError.code.toInt(),
                    description = withError.localizedDescription,
                ),
            )
        }

        @ObjCSignatureOverride
        override fun webView(
            webView: WKWebView,
            didFailProvisionalNavigation: WKNavigation?,
            withError: NSError,
        ) {
            listener?.onError(
                WebError(
                    url = webView.URL?.absoluteString,
                    code = withError.code.toInt(),
                    description = withError.localizedDescription,
                ),
            )
        }

        override fun webView(
            webView: WKWebView,
            decidePolicyForNavigationAction: WKNavigationAction,
            decisionHandler: (WKNavigationActionPolicy) -> Unit,
        ) {
            val url = decidePolicyForNavigationAction.request.URL?.absoluteString ?: ""
            val decision = listener?.onNavigationRequest(
                NavigationRequest(
                    url = url,
                    isForMainFrame = decidePolicyForNavigationAction.targetFrame?.mainFrame ?: true,
                ),
            ) ?: NavigationDecision.Allow
            decisionHandler(
                if (decision == NavigationDecision.Allow) {
                    WKNavigationActionPolicy.WKNavigationActionPolicyAllow
                } else {
                    WKNavigationActionPolicy.WKNavigationActionPolicyCancel
                },
            )
        }
    }

    private inner class UiDelegate : NSObject(), WKUIDelegateProtocol

    private inner class ScriptMessageHandler : NSObject(), WKScriptMessageHandlerProtocol {
        override fun userContentController(
            userContentController: WKUserContentController,
            didReceiveScriptMessage: WKScriptMessage,
        ) {
            val name = didReceiveScriptMessage.name
            val body = didReceiveScriptMessage.body.toString()
            listener?.onJsMessage(name, body)
        }
    }
}

internal actual fun createPlatformWebEngine(config: WebContentConfig): WebEngine = IosWebEngine(config)
