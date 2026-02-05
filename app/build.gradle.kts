plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.maestrotap.app" // Ensure this matches your package name
    compileSdk = 35 // Or your target SDK version

    defaultConfig {
        applicationId = "com.maestrotap.app" // Ensure this matches your package name
        minSdk = 26 // <-- Updated value to fix adaptive icon error
        targetSdk = 35 // Or your target SDK version
        versionCode = 24
        versionName = "1.0.17"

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
        viewBinding = true
    }

    bundle {
        language {
            enableSplit = false
        }
    }

    packaging {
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
    implementation("androidx.core:core-ktx:1.12.0") // Example core library
    implementation("androidx.appcompat:appcompat:1.6.1") // Example appcompat library
    implementation("androidx.constraintlayout:constraintlayout:2.1.4") // Example layout library
    implementation("androidx.recyclerview:recyclerview:1.3.1") // For RecyclerView

    // Lifecycle dependencies for lifecycleScope
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.2")
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.8.2")

    // Material library for RangeSlider
    implementation("com.google.android.material:material:1.11.0") // Or latest version

    // Required for MediaSessionCompat, PlaybackStateCompat, MediaButtonReceiver
    implementation("androidx.media:media:1.7.0")

    // Required for JSON parsing in AppHelpers.kt
    implementation("org.json:json:20231013") // Or latest version

    // Google Play Billing Library
    implementation("com.android.billingclient:billing:8.3.0")
    implementation("com.android.billingclient:billing-ktx:8.3.0")

    // For enableEdgeToEdge()
    implementation("androidx.activity:activity-ktx:1.9.0")


    // Add other dependencies your project uses (e.g., lifecycle, testing)
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}