package dev.cmpwebview

import kotlin.js.ExperimentalWasmJsInterop
import org.w3c.dom.HTMLIFrameElement
import org.w3c.dom.events.Event

internal actual fun evaluateIFrameScript(iframe: HTMLIFrameElement, script: String): String? {
    val window = iframe.contentWindow ?: return null
    return evalInWindow(window, script)
}

internal actual fun parseBridgeMessage(event: Event): Pair<String, String>? {
    if (!isBridgeMessage(event)) return null
    return bridgeName(event) to bridgePayload(event)
}

@OptIn(ExperimentalWasmJsInterop::class)
private fun evalInWindow(window: org.w3c.dom.Window, script: String): String? =
    js("window.eval(script) == null ? null : String(window.eval(script))")

@OptIn(ExperimentalWasmJsInterop::class)
private fun isBridgeMessage(event: Event): Boolean =
    js("!!(event.data && event.data.cmpWebView === true)")

@OptIn(ExperimentalWasmJsInterop::class)
private fun bridgeName(event: Event): String =
    js("String(event.data.name)")

@OptIn(ExperimentalWasmJsInterop::class)
private fun bridgePayload(event: Event): String =
    js("event.data.payload == null ? '' : String(event.data.payload)")
