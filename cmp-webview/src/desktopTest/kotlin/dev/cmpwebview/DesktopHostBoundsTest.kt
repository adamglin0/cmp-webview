package dev.cmpwebview

import dev.cmpwebview.desktop.NativeWebViewJni
import java.awt.Canvas
import java.awt.GraphicsEnvironment
import javax.swing.JFrame
import javax.swing.JPanel
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DesktopHostBoundsTest {
    @Test
    fun windowFallbackSubtractsNativeInsets() {
        val bounds = contentBoundsFromWindowPoint(
            windowX = 18,
            windowY = 42,
            width = 100,
            height = 50,
            insetLeft = 8,
            insetTop = 30,
        )
        assertEquals(10, bounds.x)
        assertEquals(12, bounds.y)
        assertEquals(100, bounds.width)
        assertEquals(50, bounds.height)
    }

    @Test
    fun hostBoundsAreRelativeToRootPane() {
        if (GraphicsEnvironment.isHeadless()) return
        val frame = JFrame()
        try {
            val host = Canvas()
            val content = JPanel(null)
            host.setBounds(24, 36, 120, 80)
            content.add(host)
            frame.contentPane = content
            frame.setSize(400, 300)
            frame.addNotify()
            frame.validate()

            val bounds = hostBoundsInWindowContent(host)
            val expected = SwingUtilities.convertPoint(host, 0, 0, frame.rootPane)
            assertEquals(expected.x, bounds.x)
            assertEquals(expected.y, bounds.y)
            assertEquals(120, bounds.width)
            assertEquals(80, bounds.height)
        } finally {
            frame.dispose()
        }
    }

    @Test
    fun nativeJniDeclaresSetBounds() {
        val method = NativeWebViewJni::class.java.methods.firstOrNull { it.name == "nativeSetBounds" }
        assertTrue(method != null, "NativeWebViewJni.nativeSetBounds must be part of the JNI contract")
        assertEquals(5, method.parameterCount)
    }
}
