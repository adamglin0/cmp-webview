package dev.cmpwebview

import dev.cmpwebview.desktop.NativeWebViewJni
import dev.cmpwebview.desktop.NativeWebViewListener
import dev.cmpwebview.desktop.NativeWebViewRuntime
import java.awt.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.swing.SwingUtilities

internal class DesktopWebEngine(
    private val config: WebContentConfig,
) : WebEngine {
    private var listener: WebEngineListener? = null
    private val jsHandlers = linkedMapOf<String, JsMessageHandler>()
    private val jsCallbacks = ConcurrentHashMap<Int, (Result<String?>) -> Unit>()
    private val nextRequestId = AtomicInteger(1)
    private val pending = mutableListOf<() -> Unit>()
    private var attachedComponent: Component? = null
    private var underlayAttached: Boolean = false

    val handle: Long
    val bridge: DesktopWebViewBridge

    init {
        check(NativeWebViewRuntime.isAvailable()) {
            "Native desktop WebView is unavailable: ${NativeWebViewRuntime.errorMessage()}"
        }
        jsHandlers.putAll(config.jsMessageHandlers)
        handle = NativeWebViewJni.nativeCreate(NativeListener())
        bridge = DesktopWebViewBridge(NativeWebViewJni.nativeGetViewHandle(handle), NativeWebViewJni.nativeEngineName())
        jsHandlers.keys.forEach { NativeWebViewJni.nativeAddJsHandler(handle, it) }
    }

    override fun setListener(listener: WebEngineListener?) {
        this.listener = listener
    }

    fun attach(component: Component) {
        attachedComponent = component
        underlayAttached = false
        NativeWebViewJni.nativeAttach(handle, component)
        syncBounds(component)
        flushPending()
    }

    /**
     * Places WKWebView beneath the Skiko Metal layer. Returns false when Metal is unavailable
     * so [DesktopWebSurface] can fall back to the heavyweight [javax.swing.SwingPanel] host.
     */
    fun attachUnderlay(component: Component): Boolean {
        return try {
            if (!NativeWebViewJni.nativeUnderlayAvailable(component)) {
                return false
            }
            val attached = NativeWebViewJni.nativeAttachUnderlay(handle, component)
            if (!attached) return false
            attachedComponent = component
            underlayAttached = true
            flushPending()
            true
        } catch (_: UnsatisfiedLinkError) {
            false
        } catch (_: Throwable) {
            false
        }
    }

    fun isUnderlayAttached(): Boolean = underlayAttached

    fun detach() {
        detach(null)
    }

    /**
     * Detaches the native view, but only if [component] is the host it is currently attached to
     * (or [component] is `null` for an unconditional detach).
     *
     * When a [WebContent] moves between surfaces, the new host can attach before the old host is
     * disposed. The old host's disposal must not hide the view that the new host just attached.
     */
    fun detach(component: Component?) {
        if (component != null && attachedComponent !== component) {
            return
        }
        attachedComponent = null
        underlayAttached = false
        NativeWebViewJni.nativeDetach(handle)
        try {
            NativeWebViewJni.nativeSetWebViewFocused(handle, false)
        } catch (_: UnsatisfiedLinkError) {
        }
    }

    fun isAttachedTo(component: Component): Boolean = attachedComponent === component

    fun resize(width: Int, height: Int) {
        NativeWebViewJni.nativeResize(handle, width.coerceAtLeast(1), height.coerceAtLeast(1))
    }

    fun setBounds(x: Int, y: Int, width: Int, height: Int) {
        try {
            NativeWebViewJni.nativeSetBounds(handle, x, y, width, height)
        } catch (_: UnsatisfiedLinkError) {
            resize(width, height)
        }
    }

    fun syncBounds(component: Component) {
        val bounds = hostBoundsInWindowContent(component)
        setBounds(bounds.x, bounds.y, bounds.width, bounds.height)
    }

    fun setUnderlayBounds(bounds: HostBounds) {
        setBounds(bounds.x, bounds.y, bounds.width, bounds.height)
    }

    fun forwardPointer(
        type: Int,
        x: Int,
        y: Int,
        button: Int = 0,
        dx: Float = 0f,
        dy: Float = 0f,
        modifiers: Int = 0,
    ) {
        if (!underlayAttached) return
        try {
            NativeWebViewJni.nativeForwardPointer(handle, type, x, y, button, dx, dy, modifiers)
        } catch (_: UnsatisfiedLinkError) {
        }
    }

    fun setWebViewFocused(focused: Boolean) {
        if (!underlayAttached && focused) return
        try {
            NativeWebViewJni.nativeSetWebViewFocused(handle, focused)
        } catch (_: UnsatisfiedLinkError) {
        }
    }

    override fun loadUrl(url: String, headers: Map<String, String>) {
        runOnEngine {
            NativeWebViewJni.nativeLoadUrl(
                handle,
                url,
                headers.keys.toTypedArray(),
                headers.values.toTypedArray(),
            )
        }
    }

    override fun loadHtml(html: String, baseUrl: String?, mimeType: String, encoding: String) {
        runOnEngine { NativeWebViewJni.nativeLoadHtml(handle, html, baseUrl) }
    }

    override fun goBack() = runOnEngine { NativeWebViewJni.nativeGoBack(handle) }

    override fun goForward() = runOnEngine { NativeWebViewJni.nativeGoForward(handle) }

    override fun reload() = runOnEngine { NativeWebViewJni.nativeReload(handle) }

    override fun stopLoading() = runOnEngine { NativeWebViewJni.nativeStopLoading(handle) }

    override fun evaluateJavaScript(script: String, callback: (Result<String?>) -> Unit) {
        val id = nextRequestId.getAndIncrement()
        jsCallbacks[id] = callback
        runOnEngine { NativeWebViewJni.nativeEvaluateJavaScript(handle, script, id) }
    }

    override fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
        jsHandlers[name] = handler
        runOnEngine { NativeWebViewJni.nativeAddJsHandler(handle, name) }
    }

    override fun removeJsMessageHandler(name: String) {
        jsHandlers.remove(name)
        runOnEngine { NativeWebViewJni.nativeRemoveJsHandler(handle, name) }
    }

    override fun onSurfaceAttached(token: Any) {}

    override fun onSurfaceDetached() {
        // Embedding is tied to the Swing host lifecycle: [NativeWebViewHost.removeNotify] detaches
        // the native view when the host that currently holds it is disposed. Detaching here as well
        // raced with a replacement host that had already attached the same session.
    }

    override fun close() {
        pending.clear()
        jsCallbacks.clear()
        listener = null
        NativeWebViewJni.nativeDestroy(handle)
    }

    private fun flushPending() {
        val queued = pending.toList()
        pending.clear()
        queued.forEach { it() }
    }

    private fun runOnEngine(block: () -> Unit) {
        if (attachedComponent == null) {
            pending += block
        } else {
            block()
        }
    }

    private inner class NativeListener : NativeWebViewListener {
        override fun onUrlChanged(url: String?) = dispatch { listener?.onUrlChanged(url) }

        override fun onTitleChanged(title: String?) = dispatch { listener?.onTitleChanged(title) }

        override fun onLoadingChanged(isLoading: Boolean, progress: Float) =
            dispatch { listener?.onLoadingChanged(isLoading, progress) }

        override fun onHistoryChanged(canGoBack: Boolean, canGoForward: Boolean) =
            dispatch { listener?.onHistoryChanged(canGoBack, canGoForward) }

        override fun onError(url: String?, code: Int, description: String) =
            dispatch { listener?.onError(WebError(url, code, description)) }

        override fun onNavigationRequest(url: String, isRedirect: Boolean, isMainFrame: Boolean): Boolean {
            val decision = listener?.onNavigationRequest(
                NavigationRequest(url = url, isRedirect = isRedirect, isForMainFrame = isMainFrame),
            ) ?: NavigationDecision.Allow
            return decision == NavigationDecision.Allow
        }

        override fun onJsMessage(name: String, message: String) = dispatch {
            listener?.onJsMessage(name, message)
        }

        override fun onJavaScriptResult(requestId: Int, result: String?, error: String?) {
            val callback = jsCallbacks.remove(requestId) ?: return
            dispatch {
                if (error != null) callback(Result.failure(RuntimeException(error)))
                else callback(Result.success(result))
            }
        }

        private fun dispatch(block: () -> Unit) {
            if (SwingUtilities.isEventDispatchThread()) block()
            else SwingUtilities.invokeLater(block)
        }
    }
}

internal actual fun createPlatformWebEngine(config: WebContentConfig): WebEngine = DesktopWebEngine(config)
