package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import kotlinx.cinterop.ExperimentalForeignApi
import platform.UIKit.UIView

/**
 * Presents the retained [platform.WebKit.WKWebView] owned by [content].
 *
 * The same native view is re-parented when this surface enters composition, so tab switches
 * and layout moves do not reload the page.
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun WebSurface(
    content: WebContent,
    modifier: Modifier,
) {
    WebSurface(content = content, modifier = modifier, bridgeUpdate = {})
}

/**
 * iOS [WebSurface] overload exposing [IosWebViewBridge].
 */
@OptIn(ExperimentalForeignApi::class)
@Composable
fun WebSurface(
    content: WebContent,
    modifier: Modifier = Modifier,
    bridgeUpdate: (IosWebViewBridge) -> Unit = {},
) {
    val token = WebSurfaceBinding(content)
    val engine = content.engine as IosWebEngine
    UIKitView(
        factory = {
            engine.webView.removeFromSuperview()
            engine.webView
        },
        modifier = modifier,
        update = {
            bridgeUpdate(engine.bridge)
        },
        onRelease = { view: UIView ->
            if (content.ownsSurface(token) || content.isClosed || !content.isPresented) {
                view.removeFromSuperview()
            }
        },
        properties = UIKitInteropProperties(
            isInteractive = true,
            isNativeAccessibilityEnabled = true,
        ),
    )
}
