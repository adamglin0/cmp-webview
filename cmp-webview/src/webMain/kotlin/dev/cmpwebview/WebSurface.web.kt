package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.HtmlElementView

/**
 * Presents the retained iframe owned by [content] through Compose HTML interop.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun WebSurface(
    content: WebContent,
    modifier: Modifier,
) {
    WebSurface(content = content, modifier = modifier, bridgeUpdate = {})
}

/**
 * Web [WebSurface] overload exposing [WebIFrameBridge].
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun WebSurface(
    content: WebContent,
    modifier: Modifier = Modifier,
    bridgeUpdate: (WebIFrameBridge) -> Unit = {},
) {
    val token = WebSurfaceBinding(content)
    val engine = content.engine as WebIFrameEngine
    HtmlElementView(
        factory = {
            engine.iframe.parentElement?.removeChild(engine.iframe)
            engine.iframe
        },
        modifier = modifier,
        update = {
            bridgeUpdate(engine.bridge)
        },
        onRelease = {
            if (content.ownsSurface(token) || content.isClosed || !content.isPresented) {
                engine.iframe.parentElement?.removeChild(engine.iframe)
            }
        },
    )
}
