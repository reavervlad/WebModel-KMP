import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
    alias(libs.plugins.kotlinSerialization)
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
                // Embedded Chromium for login capture (Android uses the system WebView).
                implementation("dev.datlag:kcef:2025.03.23")
            }
        }
    }
}

// KCEF's jcef POM pins jogamp 2.5.0, which only exists on jogamp.org's
// anti-bot-protected repo; Maven Central hosts 2.6.0. The embedded browser
// uses heavyweight AWT rendering (CefRendering.DEFAULT), so jogamp is a
// runtime-only transitive dependency that never loads in our code path.
configurations.all {
    resolutionStrategy {
        force("org.jogamp.gluegen:gluegen-rt:2.6.0")
        force("org.jogamp.jogl:jogl-all:2.6.0")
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
        versionCode = 4
        versionName = "1.3.0"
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
            packageVersion = "1.3.0"
            description = "Kotlin Multiplatform bridge exposing AI models through OpenAI- and Anthropic-compatible APIs"
            vendor = "WebModel"
            copyright = "© 2026 WebModel-KMP contributors. MIT license."
            licenseFile = rootProject.file("LICENSE")

            // JRE modules bundled via jlink (jdk.crypto.ec keeps HTTPS upstreams working,
            // java.desktop is needed by the Compose UI and the embedded browser)
            modules("java.base", "java.desktop", "java.logging", "java.naming", "jdk.crypto.ec", "jdk.unsupported")

            linux {
                iconFile = rootProject.file("composeApp/src/desktopMain/resources/icon.png")
                debMaintainer = "reavervlad@users.noreply.github.com"
                appCategory = "Network"
                installationPath = "/opt/webmodel-bridge"
            }

            // Keep memory footprint low: single-connection local bridge.
            // add-opens is required by the embedded Chromium browser (KCEF).
            jvmArgs(
                "-Xmx512m",
                "-Dfile.encoding=UTF-8",
                "--add-opens", "java.desktop/sun.awt=ALL-UNNAMED",
                "--add-opens", "java.desktop/java.awt.peer=ALL-UNNAMED",
            )
        }
    }
}
