// Android Gradle plugin 9 compiles Kotlin itself (no kotlin-android plugin); the compiler version comes
// from the Kotlin Gradle plugin on this classpath. All versions: gradle/libs.versions.toml.
buildscript {
    dependencies { classpath(libs.kotlin.gradle.plugin) }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.kotlin.parcelize) apply false
    alias(libs.plugins.ksp) apply false
}

// The versions reach the code as BuildConfig constants, which Kotlin copies into every class using
// them. Its incremental build misses a changed value, so a version change compiles everything.
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        for (name in listOf("appVersion", "appVersionCode", "serverVersion")) inputs.property(name, project.property(name))
    }
}
