import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// Offline speech model (Vosk): see downloadVoskModel at the bottom.
val voskModelName = "vosk-model-small-en-us-0.15"
val voskAssetsDir = layout.buildDirectory.dir("generated/vosk-assets")

android {
    namespace = "com.example.samassist"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.example.samassist"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "0.4"

        // The on-device AI (LiteRT-LM) only ships 64-bit ARM code, so that's the only build.
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }

    // A fixed debug key, so every build installs as an update over the previous one.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all { it.systemProperty("roborazzi.test.record", "true") }
        }
    }

    packaging {
        // Native libraries are memory-mapped straight from the APK.
        jniLibs.useLegacyPackaging = false
    }

    // The offline speech model is downloaded at build time (see downloadVoskModel below).
    sourceSets["main"].assets.srcDir(voskAssetsDir)
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// ---- Offline speech model (Vosk) ------------------------------------------------------------
// Downloaded once into build/ rather than committed, and packed into the APK as
// assets/model-en-us. The app unpacks it on first start (Vosk's StorageService checks "uuid").


val downloadVoskModel by tasks.registering {
    val outDir = voskAssetsDir.get().dir("model-en-us").asFile
    val zip = layout.buildDirectory.file("tmp/$voskModelName.zip").get().asFile
    outputs.dir(outDir)
    doLast {
        if (File(outDir, "uuid").readTextOrNull() == voskModelName) return@doLast
        if (!zip.exists()) {
            zip.parentFile.mkdirs()
            uri("https://alphacephei.com/vosk/models/$voskModelName.zip").toURL().openStream().use { input ->
                zip.outputStream().use { input.copyTo(it) }
            }
        }
        project.delete(outDir)
        project.copy {
            from(zipTree(zip))
            eachFile { path = path.substringAfter('/') } // drop the top-level folder
            includeEmptyDirs = false
            into(outDir)
        }
        File(outDir, "uuid").writeText(voskModelName)
    }
}

fun File.readTextOrNull(): String? = if (exists()) readText().trim() else null

tasks.named("preBuild") { dependsOn(downloadVoskModel) }

dependencies {
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("com.google.android.material:material:1.13.0")

    // UI (Jetpack Compose, like ScanIP)
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")

    // On-device AI (Gemma 4 via LiteRT-LM)
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // Offline, continuous speech recognition (no restart beeps)
    implementation("com.alphacephei:vosk-android:0.3.75") {
        exclude(group = "net.java.dev.jna")
    }
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    testImplementation("junit:junit:4.13.2")

    // Screenshots of the screens on the desktop (no phone needed): ./gradlew testDebugUnitTest
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.79.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.79.0")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
