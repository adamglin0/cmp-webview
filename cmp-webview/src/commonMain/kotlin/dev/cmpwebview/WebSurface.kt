package dev.cmpwebview

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier

/**
 * Presents [content] in Compose UI.
 *
 * [WebSurface] has no intrinsic size; give it a size through [modifier] (for example
 * `Modifier.fillMaxSize()` or `Modifier.weight(1f)`).
 *
 * Only one [WebSurface] presents a given [WebContent] at a time. A new [WebSurface] entering
 * composition takes over [content] without reloading the page.
 *
 * Platform source sets expose additional overloads that accept escape-hatch bridges
 * (`WebViewBridge` on Android, `WKWebView` on iOS, and so on).
 */
@Composable
expect fun WebSurface(
    content: WebContent,
    modifier: Modifier = Modifier,
)

/**
 * Claims [content] for the current composition and releases it on dispose, unless another
 * surface has already taken ownership.
 */
@Composable
internal fun WebSurfaceBinding(content: WebContent): Any {
    val token = remember(content) { Any() }
    DisposableEffect(content, token) {
        content.claimSurface(token)
        onDispose {
            content.releaseSurface(token)
        }
    }
    return token
}
