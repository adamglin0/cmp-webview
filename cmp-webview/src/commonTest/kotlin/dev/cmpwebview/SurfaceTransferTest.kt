package dev.cmpwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SurfaceTransferTest {
    @Test
    fun claimingSurfaceMarksContentPresented() {
        val (content, engine) = testContent()
        val first = Any()
        content.claimSurface(first)
        assertTrue(content.isPresented)
        assertEquals(1, engine.attachCount)
        content.releaseSurface(first)
        assertFalse(content.isPresented)
        assertEquals(1, engine.detachCount)
    }

    @Test
    fun newSurfaceTakesOverWithoutDetachingEngine() {
        val (content, engine) = testContent()
        content.loadUrl("https://keep.example")
        val first = Any()
        val second = Any()
        content.claimSurface(first)
        content.claimSurface(second)
        // Previous surface disposing after takeover must not detach the session.
        content.releaseSurface(first)
        assertTrue(content.isPresented)
        assertEquals(2, engine.attachCount)
        assertEquals(0, engine.detachCount)
        assertEquals("https://keep.example", content.url)
        content.releaseSurface(second)
        assertFalse(content.isPresented)
        assertEquals(1, engine.detachCount)
    }

    @Test
    fun releasingUnknownTokenIsIgnored() {
        val (content, engine) = testContent()
        val token = Any()
        content.claimSurface(token)
        content.releaseSurface(Any())
        assertTrue(content.isPresented)
        assertEquals(0, engine.detachCount)
    }
}
