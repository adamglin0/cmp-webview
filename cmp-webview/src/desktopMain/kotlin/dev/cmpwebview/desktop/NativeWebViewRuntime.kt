package dev.cmpwebview.desktop

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Locale

/**
 * Loads the JNI shim that talks to the OS WebView (WebKitGTK, WKWebView, or WebView2).
 *
 * Packaged native binaries live under `/native/<os>-<arch>/` inside the desktop JAR:
 * `linux-x64`, `linux-arm64`, `macos-arm64`, `macos-x64`, `macos-universal`, `windows-x64`.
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
        val libName: String
        val folders: List<String>
        when {
            os.contains("linux") -> {
                libName = "libcmpwebview.so"
                folders = listOf("linux-${normalizeArch(arch)}")
            }
            os.contains("mac") -> {
                libName = "libcmpwebview.dylib"
                folders = listOf("macos-${normalizeArch(arch)}", "macos-universal")
            }
            os.contains("win") -> {
                libName = "cmpwebview.dll"
                folders = listOf("windows-${normalizeArch(arch)}")
            }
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
        var lastError: String? = null
        for (folder in folders) {
            val resource = "/native/$folder/$libName"
            val stream = NativeWebViewRuntime::class.java.getResourceAsStream(resource) ?: continue
            try {
                val temp = Files.createTempFile("cmpwebview-", libName)
                temp.toFile().deleteOnExit()
                stream.use { input ->
                    Files.copy(input, temp, StandardCopyOption.REPLACE_EXISTING)
                }
                System.load(temp.toAbsolutePath().toString())
                loaded = true
                return
            } catch (t: Throwable) {
                lastError = t.message ?: t.toString()
            }
        }
        loadError = lastError
            ?: "Native library /native/${folders.first()}/$libName was not found on the classpath."
    }

    private fun normalizeArch(arch: String): String = when {
        arch.contains("aarch64") || arch.contains("arm64") -> "arm64"
        else -> "x64"
    }
}
