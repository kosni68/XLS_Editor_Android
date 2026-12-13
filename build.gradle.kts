plugins {
    alias(libs.plugins.android.application) apply false
    // AGP 9 compiles the Android module's Kotlin itself ("built-in Kotlin"); the Kotlin JVM
    // plugin is used by the :core module and pins the compiler version.
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.compose) apply false
}
