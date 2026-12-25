package dev.cmpwebview

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidBackendSelectorTest {
    @Test
    fun prefersAndroidXSurfaceWhenBothFeaturesExist() {
        assertEquals(
            AndroidWebBackend.AndroidXSurface,
            selectAndroidWebBackend(webContentSupported = true, webSurfaceSupported = true),
        )
    }

    @Test
    fun usesAndroidXContentWhenSurfaceIsMissing() {
        assertEquals(
            AndroidWebBackend.AndroidXContent,
            selectAndroidWebBackend(webContentSupported = true, webSurfaceSupported = false),
        )
    }

    @Test
    fun fallsBackWhenWebContentIsUnsupported() {
        assertEquals(
            AndroidWebBackend.Fallback,
            selectAndroidWebBackend(webContentSupported = false, webSurfaceSupported = true),
        )
        assertEquals(
            AndroidWebBackend.Fallback,
            selectAndroidWebBackend(webContentSupported = false, webSurfaceSupported = false),
        )
    }
}
