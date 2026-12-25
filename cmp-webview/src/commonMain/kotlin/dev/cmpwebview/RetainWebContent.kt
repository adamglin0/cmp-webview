package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.retain.RetainObserver
import androidx.compose.runtime.retain.retain

/**
 * Creates and retains a [WebContent] across recompositions and configuration changes.
 *
 * The configuration [block] runs only when a new session is created. When the retained value is
 * retired, [WebContent.close] is invoked automatically.
 *
 * Modeled after `androidx.web.compose.retainWebContent`.
 */
@Composable
fun retainWebContent(
    block: WebContentConfig.Builder.() -> Unit = {},
): WebContent {
    return retain { RetainedWebContent(WebContent(block)) }.content
}

private class RetainedWebContent(
    val content: WebContent,
) : RetainObserver {
    override fun onRetained() {}

    override fun onEnteredComposition() {}

    override fun onExitedComposition() {}

    override fun onRetired() {
        content.close()
    }

    override fun onUnused() {
        content.close()
    }
}
