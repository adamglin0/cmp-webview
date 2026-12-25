package dev.cmpwebview

import java.awt.Component
import java.awt.Window
import javax.swing.SwingUtilities

/**
 * Bounds of a desktop WebView host relative to the native window content view.
 *
 * On macOS, AWT hosts the whole window in a single `AWTView` (`NSWindow.contentView`).
 * `(0, 0)` of that view matches the Swing [javax.swing.JRootPane], excluding the native title bar.
 */
internal data class HostBounds(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
)

internal fun hostBoundsInWindowContent(host: Component): HostBounds {
    val width = host.width
    val height = host.height
    val rootPane = SwingUtilities.getRootPane(host)
    if (rootPane != null) {
        val point = SwingUtilities.convertPoint(host, 0, 0, rootPane)
        return HostBounds(point.x, point.y, width, height)
    }
    val window = SwingUtilities.getWindowAncestor(host)
    if (window != null) {
        val point = SwingUtilities.convertPoint(host, 0, 0, window)
        return boundsRelativeToWindowContent(point.x, point.y, width, height, window)
    }
    return HostBounds(host.x, host.y, width, height)
}

internal fun boundsRelativeToWindowContent(
    windowX: Int,
    windowY: Int,
    width: Int,
    height: Int,
    window: Window,
): HostBounds {
    val insets = window.insets
    return contentBoundsFromWindowPoint(
        windowX = windowX,
        windowY = windowY,
        width = width,
        height = height,
        insetLeft = insets.left,
        insetTop = insets.top,
    )
}

internal fun contentBoundsFromWindowPoint(
    windowX: Int,
    windowY: Int,
    width: Int,
    height: Int,
    insetLeft: Int,
    insetTop: Int,
): HostBounds = HostBounds(
    x = windowX - insetLeft,
    y = windowY - insetTop,
    width = width,
    height = height,
)
