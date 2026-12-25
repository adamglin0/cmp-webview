package dev.cmpwebview

import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import java.util.function.Function

/**
 * Presents [content] with the platform WebView.
 *
 * When the System WebView APK supports `WEB_SURFACE`, this delegates to
 * `androidx.web.compose.WebSurface`. Otherwise it hosts a retained `android.webkit.WebView`
 * in [AndroidView].
 */
@Composable
actual fun WebSurface(
    content: WebContent,
    modifier: Modifier,
) {
    WebSurface(
        content = content,
        modifier = modifier,
        bridgeUpdate = {},
    )
}

/**
 * Android [WebSurface] overload that exposes [AndroidWebViewBridge] for native APIs.
 */
@Composable
fun WebSurface(
    content: WebContent,
    modifier: Modifier = Modifier,
    bridgeFactory: ((android.content.Context) -> AndroidWebViewBridge)? = null,
    bridgeRelease: (AndroidWebViewBridge) -> Unit = {},
    bridgeUpdate: (AndroidWebViewBridge) -> Unit = {},
) {
    val token = WebSurfaceBinding(content)
    when (val engine = content.engine) {
        is AndroidxWebEngine -> AndroidxSurface(
            content = content,
            token = token,
            engine = engine,
            modifier = modifier,
            bridgeRelease = bridgeRelease,
            bridgeUpdate = bridgeUpdate,
        )
        is FallbackWebEngine -> FallbackSurface(
            content = content,
            token = token,
            engine = engine,
            modifier = modifier,
            bridgeUpdate = bridgeUpdate,
        )
        else -> error("Unexpected Android WebEngine: ${engine::class.simpleName}")
    }
}

@Composable
private fun AndroidxSurface(
    content: WebContent,
    token: Any,
    engine: AndroidxWebEngine,
    modifier: Modifier,
    bridgeRelease: (AndroidWebViewBridge) -> Unit,
    bridgeUpdate: (AndroidWebViewBridge) -> Unit,
) {
    val backend = WebFeature.currentBackend()
    if (backend == AndroidWebBackend.AndroidXSurface) {
        androidx.web.compose.WebSurface(
            content = engine.androidxContent,
            bridgeFactory = { context -> androidx.web.compose.WebViewBridge(context) },
            modifier = modifier,
            bridgeRelease = { bridge ->
                if (content.ownsSurface(token) || content.isClosed) {
                    engine.unbindView()
                }
                bridgeRelease(bridge.asAndroidBridge())
            },
            bridgeUpdate = { bridge ->
                engine.bindView(bridge)
                bridgeUpdate(bridge.asAndroidBridge())
            },
        )
    } else {
        AndroidView(
            modifier = modifier,
            factory = { ctx ->
                val view = engine.androidxContent.attach(
                    ctx,
                    Function { context -> androidx.web.WebContentView(context) },
                )
                engine.bindView(view)
                view
            },
            update = { view ->
                engine.bindView(view)
                bridgeUpdate(AndroidWebViewBridge(view))
            },
            onRelease = { view ->
                if (content.ownsSurface(token) || content.isClosed || !content.isPresented) {
                    (view.parent as? ViewGroup)?.removeView(view)
                    engine.detachContent()
                }
            },
        )
    }
}

@Composable
private fun FallbackSurface(
    content: WebContent,
    token: Any,
    engine: FallbackWebEngine,
    modifier: Modifier,
    bridgeUpdate: (AndroidWebViewBridge) -> Unit,
) {
    AndroidView(
        modifier = modifier,
        factory = { context ->
            engine.obtainView(context)
        },
        update = { view ->
            bridgeUpdate(AndroidWebViewBridge(view))
        },
        onRelease = {
            if (content.ownsSurface(token) || content.isClosed || !content.isPresented) {
                engine.releaseView()
            }
        },
    )
}
