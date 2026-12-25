package dev.cmpwebview

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WebContentLifecycleTest {
    @Test
    fun loadUrlUpdatesObservableState() {
        val (content, _) = testContent()
        content.loadUrl("https://example.com")
        assertEquals("https://example.com", content.url)
        assertEquals("Title for https://example.com", content.title)
        assertFalse(content.isLoading)
        assertEquals(1f, content.progress)
        assertFalse(content.canGoBack)
    }

    @Test
    fun historyNavigationUpdatesCanGoBackAndForward() {
        val (content, _) = testContent()
        content.loadUrl("https://a.example")
        content.loadUrl("https://b.example")
        assertTrue(content.canGoBack)
        content.goBack()
        assertEquals("https://a.example", content.url)
        assertTrue(content.canGoForward)
        content.goForward()
        assertEquals("https://b.example", content.url)
    }

    @Test
    fun loadHtmlAndReloadAndStop() {
        val (content, engine) = testContent()
        content.loadHtml("<h1>Hi</h1>", "https://local.test")
        assertEquals("<h1>Hi</h1>", engine.lastHtml)
        assertEquals("HTML", content.title)
        content.reload()
        content.stopLoading()
        assertFalse(content.isLoading)
    }

    @Test
    fun evaluateJavaScriptReturnsEngineResult() {
        val (content, engine) = testContent()
        var result: String? = null
        content.evaluateJavaScript("1+1") { result = it }
        assertEquals("1+1", engine.lastScript)
        assertEquals("\"ok\"", result)
    }

    @Test
    fun closeIsIdempotentAndRejectsFurtherCalls() {
        val (content, engine) = testContent()
        content.close()
        content.close()
        assertTrue(content.isClosed)
        assertTrue(engine.closed)
        assertFailsWith<IllegalStateException> { content.loadUrl("https://example.com") }
        assertFailsWith<IllegalStateException> { content.reload() }
    }

    @Test
    fun lastErrorIsRecordedAndClearedOnNextLoad() {
        val (content, engine) = testContent()
        content.loadUrl("https://example.com")
        engine.emitError("boom")
        assertEquals("boom", content.lastError?.description)
        content.loadUrl("https://example.com/ok")
        assertNull(content.lastError)
    }

    @Test
    fun initialUrlFromConfigIsLoaded() {
        val engine = FakeWebEngine()
        val content = WebContent(
            WebContentConfig { initialUrl = "https://start.example" },
            engine,
        )
        assertEquals("https://start.example", content.url)
        assertEquals("https://start.example", engine.lastUrl)
    }
}
