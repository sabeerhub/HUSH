import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

// The Presage API key is never committed. Local builds read it from
// local.properties (PRESAGE_API_KEY=...). CI reads it from the
// PRESAGE_API_KEY environment variable, which GitHub Actions fills from a
// private repository secret. With no key the app still builds and shows a
// clear setup state instead of starting the SDK.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val presageApiKey: String =
    System.getenv("PRESAGE_API_KEY")
        ?: localProperties.getProperty("PRESAGE_API_KEY")
        ?: ""

android {
    namespace = "com.sabeer.stagecalm"
    // Presage docs require compileSdk 36.1 or later for SmartSpectra 3.5.0.
    compileSdk {
        version = release(36) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.sabeer.stagecalm"
        minSdk = 28
        targetSdk = 36
        versionCode = 1
        versionName = "0.1.0"

        // Small APK for low-storage phones: ship arm64 only.
        ndk {
            abiFilters += "arm64-v8a"
        }

        buildConfigField("String", "PRESAGE_API_KEY", "\"$presageApiKey\"")
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {
    // Versions for activity, core, lifecycle, camera and SmartSpectra follow
    // the official Presage Android API-key quickstart (checked 2026-12-21).
    implementation("androidx.activity:activity-ktx:1.8.1")
    implementation("androidx.activity:activity-compose:1.8.1")
    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.camera:camera-view:1.6.0")

    implementation(platform("androidx.compose:compose-bom:2025.06.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")

    implementation("com.presagetech:smartspectra:3.5.0")

    testImplementation("junit:junit:4.13.2")
}
