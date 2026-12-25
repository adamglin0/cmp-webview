package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import java.awt.Canvas
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent

/**
 * Presents the native OS WebView inside a Compose Desktop [SwingPanel].
 */
@Composable
actual fun WebSurface(
    content: WebContent,
    modifier: Modifier,
) {
    WebSurface(content = content, modifier = modifier, bridgeUpdate = {})
}

/**
 * Desktop [WebSurface] overload exposing [DesktopWebViewBridge].
 */
@Composable
fun WebSurface(
    content: WebContent,
    modifier: Modifier = Modifier,
    bridgeUpdate: (DesktopWebViewBridge) -> Unit = {},
) {
    val token = WebSurfaceBinding(content)
    val engine = content.engine as DesktopWebEngine
    SwingPanel(
        modifier = modifier,
        factory = {
            NativeWebViewHost(engine, content, token).also { host ->
                bridgeUpdate(engine.bridge)
            }
        },
        update = { host ->
            engine.resize(host.width, host.height)
            bridgeUpdate(engine.bridge)
        },
    )
}

internal class NativeWebViewHost(
    private val engine: DesktopWebEngine,
    private val content: WebContent,
    private val token: Any,
) : Canvas() {
    init {
        addComponentListener(object : ComponentAdapter() {
            override fun componentResized(e: ComponentEvent) {
                engine.resize(width, height)
            }

            override fun componentShown(e: ComponentEvent) {
                engine.attach(this@NativeWebViewHost)
            }
        })
    }

    override fun addNotify() {
        super.addNotify()
        engine.attach(this)
    }

    override fun removeNotify() {
        if (content.ownsSurface(token) || content.isClosed || !content.isPresented) {
            engine.detach()
        }
        super.removeNotify()
    }
}
