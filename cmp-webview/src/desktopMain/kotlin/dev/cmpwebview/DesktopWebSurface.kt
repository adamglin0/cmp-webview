package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.SwingPanel
import dev.cmpwebview.desktop.NativeWebViewRuntime
import java.awt.Canvas
import java.awt.event.ComponentAdapter
import java.awt.event.ComponentEvent
import java.awt.event.HierarchyBoundsAdapter
import java.awt.event.HierarchyEvent

/**
 * Presents the native OS WebView.
 *
 * On macOS with Skiko Metal, [DesktopWebRenderMode.Auto] uses WindowServer underlay compositing
 * so Compose overlays can draw above the page. Linux, Windows, software rendering, and failed
 * underlay setup keep the heavyweight [SwingPanel] host.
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
    WebSurface(
        content = content,
        modifier = modifier,
        renderMode = DesktopWebRenderMode.Auto,
        bridgeUpdate = bridgeUpdate,
    )
}

/**
 * Desktop [WebSurface] overload with an explicit [renderMode].
 *
 * Pass [DesktopWebRenderMode.Heavyweight] to keep the historical `SwingPanel` host even on
 * macOS Metal. [DesktopWebRenderMode.Underlay] falls back to heavyweight when Metal underlay
 * compositing cannot be enabled.
 */
@Composable
fun WebSurface(
    content: WebContent,
    modifier: Modifier = Modifier,
    renderMode: DesktopWebRenderMode,
    bridgeUpdate: (DesktopWebViewBridge) -> Unit = {},
) {
    // SwingPanel creates its Swing component once, in [factory]. Keying on [content] makes a
    // surface that starts presenting a different session (for example a tab switch) dispose the
    // previous host and create a host bound to the new session's engine.
    key(content, renderMode) {
        val token = WebSurfaceBinding(content)
        val engine = content.engine as DesktopWebEngine
        val resolved = resolveDesktopWebRenderMode(
            requested = renderMode,
            environment = currentDesktopRenderEnvironment(NativeWebViewRuntime.isAvailable()),
        )
        var useHeavyweight by remember(content, resolved) {
            mutableStateOf(resolved != DesktopWebRenderMode.Underlay)
        }
        if (!useHeavyweight) {
            MacUnderlayWebSurface(
                content = content,
                engine = engine,
                modifier = modifier,
                bridgeUpdate = bridgeUpdate,
                onFallback = { useHeavyweight = true },
            )
        } else {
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
                    engine.syncBounds(host)
                    bridgeUpdate(engine.bridge)
                },
            )
        }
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
                syncNativeBounds()
            }

            override fun componentMoved(e: ComponentEvent) {
                syncNativeBounds()
            }

            override fun componentShown(e: ComponentEvent) {
                engine.attach(this@NativeWebViewHost)
                syncNativeBounds()
            }

            override fun componentHidden(e: ComponentEvent) {
                if (engine.isAttachedTo(this@NativeWebViewHost)) {
                    engine.setBounds(0, 0, 0, 0)
                }
            }
        })
        addHierarchyBoundsListener(object : HierarchyBoundsAdapter() {
            override fun ancestorMoved(e: HierarchyEvent) {
                syncNativeBounds()
            }

            override fun ancestorResized(e: HierarchyEvent) {
                syncNativeBounds()
            }
        })
    }

    override fun addNotify() {
        super.addNotify()
        engine.attach(this)
        syncNativeBounds()
    }

    override fun removeNotify() {
        // Only detach if the native view is still attached to this host. If another host has
        // already taken the session over, leave it attached there.
        engine.detach(this)
        super.removeNotify()
    }

    private fun syncNativeBounds() {
        if (!engine.isAttachedTo(this)) return
        engine.syncBounds(this)
    }
}
