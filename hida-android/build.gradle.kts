// Top-level build file. Same toolchain as another app by the same developer (Gradle, AGP, Kotlin, Compose BOM).
buildscript {
    dependencies {
        // AGP 9 compiles Kotlin itself; the Kotlin Gradle plugin on the build classpath sets the version.
        classpath(libs.kotlin.gradle.plugin)
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
