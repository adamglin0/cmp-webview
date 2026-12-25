@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.cmpwebview

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.LocalAwtWindow
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import java.awt.AWTEvent
import java.awt.Component
import java.awt.Container
import java.awt.Toolkit
import java.awt.Window
import java.awt.event.AWTEventListener
import java.awt.event.MouseEvent

/**
 * Lightweight macOS underlay surface.
 *
 * Z-order: native code inserts a clipped `WKWebView` container below Skiko's `CAMetalLayer`.
 * This node punches a [BlendMode.Clear] hole so WindowServer composites the live page through
 * the transparent Metal drawable. Compose siblings drawn after [WebSurface] stay on top.
 *
 * Input: the underlay container returns nil from `hitTest:`, so AppKit delivers every click to
 * AWT/Skiko. Compose hit-testing then decides the target. Events reach this node only when no
 * later overlay consumed them; those events are forwarded into `WKWebView`. Overlay clicks never
 * enter this path. After a WebView press, native code makes `WKWebView` first responder so
 * keyboard and IME stay in WebKit. A window AWT listener restores the AWT first responder when
 * a press is not claimed by this surface, including Compose overlays drawn above the WebView.
 */
@Composable
internal fun MacUnderlayWebSurface(
    content: WebContent,
    engine: DesktopWebEngine,
    modifier: Modifier,
    bridgeUpdate: (DesktopWebViewBridge) -> Unit,
    onFallback: () -> Unit,
) {
    val window = LocalAwtWindow.current
    val density = LocalDensity.current.density
    val windowSize = LocalWindowInfo.current.containerSize
    var lastBounds by remember(content) { mutableStateOf(HostBounds(0, 0, 0, 0)) }
    var attached by remember(content) { mutableStateOf(false) }
    val pressClaim = remember(content) { UnderlayPressClaim() }

    LaunchedEffect(content, window) {
        if (window == null) {
            onFallback()
            return@LaunchedEffect
        }
        enableMacLiveResize()
        enableSkiaLayerTransparency(window)
        var ok = false
        repeat(25) {
            if (window.isDisplayable && engine.attachUnderlay(window)) {
                ok = true
                return@repeat
            }
            delay(40)
        }
        if (!ok) {
            onFallback()
            return@LaunchedEffect
        }
        attached = true
        // Initial layout usually runs before attachUnderlay finishes. Apply the bounds
        // captured by onGloballyPositioned so WKWebView is not left hidden until resize.
        if (lastBounds.width > 0 && lastBounds.height > 0) {
            engine.setUnderlayBounds(lastBounds)
        }
        bridgeUpdate(engine.bridge)
    }

    DisposableEffect(content, window, attached) {
        if (!attached || window == null) {
            return@DisposableEffect onDispose { }
        }
        val listener = AWTEventListener { event ->
            if (event.id != MouseEvent.MOUSE_PRESSED) return@AWTEventListener
            val mouse = event as? MouseEvent ?: return@AWTEventListener
            if (mouse.component == null) return@AWTEventListener
            val sourceWindow = javax.swing.SwingUtilities.getWindowAncestor(mouse.component) ?: mouse.component as? Window
            if (sourceWindow !== window) return@AWTEventListener
            // Clear the claim first. Compose overlay presses never reach WebSurface
            // pointerInput, so invokeLater restores AWT/Compose focus unless this
            // surface actually forwarded the press.
            pressClaim.claimed = false
            javax.swing.SwingUtilities.invokeLater {
                if (shouldRestoreComposeFocus(pressClaim.claimed)) {
                    engine.setWebViewFocused(false)
                }
            }
        }
        Toolkit.getDefaultToolkit().addAWTEventListener(listener, AWTEvent.MOUSE_EVENT_MASK)
        onDispose {
            Toolkit.getDefaultToolkit().removeAWTEventListener(listener)
            engine.setWebViewFocused(false)
            engine.setUnderlayBounds(HostBounds(0, 0, 0, 0))
            engine.detach(window)
            attached = false
        }
    }

    Box(
        modifier = modifier
            .onGloballyPositioned { coordinates ->
                val boundsPx = coordinates.boundsInWindow()
                val converted = composeWindowRectToContentPoints(
                    leftPx = boundsPx.left,
                    topPx = boundsPx.top,
                    rightPx = boundsPx.right,
                    bottomPx = boundsPx.bottom,
                    density = density,
                    clipLeftPx = 0f,
                    clipTopPx = 0f,
                    clipRightPx = windowSize.width.toFloat(),
                    clipBottomPx = windowSize.height.toFloat(),
                )
                lastBounds = converted
                if (attached) {
                    engine.setUnderlayBounds(converted)
                }
            }
            .drawBehind {
                // Punch through the Skiko Metal surface. Later Compose siblings paint after this
                // hole, so DropdownMenu / Snackbar / drawer content composites above WKWebView.
                drawRect(color = Color.Black, blendMode = BlendMode.Clear)
            }
            .pointerInput(content, attached) {
                if (!attached) return@pointerInput
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull() ?: continue
                        if (change.isConsumed) continue
                        val x = lastBounds.x + (change.position.x / density).toInt()
                        val y = lastBounds.y + (change.position.y / density).toInt()
                        val modifiers = event.keyboardModifiers.toNativeModifierMask()
                        when (event.type) {
                            PointerEventType.Enter ->
                                engine.forwardPointer(DesktopPointerEventType.ENTER, x, y, modifiers = modifiers)
                            PointerEventType.Exit -> {
                                engine.forwardPointer(DesktopPointerEventType.EXIT, x, y, modifiers = modifiers)
                            }
                            PointerEventType.Move -> {
                                val type = if (event.changes.any { it.pressed }) {
                                    DesktopPointerEventType.DRAG
                                } else {
                                    DesktopPointerEventType.MOVE
                                }
                                engine.forwardPointer(type, x, y, modifiers = modifiers)
                            }
                            PointerEventType.Press -> {
                                val button = if (change.changedToDown() &&
                                    event.button == PointerButton.Secondary
                                ) {
                                    1
                                } else {
                                    0
                                }
                                val type = if (button == 1) {
                                    DesktopPointerEventType.RIGHT_DOWN
                                } else {
                                    DesktopPointerEventType.DOWN
                                }
                                pressClaim.claimed = true
                                engine.forwardPointer(type, x, y, button = button, modifiers = modifiers)
                                change.consume()
                            }
                            PointerEventType.Release -> {
                                val type = if (change.changedToUp() &&
                                    event.button == PointerButton.Secondary
                                ) {
                                    DesktopPointerEventType.RIGHT_UP
                                } else {
                                    DesktopPointerEventType.UP
                                }
                                engine.forwardPointer(type, x, y, modifiers = modifiers)
                                change.consume()
                            }
                            PointerEventType.Scroll -> {
                                engine.forwardPointer(
                                    DesktopPointerEventType.SCROLL,
                                    x,
                                    y,
                                    dx = change.scrollDelta.x,
                                    dy = change.scrollDelta.y,
                                    modifiers = modifiers,
                                )
                                change.consume()
                            }
                        }
                    }
                }
            },
    )
}

private fun androidx.compose.ui.input.pointer.PointerKeyboardModifiers.toNativeModifierMask(): Int {
    var mask = 0
    if (isShiftPressed) mask = mask or 1
    if (isCtrlPressed) mask = mask or 2
    if (isAltPressed) mask = mask or 4
    if (isMetaPressed) mask = mask or 8
    return mask
}

internal fun enableMacLiveResize() {
    if (System.getProperty("skiko.rendering.macos.metalSynchronousLiveResize").isNullOrBlank()) {
        System.setProperty("skiko.rendering.macos.metalSynchronousLiveResize", "true")
    }
}

internal fun enableSkiaLayerTransparency(root: Component) {
    walkComponents(root) { component ->
        val name = component.javaClass.name
        if (!name.contains("SkiaLayer")) return@walkComponents
        try {
            component.javaClass.methods
                .firstOrNull { it.name == "setTransparency" && it.parameterCount == 1 }
                ?.invoke(component, true)
        } catch (_: Throwable) {
        }
    }
}

private fun walkComponents(component: Component, visitor: (Component) -> Unit) {
    visitor(component)
    if (component is Container) {
        component.components.forEach { child -> walkComponents(child, visitor) }
    }
    if (component is Window) {
        component.ownedWindows.forEach { owned -> walkComponents(owned, visitor) }
    }
}
