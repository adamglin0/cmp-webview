package dev.cmpwebview

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine

/**
 * Persistent web session state, independent of any single [WebSurface], Activity, or window.
 *
 * Modeled after `androidx.web.WebContent`: the engine, history, cookies/DOM, and JavaScript
 * bridges live here, while [WebSurface] is only the presentation surface. Call [close] when the
 * session is permanently retired. [retainWebContent] does this automatically.
 *
 * Observable properties ([url], [title], [isLoading], [progress], [canGoBack], [canGoForward],
 * [lastError]) are Compose snapshot state and can be read from composables.
 */
@Stable
class WebContent internal constructor(
    /** Configuration this session was created with. */
    val config: WebContentConfig,
    internal val engine: WebEngine,
) : AutoCloseable {

    private var closed: Boolean = false
    private var surfaceToken: Any? = null
    private val extraJsHandlers = linkedMapOf<String, JsMessageHandler>()

    /** Current document URL, or `null` before the first successful navigation. */
    var url: String? by mutableStateOf(null)
        private set

    /** Current document title, or `null` if the engine has not reported one. */
    var title: String? by mutableStateOf(null)
        private set

    /** `true` while a load is in flight. */
    var isLoading: Boolean by mutableStateOf(false)
        private set

    /** Load progress in `0f..1f`. */
    var progress: Float by mutableFloatStateOf(0f)
        private set

    /** Whether [goBack] can navigate to a previous history entry. */
    var canGoBack: Boolean by mutableStateOf(false)
        private set

    /** Whether [goForward] can navigate to a later history entry. */
    var canGoForward: Boolean by mutableStateOf(false)
        private set

    /** Last load error, cleared when a new load starts. */
    var lastError: WebError? by mutableStateOf(null)
        private set

    /** `true` after [close] has been called. */
    val isClosed: Boolean
        get() = closed

    /** `true` while a [WebSurface] currently presents this session. */
    val isPresented: Boolean
        get() = surfaceToken != null

    private val listener = object : WebEngineListener {
        override fun onUrlChanged(url: String?) {
            if (!closed) {
                updateUrl(url)
            }
        }

        override fun onTitleChanged(title: String?) {
            if (!closed) {
                updateTitle(title)
            }
        }

        override fun onLoadingChanged(isLoading: Boolean, progress: Float) {
            if (!closed) {
                updateLoading(isLoading, progress)
            }
        }

        override fun onHistoryChanged(canGoBack: Boolean, canGoForward: Boolean) {
            if (!closed) {
                updateHistory(canGoBack, canGoForward)
            }
        }

        override fun onError(error: WebError) {
            if (!closed) {
                lastError = error
                isLoading = false
            }
        }

        override fun onNavigationRequest(request: NavigationRequest): NavigationDecision {
            if (closed) return NavigationDecision.Cancel
            return config.navigationPolicy.decide(request)
        }

        override fun onJsMessage(handlerName: String, message: String) {
            if (closed) return
            extraJsHandlers[handlerName]?.onMessage(message)
                ?: config.jsMessageHandlers[handlerName]?.onMessage(message)
        }
    }

    init {
        engine.setListener(listener)
        config.jsMessageHandlers.forEach { (name, handler) ->
            engine.addJsMessageHandler(name, handler)
        }
        when {
            config.initialHtml != null -> loadHtml(config.initialHtml, config.initialHtmlBaseUrl)
            config.initialUrl != null -> loadUrl(config.initialUrl, config.additionalHttpHeaders)
        }
    }

    /**
     * Loads [url], optionally with [headers]. When [headers] is empty, [WebContentConfig.additionalHttpHeaders]
     * is used.
     */
    fun loadUrl(url: String, headers: Map<String, String> = emptyMap()) {
        checkOpen()
        lastError = null
        val resolved = headers.ifEmpty { config.additionalHttpHeaders }
        engine.loadUrl(url, resolved)
    }

    /**
     * Loads an HTML string. [baseUrl] is used to resolve relative resources.
     */
    fun loadHtml(
        html: String,
        baseUrl: String? = null,
        mimeType: String = "text/html",
        encoding: String = "utf-8",
    ) {
        checkOpen()
        lastError = null
        engine.loadHtml(html, baseUrl, mimeType, encoding)
    }

    /** Navigates back in session history if [canGoBack] is `true`. */
    fun goBack() {
        checkOpen()
        engine.goBack()
    }

    /** Navigates forward in session history if [canGoForward] is `true`. */
    fun goForward() {
        checkOpen()
        engine.goForward()
    }

    /** Reloads the current document. */
    fun reload() {
        checkOpen()
        engine.reload()
    }

    /** Stops the in-flight load, if any. */
    fun stopLoading() {
        checkOpen()
        engine.stopLoading()
    }

    /**
     * Evaluates [script] in the current page and returns the engine's string result.
     *
     * The exact encoding of the result is platform-defined (Android returns a JSON-encoded value).
     */
    suspend fun evaluateJavaScript(script: String): String? = suspendCancellableCoroutine { cont ->
        checkOpen()
        engine.evaluateJavaScript(script) { result ->
            result.fold(
                onSuccess = { value -> if (cont.isActive) cont.resume(value) },
                onFailure = { error -> if (cont.isActive) cont.resumeWithException(error) },
            )
        }
    }

    /**
     * Evaluates [script] and delivers the result to [callback]. Prefer the suspending overload
     * from coroutines.
     */
    fun evaluateJavaScript(script: String, callback: (String?) -> Unit) {
        checkOpen()
        engine.evaluateJavaScript(script) { result ->
            callback(result.getOrNull())
        }
    }

    /**
     * Registers or replaces a JS message handler after construction.
     *
     * Handlers added here take precedence over those supplied in [WebContentConfig].
     */
    fun addJsMessageHandler(name: String, handler: JsMessageHandler) {
        checkOpen()
        extraJsHandlers[name] = handler
        engine.addJsMessageHandler(name, handler)
    }

    /** Removes a handler previously added with [addJsMessageHandler] or configuration. */
    fun removeJsMessageHandler(name: String) {
        extraJsHandlers.remove(name)
        if (!closed) {
            engine.removeJsMessageHandler(name)
        }
    }

    /**
     * Permanently destroys the underlying engine. Safe to call more than once. After closing,
     * other methods throw [IllegalStateException].
     */
    override fun close() {
        if (closed) return
        closed = true
        surfaceToken = null
        engine.setListener(null)
        engine.close()
        isLoading = false
    }

    internal fun claimSurface(token: Any) {
        checkOpen()
        surfaceToken = token
        engine.onSurfaceAttached(token)
    }

    internal fun releaseSurface(token: Any) {
        if (closed) return
        if (surfaceToken === token) {
            surfaceToken = null
            engine.onSurfaceDetached()
        }
    }

    internal fun ownsSurface(token: Any): Boolean = !closed && surfaceToken === token

    private fun updateUrl(value: String?) {
        url = value
    }

    private fun updateTitle(value: String?) {
        title = value
    }

    private fun updateLoading(loading: Boolean, value: Float) {
        isLoading = loading
        progress = value.coerceIn(0f, 1f)
    }

    private fun updateHistory(back: Boolean, forward: Boolean) {
        canGoBack = back
        canGoForward = forward
    }

    private fun checkOpen() {
        check(!closed) { "WebContent is closed." }
    }

    /**
     * Builder for [WebContent], analogous to `androidx.web.WebContent.Builder`.
     */
    class Builder {
        private val configBuilder = WebContentConfig.Builder()

        var javaScriptEnabled: Boolean
            get() = configBuilder.javaScriptEnabled
            set(value) {
                configBuilder.javaScriptEnabled = value
            }

        var domStorageEnabled: Boolean
            get() = configBuilder.domStorageEnabled
            set(value) {
                configBuilder.domStorageEnabled = value
            }

        var userAgent: String?
            get() = configBuilder.userAgent
            set(value) {
                configBuilder.userAgent = value
            }

        var initialUrl: String?
            get() = configBuilder.initialUrl
            set(value) {
                configBuilder.initialUrl = value
            }

        var initialHtml: String?
            get() = configBuilder.initialHtml
            set(value) {
                configBuilder.initialHtml = value
            }

        var initialHtmlBaseUrl: String?
            get() = configBuilder.initialHtmlBaseUrl
            set(value) {
                configBuilder.initialHtmlBaseUrl = value
            }

        var navigationPolicy: NavigationPolicy
            get() = configBuilder.navigationPolicy
            set(value) {
                configBuilder.navigationPolicy = value
            }

        fun addHttpHeader(name: String, value: String): Builder = apply {
            configBuilder.addHttpHeader(name, value)
        }

        fun setAdditionalHttpHeaders(headers: Map<String, String>): Builder = apply {
            configBuilder.setAdditionalHttpHeaders(headers)
        }

        fun addJsMessageHandler(name: String, handler: JsMessageHandler): Builder = apply {
            configBuilder.addJsMessageHandler(name, handler)
        }

        fun setConfig(config: WebContentConfig): Builder = apply {
            javaScriptEnabled = config.javaScriptEnabled
            domStorageEnabled = config.domStorageEnabled
            userAgent = config.userAgent
            initialUrl = config.initialUrl
            initialHtml = config.initialHtml
            initialHtmlBaseUrl = config.initialHtmlBaseUrl
            navigationPolicy = config.navigationPolicy
            setAdditionalHttpHeaders(config.additionalHttpHeaders)
            config.jsMessageHandlers.forEach { (name, handler) ->
                addJsMessageHandler(name, handler)
            }
        }

        /** Creates the session and starts any initial load. */
        fun build(): WebContent = createWebContent(configBuilder.build())
    }
}

/**
 * Creates a [WebContent] session configured by [block].
 */
fun WebContent(block: WebContentConfig.Builder.() -> Unit = {}): WebContent =
    WebContent.Builder().apply {
        val built = WebContentConfig.Builder().apply(block).build()
        setConfig(built)
    }.build()

internal fun createWebContent(config: WebContentConfig): WebContent =
    WebContent(config, createPlatformWebEngine(config))

/**
 * Test / internal factory that injects a fake engine.
 */
internal fun createWebContent(config: WebContentConfig, engine: WebEngine): WebContent =
    WebContent(config, engine)
