package dev.cmpwebview

/**
 * Shared JavaScript snippets used by platform engines to install named message handlers.
 */
internal object JsBridgeScripts {
    fun installHandler(name: String): String {
        val escaped = name.replace("\\", "\\\\").replace("'", "\\'")
        return """
            (function() {
              var name = '$escaped';
              if (!window[name]) { window[name] = {}; }
              window[name].postMessage = function(message) {
                var payload = (typeof message === 'string') ? message : JSON.stringify(message);
                if (window.cmpWebViewNative && window.cmpWebViewNative.postMessage) {
                  window.cmpWebViewNative.postMessage(name, payload);
                } else if (window.webkit && window.webkit.messageHandlers && window.webkit.messageHandlers[name]) {
                  window.webkit.messageHandlers[name].postMessage(payload);
                } else if (window.chrome && window.chrome.webview) {
                  window.chrome.webview.postMessage(JSON.stringify({ name: name, payload: payload }));
                } else if (window.parent) {
                  window.parent.postMessage({ cmpWebView: true, name: name, payload: payload }, '*');
                }
              };
            })();
        """.trimIndent()
    }
}
