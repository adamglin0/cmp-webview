package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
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
    // SwingPanel creates its Swing component once, in [factory]. Keying on [content] makes a
    // surface that starts presenting a different session (for example a tab switch) dispose the
    // previous host and create a host bound to the new session's engine.
    key(content) {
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
                // Re-attach if this host lost the native view, e.g. after the session was
                // detached while the host stayed in the hierarchy.
                if (!engine.isAttachedTo(host) && host.isDisplayable) {
                    engine.attach(host)
                }
                engine.resize(host.width, host.height)
                bridgeUpdate(engine.bridge)
            },
        )
    }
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
        // Only detach if the native view is still attached to this host. If another host has
        // already taken the session over, leave it attached there.
        engine.detach(this)
        super.removeNotify()
    }
}
