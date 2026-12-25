package dev.cmpwebview

/**
 * Escape hatch for desktop callers. [nativeHandle] is the OS view pointer
 * (`NSView*`, `HWND`, or `GtkWidget*`) when the native engine is loaded.
 */
class DesktopWebViewBridge internal constructor(
    val nativeHandle: Long,
    val engineName: String,
)
