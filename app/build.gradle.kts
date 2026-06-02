plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.maestrotap.app" // Ensure this matches your package name
    compileSdk = 35 // Or your target SDK version
    ndkVersion = "28.0.12433515" // NDK r28+ for 16 KB page size support

    defaultConfig {
        applicationId = "com.maestrotap.app" // Ensure this matches your package name
        minSdk = 26 // <-- Updated value to fix adaptive icon error
        targetSdk = 35 // Or your target SDK version
        versionCode = 50
        versionName = "1.0.44"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            ndk {
                debugSymbolLevel = "FULL"
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17 // Match your project's Java version
        targetCompatibility = JavaVersion.VERSION_17 // Match your project's Java version
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
        }
    }

    buildFeatures {
        viewBinding = true
        compose = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    lint {
        disable.add("ManifestResource")
        disable.add("PropertyEscape")
        disable.add("UseAppTint")
        disable.add("MissingTranslation")
        disable.add("CoarseFineLocation")
        disable.add("UnsafeImplicitIntentLaunch")
    }
}

dependencies {

    implementation("com.github.50ButtonsEach:flic2lib-android:2.0.1")
    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.appcompat:appcompat:1.7.0")
    implementation("androidx.constraintlayout:constraintlayout:2.2.0")
    implementation("androidx.recyclerview:recyclerview:1.4.0")

    // Lifecycle dependencies for lifecycleScope
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-service:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    // Material library for RangeSlider
    implementation("com.google.android.material:material:1.12.0")

    // Required for MediaSessionCompat, PlaybackStateCompat, MediaButtonReceiver
    implementation("androidx.media:media:1.7.0")

    // Required for JSON parsing in AppHelpers.kt
    implementation("org.json:json:20240303")

    // Google Play Billing Library
    implementation("com.android.billingclient:billing:8.3.0")
    implementation("com.android.billingclient:billing-ktx:8.3.0")

    // For enableEdgeToEdge()
    implementation("androidx.activity:activity-ktx:1.10.1")

    // Jetpack Compose
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation(platform("androidx.compose:compose-bom:2025.02.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material:material-icons-extended")

    // CameraX - Using 1.4.1+ for 16 KB page size support
    val cameraxVersion = "1.4.1"
    implementation("androidx.camera:camera-core:$cameraxVersion")
    implementation("androidx.camera:camera-camera2:$cameraxVersion")
    implementation("androidx.camera:camera-lifecycle:$cameraxVersion")
    implementation("androidx.camera:camera-view:$cameraxVersion")
    implementation("androidx.camera:camera-extensions:$cameraxVersion")

    // Permissions
    implementation ("com.google.accompanist:accompanist-permissions:0.37.0")

    // Concurrency for CameraX ListenableFuture
    implementation("androidx.concurrent:concurrent-futures-ktx:1.2.0")

    // Google ML Kit for QR Code Scanning - Using 17.3.0 for 16 KB page size support
    implementation("com.google.mlkit:barcode-scanning:17.3.0")
    
    // ZXing for generating QR Codes
    implementation("com.google.zxing:core:3.5.3")


    // Add other dependencies your project uses (e.g., lifecycle, testing)
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}