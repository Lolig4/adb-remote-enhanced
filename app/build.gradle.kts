import java.util.Properties
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod

buildscript {
    dependencies { classpath(libs.zip4j) } // packs the server asset (see packServerAsset)
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.parcelize)
}

/** Server jar file name, derived from serverVersion in gradle.properties. */
val serverJar = "server_v${property("serverVersion")}.jar"

// Release signing from keystore.properties in the project root. Without it, release/qa use the debug key.
val signingProps: Properties? = rootProject.file("keystore.properties").takeIf { it.isFile }
    ?.let { f -> Properties().apply { f.inputStream().use { input -> load(input) } } }

android {
    namespace = "com.jcapps.adbremote"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.jcapps.adbremote"
        // file name of the bundled on-device server (asset, app files dir and TV), see gradle.properties
        buildConfigField("String", "SERVER_JAR", "\"$serverJar\"")
        minSdk = 23
        targetSdk = 35
        versionCode = (property("appVersionCode") as String).toInt()
        versionName = property("appVersion") as String
        ndk { abiFilters += listOf("armeabi-v7a", "arm64-v8a") } // adb-Binary (libfs*.so)
        vectorDrawables { useSupportLibrary = true } // Original enthält keine gerasterten Vektor-PNGs
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    lint {
        abortOnError = false
        checkReleaseBuilds = false
    }

    packaging {
        jniLibs { useLegacyPackaging = true }   // libfs*.so nach nativeLibraryDir entpacken (exec)
    }

    // release signing: see signingProps above
    signingConfigs {
        if (signingProps != null) create("release") {
            storeFile = rootProject.file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            // R8 like the original, but app code is kept as-is (proguard-rules.pro): only libraries
            // are shrunk, then unused resources are removed (isShrinkResources needs minify).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isDebuggable = false             // -> keine 16-KB-Warnung
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        // QA: identical to release plus the in-process DebugBridge from src/qa (crash sweeps via tools/ar.sh)
        create("qa") {
            initWith(getByName("release"))
            matchingFallbacks += listOf("release")
            applicationIdSuffix = ".qa"       // installs next to the original com.jcapps.adbremote
            isMinifyEnabled = false           // test builds without R8: fast incremental builds
            isShrinkResources = false
        }
    }
}

dependencies {
    // Kotlin / Coroutines
    implementation(libs.kotlinx.coroutines.android)

    // AndroidX UI / Core
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)   // installSplashScreen() in MainActivity (SplashScreen.Impl im Original)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.fragment.ktx)
    implementation(libs.androidx.constraintlayout)
    implementation(libs.androidx.coordinatorlayout)
    implementation(libs.androidx.drawerlayout)
    implementation(libs.androidx.recyclerview)
    implementation(libs.androidx.documentfile)    // DocumentFile in den Transfer-Workern (FilesActivity)
    implementation(libs.androidx.viewpager2)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.androidx.preference.ktx)
    implementation(libs.androidx.emoji2)

    // Lifecycle
    implementation(libs.androidx.lifecycle.viewmodel.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)   // ProcessLifecycleOwner (AdbRemoteApp)

    // Room (dao.Fav)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    // WorkManager
    implementation(libs.androidx.work.runtime.ktx)

    // Startup / ProfileInstaller / Window
    implementation(libs.androidx.startup.runtime)
    implementation(libs.androidx.profileinstaller)
    implementation(libs.androidx.window)

    // Custom Tabs / WebKit
    implementation(libs.androidx.browser)
    implementation(libs.androidx.webkit)

    // Material & UI-Extras
    implementation(libs.material)
    implementation(libs.flexbox)
    implementation(libs.lottie)
    implementation(libs.dotsindicator)

    // Google Play
    implementation(libs.play.review)
    implementation(libs.play.oss.licenses)


    // Krypto (adbkey)
    implementation(libs.bouncycastle)

    // HTTP: Retrofit auf OkHttp
    implementation(libs.retrofit)
    implementation(libs.retrofit.converter.gson)
    implementation(libs.gson)              // String "Gson 2.11.0" im Original

    // Bildladen (coil.fetch.*, ViewTarget im Original)
    implementation(libs.coil)
    // Markdown (what_is_new.md / acknowledgement.md; commonmark + Markwon-Plugins)
    implementation(libs.markwon.core)
    implementation(libs.markwon.linkify)      // LinkifyPlugin (C0554 case 0)
    // the server jar is a password-protected zip (AesExtraDataRecord)
    implementation(libs.zip4j)
    // java.nio.file-Backport fuer den FTP-FileSystemProvider (MaterialFiles-Stil)
    implementation(libs.retrofile)
    implementation(libs.okhttp)

    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(libs.commons.net)  // FTP-Client (Original: ftp.FTPFileEntryParser)
    // VENDORED: cgutman AndroidADB (als lokales Modul :adblib ODER JitPack)
    // implementation("com.github.cgutman:AdbLib:<rev>")  // oder project(":adblib")
}

/**
 * The app ships the on-device server as assets/<jarName>: a password-protected zip (password
 * NativeConfig.aes128Key) holding the :server APK, which ServerInstaller unpacks and starts on the
 * TV via app_process.
 */
@CacheableTask
abstract class PackServerAsset : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NONE) abstract val serverApk: RegularFileProperty
    @get:Input abstract val jarName: Property<String>
    @get:OutputDirectory abstract val outputDir: DirectoryProperty

    @TaskAction
    fun pack() {
        val dir = outputDir.get().asFile.apply { deleteRecursively(); mkdirs() }
        val params = ZipParameters().apply {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
            fileNameInZip = jarName.get()
        }
        ZipFile(File(dir, jarName.get()), "y7bK&0lvJh8p1qLU".toCharArray()).use { it.addFile(serverApk.get().asFile, params) }
    }
}

val packServerAsset = tasks.register<PackServerAsset>("packServerAsset") {
    dependsOn(":server:assembleRelease")
    serverApk = rootProject.layout.projectDirectory.file("server/build/outputs/apk/release/server-release.apk")
    jarName = serverJar
}

androidComponents {
    onVariants { it.sources.assets?.addGeneratedSourceDirectory(packServerAsset, PackServerAsset::outputDir) }
}
