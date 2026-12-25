package dev.cmpwebview

import kotlin.math.roundToInt

/**
 * Converts a Compose window-relative rectangle in pixels into macOS / AWT logical points.
 *
 * Compose Desktop reports [androidx.compose.ui.layout.LayoutCoordinates.boundsInWindow] in
 * physical pixels. AppKit and AWT on macOS place views in logical points, so Retina (density 2)
 * and non-Retina (density 1) displays must divide by [density]. The result is relative to the
 * Compose window content, which matches `JRootPane` / `NSWindow.contentView` below the title bar.
 */
internal fun composeWindowRectToContentPoints(
    leftPx: Float,
    topPx: Float,
    rightPx: Float,
    bottomPx: Float,
    density: Float,
    clipLeftPx: Float = 0f,
    clipTopPx: Float = 0f,
    clipRightPx: Float = Float.POSITIVE_INFINITY,
    clipBottomPx: Float = Float.POSITIVE_INFINITY,
): HostBounds {
    val safeDensity = if (density > 0f) density else 1f
    val clippedLeft = maxOf(leftPx, clipLeftPx)
    val clippedTop = maxOf(topPx, clipTopPx)
    val clippedRight = minOf(rightPx, clipRightPx)
    val clippedBottom = minOf(bottomPx, clipBottomPx)
    val widthPx = clippedRight - clippedLeft
    val heightPx = clippedBottom - clippedTop
    if (widthPx <= 0f || heightPx <= 0f) {
        return HostBounds(0, 0, 0, 0)
    }
    return HostBounds(
        x = (clippedLeft / safeDensity).roundToInt(),
        y = (clippedTop / safeDensity).roundToInt(),
        width = (widthPx / safeDensity).roundToInt().coerceAtLeast(1),
        height = (heightPx / safeDensity).roundToInt().coerceAtLeast(1),
    )
}

internal fun contentPointsContain(
    bounds: HostBounds,
    x: Int,
    y: Int,
): Boolean = bounds.width > 0 &&
    bounds.height > 0 &&
    x >= bounds.x &&
    y >= bounds.y &&
    x < bounds.x + bounds.width &&
    y < bounds.y + bounds.height

internal class UnderlayPressClaim {
    @Volatile
    var claimed: Boolean = false
}

/**
 * Overlay and outside clicks never set [UnderlayPressClaim.claimed], so Compose must take
 * keyboard focus back from WKWebView after the press is dispatched.
 */
internal fun shouldRestoreComposeFocus(webSurfacePressed: Boolean): Boolean = !webSurfacePressed

internal const val COMPOSE_SCROLL_PIXELS_PER_UNIT: Float = 40f

internal fun composeScrollDeltaToPixels(delta: Float): Int =
    kotlin.math.round(delta * COMPOSE_SCROLL_PIXELS_PER_UNIT).toInt()

internal fun nextUnderlayClickCount(
    previousCount: Int,
    previousButton: Int,
    previousTimeMs: Long,
    previousX: Int,
    previousY: Int,
    button: Int,
    timeMs: Long,
    x: Int,
    y: Int,
    doubleClickIntervalMs: Long,
    distanceThresholdPx: Int = 4,
): Int {
    val dt = timeMs - previousTimeMs
    val dx = x - previousX
    val dy = y - previousY
    val closeEnough = dx * dx + dy * dy <= distanceThresholdPx * distanceThresholdPx
    return if (previousCount in 1..2 &&
        previousButton == button &&
        dt in 0..doubleClickIntervalMs &&
        closeEnough
    ) {
        previousCount + 1
    } else {
        1
    }
}

internal object DesktopPointerEventType {
    const val MOVE = 0
    const val DOWN = 1
    const val UP = 2
    const val DRAG = 3
    const val SCROLL = 4
    const val ENTER = 5
    const val EXIT = 6
    const val RIGHT_DOWN = 7
    const val RIGHT_UP = 8
}
