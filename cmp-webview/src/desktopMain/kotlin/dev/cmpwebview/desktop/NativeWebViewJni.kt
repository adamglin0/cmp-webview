package dev.cmpwebview.desktop

/**
 * JNI entry points implemented by the platform C/ObjC/C++ shims.
 *
 * Callbacks from native code invoke [NativeWebViewListener] on an engine thread; the desktop
 * engine marshals them onto the Compose/AWT thread.
 */
internal object NativeWebViewJni {
    external fun nativeCreate(listener: NativeWebViewListener): Long
    external fun nativeDestroy(handle: Long)
    external fun nativeLoadUrl(handle: Long, url: String, headerKeys: Array<String>, headerValues: Array<String>)
    external fun nativeLoadHtml(handle: Long, html: String, baseUrl: String?)
    external fun nativeGoBack(handle: Long)
    external fun nativeGoForward(handle: Long)
    external fun nativeReload(handle: Long)
    external fun nativeStopLoading(handle: Long)
    external fun nativeEvaluateJavaScript(handle: Long, script: String, requestId: Int)
    external fun nativeAddJsHandler(handle: Long, name: String)
    external fun nativeRemoveJsHandler(handle: Long, name: String)
    external fun nativeAttach(handle: Long, awtComponent: java.awt.Component)
    external fun nativeDetach(handle: Long)
    external fun nativeResize(handle: Long, width: Int, height: Int)
    external fun nativeSetBounds(handle: Long, x: Int, y: Int, width: Int, height: Int)
    external fun nativeGetViewHandle(handle: Long): Long
    external fun nativeEngineName(): String
    external fun nativeAttachUnderlay(handle: Long, awtComponent: java.awt.Component): Boolean
    external fun nativeUnderlayAvailable(awtComponent: java.awt.Component): Boolean
    external fun nativeForwardPointer(
        handle: Long,
        type: Int,
        x: Int,
        y: Int,
        button: Int,
        dx: Float,
        dy: Float,
        modifiers: Int,
    ): Boolean
    external fun nativeSetWebViewFocused(handle: Long, focused: Boolean)
}

/**
 * Receives native WebView events. Method names are part of the JNI contract.
 */
interface NativeWebViewListener {
    fun onUrlChanged(url: String?)
    fun onTitleChanged(title: String?)
    fun onLoadingChanged(isLoading: Boolean, progress: Float)
    fun onHistoryChanged(canGoBack: Boolean, canGoForward: Boolean)
    fun onError(url: String?, code: Int, description: String)
    fun onNavigationRequest(url: String, isRedirect: Boolean, isMainFrame: Boolean): Boolean
    fun onJsMessage(name: String, message: String)
    fun onJavaScriptResult(requestId: Int, result: String?, error: String?)
}
