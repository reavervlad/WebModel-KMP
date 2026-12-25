plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.androidApplication) apply false
    alias(libs.plugins.composeMultiplatform) apply false
    alias(libs.plugins.composeCompiler) apply false
    alias(libs.plugins.kotlinSerialization) apply false
}

// NOTE: jogamp.org's maven repo is behind an anti-bot challenge and serves
// HTML instead of POMs to build tools. jogamp artifacts resolve from Maven
// Central with the version force in composeApp/build.gradle.kts.
