// Root-Build. Versionen gemäß kotlin-tooling-metadata.json: Kotlin 2.0.0, Gradle 8.10.2.
plugins {
    id("com.android.application") version "8.6.0" apply false
    id("org.jetbrains.kotlin.android") version "2.0.0" apply false
    id("com.google.devtools.ksp") version "2.0.0-1.0.24" apply false
}

// The versions reach the code as BuildConfig constants, which Kotlin copies into every class using
// them. Its incremental build misses a changed value, so a version change compiles everything.
subprojects {
    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
        for (name in listOf("appVersion", "appVersionCode", "serverVersion")) inputs.property(name, project.property(name))
    }
}
