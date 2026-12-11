import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // kotlin.android is no longer needed — AGP 9.0 has built-in Kotlin support.
    // alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

// Every CI build gets a higher version number, so Android accepts it as an update.
val buildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 1

android {
    namespace   = "com.kittenml.kittentts"
    compileSdk  = 36

    defaultConfig {
        applicationId   = "com.kittenml.kokororeader"
        minSdk          = 24
        targetSdk       = 36
        versionCode     = 100 + buildNumber
        versionName     = "2.$buildNumber"

        // Only build the arm64-v8a ABI — the one our build script targets.
        // Remove this filter if you add x86_64 / armeabi-v7a slices later.
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    // One fixed signing key for every build. Android only installs an APK over an existing app when both are signed
    // with the same key; CI would otherwise invent a new random key each time, forcing an uninstall first.
    // This key is for personal sideloading only (it is public in the repository).
    signingConfigs {
        create("shared") {
            storeFile = rootProject.file("ci/kokoro-reader.jks")
            storePassword = "kokororeader"
            keyAlias = "reader"
            keyPassword = "kokororeader"
        }
    }

    buildTypes {
        debug {
            signingConfig = signingConfigs.getByName("shared")
        }
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // New compilerOptions DSL — replaces the deprecated kotlinOptions block.
    kotlin {
        compilerOptions {
            jvmTarget = JvmTarget.JVM_17
        }
    }

    buildFeatures {
        compose = true
    }

    // The voice model is a large, already-compact file: store it as-is so it is not compressed twice.
    androidResources {
        noCompress += listOf("zip", "onnx", "bin")
    }

    // jniLibs default is src/main/jniLibs — AGP 9 picks it up automatically.
    // assets default is src/main/assets — same.
}


dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.compose.ui.tooling)
}
