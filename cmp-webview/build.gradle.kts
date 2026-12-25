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
version = "0.1.1"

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

val buildLinuxNativeWebView = tasks.register<Exec>("buildLinuxNativeWebView") {
    group = "native"
    description = "Compile the Linux WebKitGTK JNI shim when development headers are present."
    val script = layout.projectDirectory.file("native/linux/build.sh")
    inputs.dir(layout.projectDirectory.dir("native"))
    outputs.dir(nativeOutDir)
    onlyIf { org.gradle.internal.os.OperatingSystem.current().isLinux }
    commandLine("bash", script.asFile.absolutePath, nativeOutDir.get().asFile.absolutePath)
}

val copyLinuxNativeWebView = tasks.register<Copy>("copyLinuxNativeWebView") {
    dependsOn(buildLinuxNativeWebView)
    from(nativeOutDir)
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
    dependsOn(copyLinuxNativeWebView)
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
                    name.set("MIT + No Capture License (MITNC-1.1)")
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
