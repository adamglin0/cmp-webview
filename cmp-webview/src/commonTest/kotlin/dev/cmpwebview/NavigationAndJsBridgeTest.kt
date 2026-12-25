package dev.cmpwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavigationAndJsBridgeTest {
    @Test
    fun navigationPolicyCanCancelLoads() {
        val engine = FakeWebEngine()
        val content = WebContent(
            WebContentConfig {
                navigationPolicy = NavigationPolicy { request ->
                    if (request.url.contains("blocked")) NavigationDecision.Cancel
                    else NavigationDecision.Allow
                }
            },
            engine,
        )
        content.loadUrl("https://blocked.example")
        assertNull(content.url)
        content.loadUrl("https://allowed.example")
        assertEquals("https://allowed.example", content.url)
    }

    @Test
    fun jsMessageHandlerReceivesPageMessages() {
        val received = mutableListOf<String>()
        val engine = FakeWebEngine()
        val content = WebContent(
            WebContentConfig {
                addJsMessageHandler("AndroidBridge") { received += it }
            },
            engine,
        )
        engine.emitJs("AndroidBridge", "hello")
        assertEquals(listOf("hello"), received)
        content.addJsMessageHandler("AndroidBridge") { received += "override:$it" }
        engine.emitJs("AndroidBridge", "again")
        assertTrue(received.contains("override:again"))
    }

    @Test
    fun builderDslProducesConfig() {
        val config = WebContentConfig {
            javaScriptEnabled = false
            domStorageEnabled = false
            userAgent = "cmp-webview-test"
            initialHtml = "<p>x</p>"
            addHttpHeader("X-Test", "1")
        }
        assertFalseFlags(config)
        assertEquals("cmp-webview-test", config.userAgent)
        assertEquals("1", config.additionalHttpHeaders["X-Test"])
    }

    private fun assertFalseFlags(config: WebContentConfig) {
        assertEquals(false, config.javaScriptEnabled)
        assertEquals(false, config.domStorageEnabled)
        assertEquals("<p>x</p>", config.initialHtml)
    }
}
