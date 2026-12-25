package dev.cmpwebview.sample

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application

fun main() {
    System.setProperty("skiko.rendering.macos.metalSynchronousLiveResize", "true")
    application {
        Window(onCloseRequest = ::exitApplication, title = "cmp-webview sample") {
            SampleApp()
        }
    }
}
