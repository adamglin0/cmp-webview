# cmp-webview

Compose Multiplatform library that presents each platform's **native** WebView through an API modeled on Google's [`androidx.web:web`](https://developer.android.com/jetpack/androidx/releases/web) / [`androidx.web:web-compose`](https://developer.android.com/jetpack/androidx/releases/web) `1.0.0-alpha02`.

Repository: [https://github.com/adamglin0/cmp-webview](https://github.com/adamglin0/cmp-webview)

**Live Demo (WasmJs):** [https://adamglin0.github.io/cmp-webview/](https://adamglin0.github.io/cmp-webview/)

The core split is the same as AndroidX:

| AndroidX | This library | Role |
| --- | --- | --- |
| `WebContent` | `WebContent` | Persistent session: URL, title, history, JS bridge, settings. Survives configuration changes and surface moves. |
| `WebSurface` | `WebSurface` | Compose presentation surface. Only one surface owns a session at a time. |
| `retainWebContent` | `retainWebContent` | Creates and retains a session; calls `close()` when retired. |
| `WebViewBridge` / `WebChromeClientBridge` | Platform bridges | Escape hatches for native APIs (`AndroidWebViewBridge`, `IosWebViewBridge`, `DesktopWebViewBridge`, `WebIFrameBridge`). |
| `WebFeature` | `WebFeature` | Runtime capability checks. |

Unlike AndroidX alpha02, `WebContent` also exposes `loadUrl`, `loadHtml`, `goBack`, `goForward`, `reload`, `stopLoading`, and `evaluateJavaScript` directly, so common code does not need a platform view.

## Supported platforms and engines

| Target | Engine |
| --- | --- |
| Android | `androidx.web` when `WebFeature.WEB_CONTENT` / `WEB_SURFACE` pass; otherwise retained `android.webkit.WebView` |
| iOS (`iosArm64`, `iosSimulatorArm64`) | `WKWebView`. Compose Multiplatform 1.13 no longer publishes `iosX64` artifacts. |
| Desktop (macOS / Windows / Linux) | OS WebView: `WKWebView`, WebView2, WebKitGTK — Chromium/JCEF is not bundled |
| Web (JS / Wasm) | `HTMLIFrameElement` via `HtmlElementView` |

## Usage

```kotlin
@Composable
fun HelpScreen() {
    val content = retainWebContent {
        javaScriptEnabled = true
        initialUrl = "https://example.com"
        addJsMessageHandler("AppBridge") { message ->
            println(message)
        }
    }

    Column {
        Button(onClick = { content.goBack() }, enabled = content.canGoBack) { Text("Back") }
        WebSurface(content = content, modifier = Modifier.weight(1f).fillMaxWidth())
    }
}
```

`WebContent` implements `AutoCloseable`. Prefer `retainWebContent` in Compose, or call `close()` yourself.

A new `WebSurface` entering composition takes over the same `WebContent` without reloading the page.

### Desktop macOS underlay compositing

On macOS JVM with Skiko Metal, `WebSurface` defaults to WindowServer underlay compositing:

- `WKWebView` is placed beneath a non-opaque `CAMetalLayer`
- Compose punches a transparent hole over the surface with `BlendMode.Clear`
- Compose siblings drawn after `WebSurface` (`DropdownMenu`, floating toolbars, `Snackbar`, drawers) appear and receive input above the live page
- Resize tracks Compose layout in logical points, including Retina density

If Skiko is using Software/OpenGL, Metal transparency cannot be enabled, or underlay attach fails, Desktop falls back to the heavyweight `SwingPanel` host. Opt out with `WebSurface(..., renderMode = DesktopWebRenderMode.Heavyweight)`, `-Dcmp.webview.macos.disableUnderlay=true`, or `CMP_WEBVIEW_MACOS_DISABLE_UNDERLAY=1`.

Linux (WebKitGTK) and Windows (WebView2) keep the existing `SwingPanel` embedding.

### Android fallback

```kotlin
val backend = selectAndroidWebBackend(
    webContentSupported = WebFeature.isFeatureSupported(WebFeature.WEB_CONTENT),
    webSurfaceSupported = WebFeature.isFeatureSupported(WebFeature.WEB_SURFACE),
)
```

When the installed System WebView APK is too old for `androidx.web`, the library keeps a single `android.webkit.WebView` (and `saveState` / `restoreState`) so rotation and surface moves still preserve the page.

## Maven coordinates

```
dev.cmpwebview:cmp-webview:0.2.0
```

KMP consumers resolve the root module; Gradle metadata selects the Android, desktop, iOS, JS, or Wasm artifact.

This library publishes with Kotlin 2.5.0's Kotlin Archive (KAR) format (`kotlin.publicationFormat=KOTLIN_ARCHIVE` in `gradle.properties`). JS, Wasm, and iOS artifacts are packed into a single `cmp-webview-<version>.kar.xz` file on the root publication. Desktop (JVM) and Android stay as separate publications (`cmp-webview-desktop` JAR and `cmp-webview-android` AAR). Consuming the KAR artifacts requires Kotlin 2.5 or newer.

GitHub Packages:

```kotlin
repositories {
    google()        // required on Android for androidx.web
    mavenCentral()
    maven {
        url = uri("https://maven.pkg.github.com/adamglin0/cmp-webview")
        credentials {
            username = providers.gradleProperty("gpr.user").orNull
                ?: System.getenv("GITHUB_ACTOR")
            password = providers.gradleProperty("gpr.token").orNull
                ?: System.getenv("GITHUB_TOKEN")
        }
    }
}
```

GitHub Packages requires a personal access token with `read:packages` even for public packages.

Dependency:

```kotlin
commonMain.dependencies {
    implementation("dev.cmpwebview:cmp-webview:0.2.0")
}
```

Publish locally:

```bash
./gradlew :cmp-webview:publishToMavenLocal
./gradlew :cmp-webview:publishAllPublicationsToProjectLocalRepository
```

The second task writes a Maven layout to `build/repo`.

Publish to GitHub Packages:

```bash
export GITHUB_ACTOR=adamglin0
export GITHUB_TOKEN=ghp_...   # needs write:packages
./gradlew :cmp-webview:publishAllPublicationsToGitHubPackagesRepository
```

## Continuous integration

`.github/workflows/ci.yml` runs on every pull request and on pushes to `main`:

- **Linux (`ubuntu-latest`)**: builds `libcmpwebview.so`, runs `:cmp-webview:desktopTest`, and compiles Android, JS, and WasmJs.
- **macOS (`macos-latest`)**: builds `libcmpwebview.dylib` for `arm64` and `x64`, compiles `iosArm64` and `iosSimulatorArm64`, and runs `:cmp-webview:desktopTest`.
- **Windows (`windows-latest`)**: downloads the Microsoft.Web.WebView2 NuGet SDK, builds `cmpwebview.dll` with the static WebView2 loader, and runs `:cmp-webview:desktopTest`.

## GitHub Release

Pushing a `v*` tag, or running the **Release** workflow manually, builds native desktop libraries on Linux, macOS, and Windows, publishes from `macos-latest` so the Kotlin Archive includes real `iosArm64` and `iosSimulatorArm64` KLIBs, and creates a GitHub Release with:

- `cmp-webview-<version>-maven-repo.tar.gz`
- `cmp-webview-<version>-maven-repo.zip`

```bash
git tag v0.1.0
git push origin v0.1.0
```

You can also download those archives from the [v0.1.0 release](https://github.com/adamglin0/cmp-webview/releases/tag/v0.1.0) and host `repo/` as a Maven repository.

## Desktop native builds

Desktop uses a JNI shim around the OS WebView. Local development builds compile the shim for the current OS and package it into the desktop JAR. Release and CI builds can also pass `-Pcmpwebview.prebuiltNativesDir=...` (or place files under `cmp-webview/build/prebuilt-natives/`) so one `cmp-webview-desktop-*.jar` contains:

- `native/linux-x64/libcmpwebview.so`
- `native/macos-arm64/libcmpwebview.dylib`
- `native/macos-x64/libcmpwebview.dylib`
- `native/windows-x64/cmpwebview.dll`

`NativeWebViewRuntime` loads `linux-<arch>`, `macos-<arch>` (with a `macos-universal` fallback), or `windows-<arch>`.

### Linux (WebKitGTK)

```bash
sudo apt-get install libwebkit2gtk-4.1-dev libgtk-3-dev libx11-dev
cmp-webview/native/linux/build.sh cmp-webview/build/native
```

### macOS (WKWebView)

```bash
cmp-webview/native/macos/build.sh cmp-webview/build/native
```

Requires Xcode command-line tools. iOS and macOS Kotlin/Native targets must be built on a Mac.

### Windows (WebView2)

```bat
set WEBVIEW2_SDK=C:\path\to\Microsoft.Web.WebView2
cmp-webview\native\windows\build.bat cmp-webview\build\native
```

If `WEBVIEW2_SDK` is unset, `build.bat` downloads the pinned Microsoft.Web.WebView2 NuGet package. The Windows DLL statically links `WebView2LoaderStatic.lib`, so machines with the Edge WebView2 Runtime do not need an extra `WebView2Loader.dll`.

## Project layout

```
cmp-webview/          KMP library
  src/commonMain      WebContent, WebSurface, retainWebContent, WebFeature
  src/androidMain     androidx.web + WebView fallback
  src/iosMain         WKWebView
  src/desktopMain     JNI + macOS underlay / SwingPanel host
  src/webMain         iframe engine
  native/             Linux / macOS / Windows shims
sample/               Shared Compose sample (desktop, web, iOS)
sample-android/       Android application
```

## Build and test

```bash
./gradlew :cmp-webview:compileKotlinDesktop :cmp-webview:compileAndroidMain \
  :cmp-webview:compileKotlinJs :cmp-webview:compileKotlinWasmJs \
  :cmp-webview:desktopTest :cmp-webview:testAndroidHostTest \
  :sample:compileKotlinDesktop :sample-android:compileDebugKotlin
```

iOS Kotlin/Native targets compile on macOS. With `kotlin.native.ignoreDisabledTargets=true`, a Linux publish skips those targets, so release publication runs on `macos-latest`. Windows and macOS native shims require those operating systems.

## Toolchain

- Kotlin 2.5.0
- Compose Multiplatform 1.13.0
- Android Gradle Plugin 9.4.1
- Gradle 9.8.1
- `androidx.web:web:1.0.0-alpha02` and `androidx.web:web-compose:1.0.0-alpha02`
- `androidx.compose.runtime:runtime-retain:1.13.1`

Kotlin 2.5.0 is tested with Gradle 8.14–9.8.1 and AGP 8.8.2–9.4.1, so this project uses Gradle 9.8.1 and AGP 9.4.1 rather than newer releases outside that matrix.

## License

This project is licensed under the MIT + NO CLAUDE License (`MITNC-1.0`, SPDX: `LicenseRef-MITNC-1.0`). See [LICENSE](LICENSE).
