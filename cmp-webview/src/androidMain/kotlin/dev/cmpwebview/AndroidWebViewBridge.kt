package dev.cmpwebview

import android.webkit.WebView

/**
 * Escape hatch for Android callers that need the underlying [WebView] while a [WebSurface]
 * is presenting a [WebContent].
 *
 * Analogous to `androidx.web.compose.WebViewBridge`. When the device supports
 * `androidx.web`, [androidxBridge] is the Google bridge and [webView] is that same view.
 * On the fallback path, [webView] is the retained `android.webkit.WebView`.
 */
class AndroidWebViewBridge internal constructor(
    val webView: WebView,
    val androidxBridge: androidx.web.compose.WebViewBridge? = null,
)

/**
 * Escape hatch for `WebChromeClient` callbacks that are not yet on [WebContent].
 *
 * Analogous to `androidx.web.compose.WebChromeClientBridge`.
 */
open class AndroidWebChromeClientBridge : androidx.web.compose.WebChromeClientBridge()
