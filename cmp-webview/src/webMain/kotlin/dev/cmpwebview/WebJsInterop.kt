package dev.cmpwebview

import org.w3c.dom.HTMLIFrameElement
import org.w3c.dom.events.Event

internal expect fun evaluateIFrameScript(iframe: HTMLIFrameElement, script: String): String?

internal expect fun parseBridgeMessage(event: Event): Pair<String, String>?
