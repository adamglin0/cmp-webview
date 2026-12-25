package dev.cmpwebview

import dev.cmpwebview.desktop.NativeWebViewRuntime
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopNativeContractTest {
    @Test
    fun runtimeReportsAvailabilityWithoutCrashing() {
        // Loading may fail in headless CI; the contract is that the probe is safe.
        val available = NativeWebViewRuntime.isAvailable()
        if (!available) {
            assertNotNull(NativeWebViewRuntime.errorMessage())
        }
    }

    @Test
    fun webFeatureAgreesWithNativeRuntime() {
        assertTrue(
            WebFeature.isFeatureSupported(WebFeature.NATIVE_ENGINE) == NativeWebViewRuntime.isAvailable(),
        )
    }
}
