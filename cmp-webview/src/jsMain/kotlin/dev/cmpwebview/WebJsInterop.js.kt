package dev.cmpwebview

import org.w3c.dom.HTMLIFrameElement
import org.w3c.dom.events.Event

internal actual fun evaluateIFrameScript(iframe: HTMLIFrameElement, script: String): String? {
    val window = iframe.contentWindow ?: return null
    val result = window.asDynamic().eval(script)
    return result?.toString()
}

internal actual fun parseBridgeMessage(event: Event): Pair<String, String>? {
    val data = event.asDynamic().data ?: return null
    if (data.cmpWebView != true) return null
    val name = data.name?.toString() ?: return null
    val payload = data.payload?.toString() ?: ""
    return name to payload
}
