plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.maestrotap" // Ensure this matches your package name
    compileSdk = 34 // Or your target SDK version

    defaultConfig {
        applicationId = "com.example.maestrotap" // Ensure this matches your package name
        minSdk = 26 // <-- Updated value to fix adaptive icon error
        targetSdk = 34 // Or your target SDK version
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17 // Match your project's Java version
        targetCompatibility = JavaVersion.VERSION_17 // Match your project's Java version
    }

    kotlin {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) // Match your project's JVM target
        }
    }

    buildFeatures {
        // Enable features if needed, e.g., viewBinding or compose
        // viewBinding = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

dependencies {

    implementation("androidx.core:core-ktx:1.12.0") // Example core library
    implementation("androidx.appcompat:appcompat:1.6.1") // Example appcompat library
    implementation("androidx.constraintlayout:constraintlayout:2.1.4") // Example layout library
    implementation("androidx.recyclerview:recyclerview:1.3.1") // For RecyclerView

    // Material library for RangeSlider
    implementation("com.google.android.material:material:1.11.0") // Or latest version

    // Required for MediaSessionCompat, PlaybackStateCompat, MediaButtonReceiver
    implementation("androidx.media:media:1.7.0")

    // Required for JSON parsing in AppHelpers.kt
    implementation("org.json:json:20231013") // Or latest version

    // Google Play Billing Library
    implementation("com.android.billingclient:billing-ktx:6.2.1")

    // Add other dependencies your project uses (e.g., lifecycle, testing)
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}