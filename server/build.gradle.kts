// On-device server (assets/server_v<serverVersion>.jar, see gradle.properties): an APK started on the TV via `app_process`.
// Reconstructed from the original server_v1.1.0.jar (com.jcapps.adbserver 1.1.0, versionCode 2).
plugins {
    alias(libs.plugins.android.application)
}

android {
    namespace = "com.jcapps.adbserver"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.jcapps.adbserver"
        minSdk = 21
        targetSdk = 35
        versionCode = 2
        versionName = property("serverVersion") as String
    }
    buildFeatures { buildConfig = true } // VERSION_NAME, see SharedServer
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug") // app_process ignores the signature
        }
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}

dependencies {
    implementation(libs.androidasync)   // AsyncHttpServer (HTTP API)
    implementation(libs.gson)             // "GSON (2.11.0)" strings
    implementation(libs.minimalftp)              // FTP server for /ftp/start (RECON-UNSURE: library identity)
}
