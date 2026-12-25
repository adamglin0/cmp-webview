package dev.cmpwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopUnderlayGeometryTest {
    @Test
    fun retinaPixelsConvertToLogicalPoints() {
        val bounds = composeWindowRectToContentPoints(
            leftPx = 48f,
            topPx = 96f,
            rightPx = 248f,
            bottomPx = 196f,
            density = 2f,
        )
        assertEquals(24, bounds.x)
        assertEquals(48, bounds.y)
        assertEquals(100, bounds.width)
        assertEquals(50, bounds.height)
    }

    @Test
    fun nonRetinaPixelsStayInPoints() {
        val bounds = composeWindowRectToContentPoints(
            leftPx = 24f,
            topPx = 36f,
            rightPx = 144f,
            bottomPx = 116f,
            density = 1f,
        )
        assertEquals(24, bounds.x)
        assertEquals(36, bounds.y)
        assertEquals(120, bounds.width)
        assertEquals(80, bounds.height)
    }

    @Test
    fun clippedOrHiddenRectsCollapseToZero() {
        val hidden = composeWindowRectToContentPoints(
            leftPx = 10f,
            topPx = 10f,
            rightPx = 10f,
            bottomPx = 40f,
            density = 2f,
        )
        assertEquals(HostBounds(0, 0, 0, 0), hidden)

        val clippedAway = composeWindowRectToContentPoints(
            leftPx = 0f,
            topPx = 0f,
            rightPx = 40f,
            bottomPx = 40f,
            density = 1f,
            clipLeftPx = 80f,
            clipTopPx = 80f,
            clipRightPx = 120f,
            clipBottomPx = 120f,
        )
        assertEquals(HostBounds(0, 0, 0, 0), clippedAway)
    }

    @Test
    fun clipIntersectsVisibleWindow() {
        val bounds = composeWindowRectToContentPoints(
            leftPx = -20f,
            topPx = 10f,
            rightPx = 80f,
            bottomPx = 60f,
            density = 1f,
            clipLeftPx = 0f,
            clipTopPx = 0f,
            clipRightPx = 50f,
            clipBottomPx = 40f,
        )
        assertEquals(0, bounds.x)
        assertEquals(10, bounds.y)
        assertEquals(50, bounds.width)
        assertEquals(30, bounds.height)
    }

    @Test
    fun contentPointsContainUsesHalfOpenRect() {
        val bounds = HostBounds(10, 20, 30, 40)
        assertTrue(contentPointsContain(bounds, 10, 20))
        assertTrue(contentPointsContain(bounds, 39, 59))
        assertFalse(contentPointsContain(bounds, 40, 20))
        assertFalse(contentPointsContain(bounds, 10, 60))
        assertFalse(contentPointsContain(HostBounds(0, 0, 0, 0), 0, 0))
    }

    @Test
    fun overlayPressRestoresComposeFocus() {
        assertTrue(shouldRestoreComposeFocus(webSurfacePressed = false))
        assertFalse(shouldRestoreComposeFocus(webSurfacePressed = true))
    }

    @Test
    fun composeScrollLineUnitsScaleToPixels() {
        assertEquals(40, composeScrollDeltaToPixels(1f))
        assertEquals(-80, composeScrollDeltaToPixels(-2f))
        assertEquals(0, composeScrollDeltaToPixels(0f))
    }

    @Test
    fun multiClickCountAdvancesWithinIntervalAndDistance() {
        assertEquals(
            1,
            nextUnderlayClickCount(
                previousCount = 0,
                previousButton = 0,
                previousTimeMs = 0,
                previousX = 0,
                previousY = 0,
                button = 0,
                timeMs = 10,
                x = 12,
                y = 18,
                doubleClickIntervalMs = 500,
            ),
        )
        assertEquals(
            2,
            nextUnderlayClickCount(
                previousCount = 1,
                previousButton = 0,
                previousTimeMs = 100,
                previousX = 12,
                previousY = 18,
                button = 0,
                timeMs = 280,
                x = 13,
                y = 19,
                doubleClickIntervalMs = 500,
            ),
        )
        assertEquals(
            3,
            nextUnderlayClickCount(
                previousCount = 2,
                previousButton = 0,
                previousTimeMs = 280,
                previousX = 13,
                previousY = 19,
                button = 0,
                timeMs = 400,
                x = 13,
                y = 18,
                doubleClickIntervalMs = 500,
            ),
        )
        assertEquals(
            1,
            nextUnderlayClickCount(
                previousCount = 2,
                previousButton = 0,
                previousTimeMs = 280,
                previousX = 13,
                previousY = 19,
                button = 0,
                timeMs = 900,
                x = 13,
                y = 19,
                doubleClickIntervalMs = 500,
            ),
        )
        assertEquals(
            1,
            nextUnderlayClickCount(
                previousCount = 1,
                previousButton = 0,
                previousTimeMs = 100,
                previousX = 12,
                previousY = 18,
                button = 0,
                timeMs = 180,
                x = 40,
                y = 18,
                doubleClickIntervalMs = 500,
            ),
        )
    }
}
