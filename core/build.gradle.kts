import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    `java-library`
    // Scenario shared by the JVM tests and the on-device tests of the app.
    `java-test-fixtures`
    alias(libs.plugins.kotlin.jvm)
}

// Java 17 bytecode: readable by the Android app as well as by a desktop JVM.
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(libs.poi)
    api(libs.poi.ooxml)
    // Android has no javax.xml.stream: XSSF classes refer to it (exception types,
    // signatures) even on the paths that never use StAX, so the interfaces must exist.
    runtimeOnly(libs.stax.api)

    testFixturesImplementation(libs.junit)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.junit)
}
