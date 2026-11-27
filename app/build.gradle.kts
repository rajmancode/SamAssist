plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// Offline speech model (Vosk): see downloadVoskModel at the bottom.
val voskModelName = "vosk-model-small-en-us-0.15"
val voskAssetsDir = layout.buildDirectory.dir("generated/vosk-assets")

android {
    namespace = "com.example.samassist"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.samassist"
        minSdk = 26
        targetSdk = 34
        versionCode = 3
        versionName = "0.3"

        // Vosk ships native code; phones are ARM, so leave out the x86 builds (saves ~20 MB).
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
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

    kotlinOptions {
        jvmTarget = "17"
    }

    // The offline speech model is downloaded at build time (see downloadVoskModel below).
    sourceSets["main"].assets.srcDir(voskAssetsDir)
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
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("com.google.android.material:material:1.12.0")

    // Offline, continuous speech recognition (no restart beeps)
    implementation("com.alphacephei:vosk-android:0.3.75") {
        exclude(group = "net.java.dev.jna")
    }
    implementation("net.java.dev.jna:jna:5.18.1@aar")

    testImplementation("junit:junit:4.13.2")
}
