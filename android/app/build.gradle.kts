import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Signing key: keystore/ in the project root (git-ignored). Without one, the release build is signed with your debug key.
val keystoreDir = rootProject.file("../keystore")
val ksProps = Properties().apply {
    val f = File(keystoreDir, "keystore.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

android {
    namespace = "app.prompter"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "app.prompter"
        minSdk = 29
        targetSdk = 35
        versionCode = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyMMddHH")).toInt()
        versionName = "0.7.0"
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake { arguments += listOf("-DANDROID_STL=c++_shared") }
        }
    }

    signingConfigs {
        if (!ksProps.isEmpty) create("prompter") {
            storeFile = File(keystoreDir, "prompter.jks")
            storePassword = ksProps.getProperty("storePassword")
            keyAlias = ksProps.getProperty("keyAlias")
            keyPassword = ksProps.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            signingConfig = signingConfigs.findByName("prompter") ?: signingConfigs.getByName("debug")
        }
    }

    // The voice model is not in git. Without it the app still builds, but cannot follow a voice.
    if (!rootProject.file("../models/phone-assets/models/voice.bin").exists()) logger.warn("No voice model: run  python tools/get_voice_model.py  first.")
    sourceSets["main"].assets.srcDir(rootProject.file("../models/phone-assets"))

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    // the speech libraries must be real files, so that the right one for the phone can be picked
    packaging {
        jniLibs.useLegacyPackaging = true
        jniLibs.excludes += "**/libparakeet.so"      // another speech model's engine that whisper.cpp builds; not used
    }

    androidResources {
        noCompress += listOf("bin")
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(project(":core"))
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.coroutines.android)
    implementation(libs.serialization.json)
    implementation(libs.nanohttpd)
}
