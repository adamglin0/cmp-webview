package dev.cmpwebview

import kotlin.test.Test
import kotlin.test.assertEquals

class AndroidHostFallbackTest {
    @Test
    fun selectorFallsBackWhenSystemWebViewLacksAndroidXFeatures() {
        assertEquals(
            AndroidWebBackend.Fallback,
            selectAndroidWebBackend(false, false),
        )
    }
}
