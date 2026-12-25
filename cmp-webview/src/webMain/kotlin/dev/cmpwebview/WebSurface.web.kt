package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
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
    // HtmlElementView creates its element once, in [factory]. Keying on [content] makes a surface
    // that starts presenting a different session (for example a tab switch) release the previous
    // element and mount the new session's iframe.
    key(content) {
        val token = WebSurfaceBinding(content)
        val engine = content.engine as WebIFrameEngine
        val mountId = remember { engine.beginMount() }
        HtmlElementView(
            factory = {
                // Moving the retained iframe between containers keeps its document alive.
                engine.iframe.parentElement?.removeChild(engine.iframe)
                engine.iframe
            },
            modifier = modifier,
            update = {
                bridgeUpdate(engine.bridge)
            },
            onRelease = {
                // Only the newest mount may remove the iframe. When the session moves to another
                // surface, that surface mounts it first; this older release must leave it there.
                if (engine.isActiveMount(mountId) &&
                    (content.ownsSurface(token) || content.isClosed || !content.isPresented)
                ) {
                    engine.unmountIFrame()
                }
            },
        )
    }
}
