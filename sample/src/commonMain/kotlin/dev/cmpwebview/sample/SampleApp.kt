package dev.cmpwebview.sample

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.cmpwebview.WebContent
import dev.cmpwebview.WebFeature
import dev.cmpwebview.WebSurface
import dev.cmpwebview.retainWebContent
import kotlinx.coroutines.launch

private const val DemoHtml = """
<!DOCTYPE html>
<html>
<body style="font-family: sans-serif; padding: 16px;">
  <h1>cmp-webview</h1>
  <p id="status">HTML document loaded. Session state survives tab switches.</p>
  <button onclick="window.SampleBridge.postMessage('clicked:' + Date.now())">Send message to Kotlin</button>
  <script>
    window.paint = function(text) {
      document.getElementById('status').innerText = text;
    };
  </script>
</body>
</html>
"""

@Composable
fun SampleApp() {
    MaterialTheme {
        val messages = remember { mutableStateListOf<String>() }
        val home = retainWebContent {
            javaScriptEnabled = true
            initialUrl = "https://example.com"
            addJsMessageHandler("SampleBridge") { messages += "home: $it" }
        }
        val docs = retainWebContent {
            javaScriptEnabled = true
            initialHtml = DemoHtml
            initialHtmlBaseUrl = "https://cmp-webview.local/"
            addJsMessageHandler("SampleBridge") { messages += "html: $it" }
        }
        var tab by remember { mutableIntStateOf(0) }
        var swapped by remember { mutableStateOf(false) }
        var overlayMenu by remember { mutableStateOf(false) }
        val snackbar = remember { SnackbarHostState() }
        val active: WebContent = if (tab == 0) home else docs
        var address by remember(tab) { mutableStateOf(active.url ?: "") }
        val scope = rememberCoroutineScope()

        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("cmp-webview sample", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Native engine: ${WebFeature.isFeatureSupported(WebFeature.NATIVE_ENGINE)}  " +
                        "androidx WEB_CONTENT: ${WebFeature.isFeatureSupported(WebFeature.WEB_CONTENT)}",
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { tab = 0 }) { Text("URL tab") }
                    Button(onClick = { tab = 1 }) { Text("HTML tab") }
                    Button(onClick = { swapped = !swapped }) { Text("Move surface") }
                }
                OutlinedTextField(
                    value = address,
                    onValueChange = { address = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("URL") },
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { active.loadUrl(address) }) { Text("Go") }
                    Button(onClick = { active.goBack() }, enabled = active.canGoBack) { Text("Back") }
                    Button(onClick = { active.goForward() }, enabled = active.canGoForward) { Text("Forward") }
                    Button(onClick = { active.reload() }) { Text("Reload") }
                    Button(onClick = {
                        scope.launch {
                            val result = active.evaluateJavaScript("document.title")
                            messages += "title=$result"
                        }
                    }) { Text("Eval JS") }
                }
                Text("URL: ${active.url ?: "-"}")
                Text("Title: ${active.title ?: "-"}  loading=${active.isLoading}  progress=${active.progress}")
                Text("Messages: ${messages.takeLast(3).joinToString()}")
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (!swapped) {
                        WebSurface(content = active, modifier = Modifier.fillMaxSize())
                    } else {
                        Column(Modifier.fillMaxSize()) {
                            Text("Surface moved below; page state should be unchanged.")
                            WebSurface(content = active, modifier = Modifier.fillMaxWidth().weight(1f))
                        }
                    }
                    Column(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(12.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.92f))
                            .padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Compose overlay")
                        Box {
                            Button(onClick = { overlayMenu = true }) { Text("Menu") }
                            DropdownMenu(expanded = overlayMenu, onDismissRequest = { overlayMenu = false }) {
                                DropdownMenuItem(
                                    text = { Text("Overlay action") },
                                    onClick = {
                                        overlayMenu = false
                                        messages += "overlay-menu"
                                        scope.launch { snackbar.showSnackbar("Compose menu clicked above WebSurface") }
                                    },
                                )
                            }
                        }
                        Button(onClick = {
                            messages += "overlay-button"
                            scope.launch { snackbar.showSnackbar("Floating Compose button clicked") }
                        }) { Text("Floating action") }
                    }
                }
            }
            SnackbarHost(
                hostState = snackbar,
                modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }
}
