package dev.cmpwebview.desktop

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * Loads the JNI shim that talks to the OS WebView (WebKitGTK, WKWebView, or WebView2).
 */
internal object NativeWebViewRuntime {
    @Volatile
    private var loaded: Boolean = false

    @Volatile
    private var loadError: String? = null

    init {
        load()
    }

    fun isAvailable(): Boolean = loaded

    fun errorMessage(): String? = loadError

    @Synchronized
    private fun load() {
        if (loaded) return
        val os = System.getProperty("os.name").lowercase(Locale.US)
        val arch = System.getProperty("os.arch").lowercase(Locale.US)
        val (folder, libName) = when {
            os.contains("linux") -> "linux-${normalizeArch(arch)}" to "libcmpwebview.so"
            os.contains("mac") -> "macos-${normalizeArch(arch)}" to "libcmpwebview.dylib"
            os.contains("win") -> "windows-${normalizeArch(arch)}" to "cmpwebview.dll"
            else -> {
                loadError = "Unsupported desktop OS: $os"
                return
            }
        }
        try {
            System.loadLibrary("cmpwebview")
            loaded = true
            return
        } catch (_: UnsatisfiedLinkError) {
            // Fall through to classpath extraction.
        }
        val resource = "/native/$folder/$libName"
        val stream = NativeWebViewRuntime::class.java.getResourceAsStream(resource)
        if (stream == null) {
            loadError = "Native library $resource was not found on the classpath."
            return
        }
        try {
            val temp = Files.createTempFile("cmpwebview-", libName)
            temp.toFile().deleteOnExit()
            stream.use { input ->
                Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING)
            }
            System.load(temp.toAbsolutePath().toString())
            loaded = true
        } catch (t: Throwable) {
            loadError = t.message ?: t.toString()
        }
    }

    private fun normalizeArch(arch: String): String = when {
        arch.contains("aarch64") || arch.contains("arm64") -> "arm64"
        else -> "x64"
    }
}
