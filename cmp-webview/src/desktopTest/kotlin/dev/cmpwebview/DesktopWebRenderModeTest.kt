package dev.cmpwebview

import dev.cmpwebview.desktop.NativeWebViewJni
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopWebRenderModeTest {
    @Test
    fun autoUsesUnderlayOnMacMetal() {
        val mode = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Auto,
            environment = DesktopRenderEnvironment(
                osName = "Mac OS X",
                skikoRenderApi = "METAL",
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        assertEquals(DesktopWebRenderMode.Underlay, mode)
    }

    @Test
    fun unsetRenderApiDefaultsToMetalOnMac() {
        val mode = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Auto,
            environment = DesktopRenderEnvironment(
                osName = "macOS",
                skikoRenderApi = null,
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        assertEquals(DesktopWebRenderMode.Underlay, mode)
    }

    @Test
    fun softwareAndOpenGlFallBackToHeavyweight() {
        val software = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Underlay,
            environment = DesktopRenderEnvironment(
                osName = "Mac OS X",
                skikoRenderApi = "SOFTWARE",
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        val opengl = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Auto,
            environment = DesktopRenderEnvironment(
                osName = "Mac OS X",
                skikoRenderApi = "OPENGL",
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        assertEquals(DesktopWebRenderMode.Heavyweight, software)
        assertEquals(DesktopWebRenderMode.Heavyweight, opengl)
    }

    @Test
    fun linuxAndWindowsStayHeavyweight() {
        val linux = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Auto,
            environment = DesktopRenderEnvironment(
                osName = "Linux",
                skikoRenderApi = "OPENGL",
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        val windows = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Underlay,
            environment = DesktopRenderEnvironment(
                osName = "Windows 11",
                skikoRenderApi = "DIRECT3D",
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        assertEquals(DesktopWebRenderMode.Heavyweight, linux)
        assertEquals(DesktopWebRenderMode.Heavyweight, windows)
    }

    @Test
    fun explicitHeavyweightAndOptOutWin() {
        val explicit = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Heavyweight,
            environment = DesktopRenderEnvironment(
                osName = "Mac OS X",
                skikoRenderApi = "METAL",
                underlayDisabled = false,
                nativeAvailable = true,
            ),
        )
        val optedOut = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Auto,
            environment = DesktopRenderEnvironment(
                osName = "Mac OS X",
                skikoRenderApi = "METAL",
                underlayDisabled = true,
                nativeAvailable = true,
            ),
        )
        assertEquals(DesktopWebRenderMode.Heavyweight, explicit)
        assertEquals(DesktopWebRenderMode.Heavyweight, optedOut)
    }

    @Test
    fun missingNativeEngineFallsBack() {
        val mode = resolveDesktopWebRenderMode(
            requested = DesktopWebRenderMode.Auto,
            environment = DesktopRenderEnvironment(
                osName = "Mac OS X",
                skikoRenderApi = "METAL",
                underlayDisabled = false,
                nativeAvailable = false,
            ),
        )
        assertEquals(DesktopWebRenderMode.Heavyweight, mode)
    }

    @Test
    fun disableFlagsParseTruthyValues() {
        assertTrue(isMacUnderlayDisabled(property = "true", env = null))
        assertTrue(isMacUnderlayDisabled(property = null, env = "1"))
        assertFalse(isMacUnderlayDisabled(property = "false", env = "0"))
        assertFalse(isMacUnderlayDisabled(property = null, env = null))
    }

    @Test
    fun nativeJniDeclaresUnderlayEntrypoints() {
        val names = NativeWebViewJni::class.java.methods.map { it.name }.toSet()
        assertTrue("nativeAttachUnderlay" in names)
        assertTrue("nativeUnderlayAvailable" in names)
        assertTrue("nativeForwardPointer" in names)
        assertTrue("nativeSetWebViewFocused" in names)
    }
}
