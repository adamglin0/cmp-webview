package dev.cmpwebview

import platform.WebKit.WKWebView

/**
 * Escape hatch exposing the retained [WKWebView] that backs an iOS [WebContent].
 */
class IosWebViewBridge internal constructor(
    val wkWebView: WKWebView,
)
