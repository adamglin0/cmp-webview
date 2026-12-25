import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.dokka)
    `maven-publish`
}

group = "dev.cmpwebview"
version = "0.1.4"

kotlin {
    jvm("desktop")

    android {
        namespace = "dev.cmpwebview"
        compileSdk {
            version = release(37) { minorApiLevel = 1 }
        }
        minSdk = 24
        withHostTest {
            isIncludeAndroidResources = true
        }
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    iosArm64()
    iosSimulatorArm64()

    js {
        browser()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    applyDefaultHierarchyTemplate()

    withSourcesJar(publish = true)

    compilerOptions {
        freeCompilerArgs.add("-Xexpect-actual-classes")
    }

    sourceSets {
        commonMain.dependencies {
            api(libs.compose.runtime)
            api(libs.compose.foundation)
            api(libs.compose.ui)
            implementation(libs.androidx.compose.runtime.retain)
            implementation(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.core)
        }
        androidMain.dependencies {
            implementation(libs.androidx.web)
            implementation(libs.androidx.web.compose)
            implementation(libs.androidx.webkit)
            implementation(libs.compose.ui)
            implementation(libs.compose.foundation)
        }
        named("desktopMain") {
            dependencies {
                implementation(libs.compose.ui)
                implementation(libs.compose.foundation)
            }
        }
        named("desktopTest") {
            dependencies {
                implementation(kotlin("test"))
            }
        }
        named("androidHostTest") {
            dependencies {
                implementation(kotlin("test"))
            }
        }
    }
}

tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

val nativeOutDir = layout.buildDirectory.dir("native")
val desktopNativeResources = layout.buildDirectory.dir("generated/nativeResources")
val defaultPrebuiltNativesDir = layout.buildDirectory.dir("prebuilt-natives")
val currentOs = org.gradle.internal.os.OperatingSystem.current()

fun resolveJavaHome(): String {
    val fromEnv = System.getenv("JAVA_HOME")
    if (!fromEnv.isNullOrBlank()) return fromEnv
    return System.getProperty("java.home")
}

fun resolvePrebuiltNativesDir(): File? {
    val fromProperty = (findProperty("cmpwebview.prebuiltNativesDir") as String?)?.trim().orEmpty()
    if (fromProperty.isNotEmpty()) {
        val propertyFile = File(fromProperty)
        if (propertyFile.isAbsolute) {
            return propertyFile
        }
        val fromRoot = rootProject.file(fromProperty)
        if (fromRoot.exists()) {
            return fromRoot
        }
        val fromProject = file(fromProperty)
        if (fromProject.exists()) {
            return fromProject
        }
        return fromRoot
    }
    val fallback = defaultPrebuiltNativesDir.get().asFile
    return fallback.takeIf { it.isDirectory }
}

val buildLinuxNativeWebView = tasks.register<Exec>("buildLinuxNativeWebView") {
    group = "native"
    description = "Compile the Linux WebKitGTK JNI shim when development headers are present."
    val script = layout.projectDirectory.file("native/linux/build.sh")
    inputs.dir(layout.projectDirectory.dir("native"))
    outputs.dir(nativeOutDir)
    onlyIf { currentOs.isLinux }
    environment("JAVA_HOME", resolveJavaHome())
    commandLine("bash", script.asFile.absolutePath, nativeOutDir.get().asFile.absolutePath)
}

val buildMacosNativeWebView = tasks.register<Exec>("buildMacosNativeWebView") {
    group = "native"
    description = "Compile the macOS WKWebView JNI shim for the current architecture."
    val script = layout.projectDirectory.file("native/macos/build.sh")
    inputs.dir(layout.projectDirectory.dir("native"))
    outputs.dir(nativeOutDir)
    onlyIf { currentOs.isMacOsX }
    environment("JAVA_HOME", resolveJavaHome())
    commandLine("bash", script.asFile.absolutePath, nativeOutDir.get().asFile.absolutePath)
}

val buildMacosX64NativeWebView = tasks.register<Exec>("buildMacosX64NativeWebView") {
    group = "native"
    description = "Cross-compile the macOS x64 WKWebView JNI shim (used on Apple Silicon CI)."
    val script = layout.projectDirectory.file("native/macos/build.sh")
    inputs.dir(layout.projectDirectory.dir("native"))
    outputs.dir(nativeOutDir)
    onlyIf {
        currentOs.isMacOsX &&
            (findProperty("cmpwebview.macosX64") == "true" ||
                System.getenv("CMP_WEBVIEW_MAC_X64") == "1")
    }
    environment("JAVA_HOME", resolveJavaHome())
    environment("CMP_WEBVIEW_MAC_ARCH", "x86_64")
    commandLine("bash", script.asFile.absolutePath, nativeOutDir.get().asFile.absolutePath)
}

val buildWindowsNativeWebView = tasks.register<Exec>("buildWindowsNativeWebView") {
    group = "native"
    description = "Compile the Windows WebView2 JNI shim."
    val script = layout.projectDirectory.file("native/windows/build.bat")
    inputs.dir(layout.projectDirectory.dir("native"))
    outputs.dir(nativeOutDir)
    onlyIf { currentOs.isWindows }
    environment("JAVA_HOME", resolveJavaHome())
    commandLine("cmd", "/c", script.asFile.absolutePath, nativeOutDir.get().asFile.absolutePath)
}

val copyDesktopNativeWebView = tasks.register<Copy>("copyDesktopNativeWebView") {
    group = "native"
    description = "Stage locally built and optional prebuilt desktop native libraries into JAR resources."
    dependsOn(
        buildLinuxNativeWebView,
        buildMacosNativeWebView,
        buildMacosX64NativeWebView,
        buildWindowsNativeWebView,
    )
    duplicatesStrategy = DuplicatesStrategy.INCLUDE
    val prebuilt = resolvePrebuiltNativesDir()
    if (prebuilt != null) {
        inputs.dir(prebuilt)
        val nestedNative = File(prebuilt, "native")
        from(if (nestedNative.isDirectory) nestedNative else prebuilt)
    }
    from({
        val dir = nativeOutDir.get().asFile
        if (dir.exists()) dir else files()
    })
    into(desktopNativeResources.map { it.dir("native") })
}

kotlin.sourceSets.named("desktopMain") {
    resources.srcDir(desktopNativeResources)
}

tasks.matching {
    it.name == "desktopProcessResources" ||
        it.name.contains("DesktopProcessResources") ||
        it.name == "compileKotlinDesktop"
}.configureEach {
    dependsOn(copyDesktopNativeWebView)
}

publishing {
    repositories {
        maven {
            name = "projectLocal"
            url = uri(rootProject.layout.buildDirectory.dir("repo"))
        }
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/adamglin0/cmp-webview")
            credentials {
                username = System.getenv("GITHUB_ACTOR")
                password = System.getenv("GITHUB_TOKEN")
            }
        }
    }
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("cmp-webview")
            description.set(
                "Compose Multiplatform WebView library modeled after androidx.web, " +
                    "using each platform's native WebView engine.",
            )
            url.set("https://github.com/adamglin0/cmp-webview")
            licenses {
                license {
                    name.set("MIT + NO CLAUDE License (MITNC-1.0)")
                    url.set("https://github.com/adamglin0/cmp-webview/blob/main/LICENSE")
                }
            }
            developers {
                developer {
                    id.set("cmp-webview")
                    name.set("cmp-webview authors")
                }
            }
            scm {
                url.set("https://github.com/adamglin0/cmp-webview")
                connection.set("scm:git:https://github.com/adamglin0/cmp-webview.git")
                developerConnection.set("scm:git:ssh://git@github.com/adamglin0/cmp-webview.git")
            }
        }
    }
}
