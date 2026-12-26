import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import java.util.Locale

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
}

// ── Playwright driver slimming ─────────────────────────────────────────────
// com.microsoft.playwright:driver-bundle ships the Node.js driver for every
// platform (~200 MB jar, ~620 MB uncompressed). We repackage it keeping only
// the current platform's driver + the DriverJar bootstrap classes, which
// halves the packaged app size. The platform dir matches Playwright's
// DriverJar.platformDir().
val playwrightVersion = "1.57.0"
val playwrightPlatformDir = run {
    val os = System.getProperty("os.name").lowercase(Locale.ROOT)
    val arch = System.getProperty("os.arch").lowercase(Locale.ROOT)
    when {
        os.contains("windows") -> "win32_x64"
        os.contains("linux") && arch == "aarch64" -> "linux-arm64"
        os.contains("linux") -> "linux"
        os.contains("mac") && arch == "aarch64" -> "mac-arm64"
        os.contains("mac") -> "mac"
        else -> "linux"
    }
}
val driverBundleConf = configurations.detachedConfiguration(
    dependencies.create("com.microsoft.playwright:driver-bundle:$playwrightVersion"),
)
val slimPlaywrightDriver = tasks.register<Jar>("slimPlaywrightDriver") {
    archiveFileName.set("driver-bundle-slim.jar")
    destinationDirectory.set(layout.buildDirectory.dir("playwright-driver"))
    from({
        // The bundle's POM also pulls the small `driver` classes jar; we only
        // repackage the fat driver-bundle artifact itself.
        val bundleJar = driverBundleConf.resolve().single { it.name.startsWith("driver-bundle-") }
        zipTree(bundleJar)
    }) {
        // Drop every other platform's node driver; keep class files + this
        // platform's driver/ directory.
        listOf("win32_x64", "mac", "mac-arm64", "linux", "linux-arm64")
            .filter { it != playwrightPlatformDir }
            .forEach { p -> exclude("driver/$p/**") }
    }
}

// Release signing (self-signed key, see composeApp/signing/README.md)
val releaseKeystoreProps: Map<String, String>? = run {
    val f = rootProject.file("composeApp/signing/keystore.properties")
    if (f.exists()) {
        f.readLines()
            .filter { it.contains('=') && !it.startsWith("#") }
            .associate {
                val idx = it.indexOf('=')
                it.substring(0, idx).trim() to it.substring(idx + 1).trim()
            }
            .ifEmpty { null }
    } else {
        null
    }
}

kotlin {
    androidTarget {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }

    jvm("desktop")

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation(compose.components.resources)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
        }

        // Shared JVM code (java.net HTTP server + upstream HTTP client) compiled
        // into BOTH the Android and Desktop targets from one source directory.
        androidMain {
            kotlin.srcDir("src/serverMain/kotlin")
            dependencies {
                implementation(libs.androidx.activity.compose)
            }
        }
        val desktopMain by getting {
            kotlin.srcDir("src/serverMain/kotlin")
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.kotlinx.coroutines.swing)
                // Browser engine for login capture + agent automation (Android
                // uses the system WebView). Playwright manages a persistent
                // Chromium (Chrome-for-Testing) with the full automation API:
                // locators, accessible-tree snapshots, cookies, screenshots.
                // The multi-platform driver bundle is replaced by a
                // current-platform-only repackage (see slimPlaywrightDriver).
                implementation("com.microsoft.playwright:playwright:$playwrightVersion") {
                    exclude(group = "com.microsoft.playwright", module = "driver-bundle")
                }
                implementation(files(layout.buildDirectory.file("playwright-driver/driver-bundle-slim.jar")) {
                    builtBy(slimPlaywrightDriver)
                })
            }
        }
    }
}

android {
    namespace = "com.webmodel.bridge"
    compileSdk = 37
    compileSdkMinor = 2

    defaultConfig {
        applicationId = "com.webmodel.bridge"
        minSdk = 26
        targetSdk = 37
        versionCode = 6
        versionName = "1.5.0"
    }

    val keystorePropsFile = rootProject.file("composeApp/signing/keystore.properties")
    val hasSigning = releaseKeystoreProps != null && keystorePropsFile.exists()

    signingConfigs {
        if (hasSigning) {
            val props = releaseKeystoreProps!!
            create("release") {
                storeFile = rootProject.file(props.getValue("storeFile"))
                storePassword = props.getValue("storePassword")
                keyAlias = props.getValue("keyAlias")
                keyPassword = props.getValue("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            if (hasSigning) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }

    lint {
        // R8 + lintVital on a memory-constrained sandbox risks OOM; lint is not
        // part of the release deliverable. Enable locally if you want it.
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

compose.desktop {
    application {
        mainClass = "com.webmodel.bridge.MainKt"

        buildTypes.release.proguard {
            configurationFiles.from("proguard-desktop.pro")
        }

        nativeDistributions {
            targetFormats(TargetFormat.Deb)

            packageName = "webmodel-bridge"
            packageVersion = "1.5.0"
            description = "Kotlin Multiplatform bridge exposing AI models through OpenAI- and Anthropic-compatible APIs"
            vendor = "WebModel"
            copyright = "© 2026 WebModel-KMP contributors. MIT license."
            licenseFile = rootProject.file("LICENSE")

            // JRE modules bundled via jlink (jdk.crypto.ec keeps HTTPS upstreams
            // working, java.desktop is needed by the Compose UI, jdk.zipfs is
            // required by the Playwright driver's jar extraction)
            modules(
                "java.base", "java.desktop", "java.logging", "java.naming",
                "jdk.crypto.ec", "jdk.unsupported", "jdk.zipfs",
            )

            linux {
                iconFile = rootProject.file("composeApp/src/desktopMain/resources/icon.png")
                debMaintainer = "reavervlad@users.noreply.github.com"
                appCategory = "Network"
                installationPath = "/opt/webmodel-bridge"
            }

            // Keep memory footprint low: single-connection local bridge. The
            // Playwright browser runs in its own OS process with its own heap.
            jvmArgs(
                "-Xmx512m",
                "-Dfile.encoding=UTF-8",
            )
        }
    }
}
