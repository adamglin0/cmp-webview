package dev.cmpwebview

import org.w3c.dom.HTMLIFrameElement

/**
 * Escape hatch exposing the retained [HTMLIFrameElement] that backs a web [WebContent].
 */
class WebIFrameBridge internal constructor(
    val iframe: HTMLIFrameElement,
)
