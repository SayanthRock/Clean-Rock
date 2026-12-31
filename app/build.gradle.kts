plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "dev.sayanthrock.cleanrock"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.sayanthrock.cleanrock"
        minSdk = 29
        targetSdk = 35
        versionCode = 4
        versionName = "1.1.0"
    }

    // Local test keystore (not in git). Without it, CI falls back to the
    // debug key so the APK still builds and installs for testing.
    val testKeystore = file("../debug.keystore")
    signingConfigs {
        if (testKeystore.exists()) create("testRelease") {
            // Same test key that signed 1.0.1, so 1.0.2 installs as an update.
            // Owner must replace with a real keystore before publishing.
            storeFile = file("../debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }

    buildTypes {
        release {
            signingConfig = if (testKeystore.exists()) signingConfigs.getByName("testRelease") else signingConfigs.getByName("debug")
            isMinifyEnabled = false
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures { compose = true; buildConfig = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    packaging { resources { excludes += "/META-INF/{AL2.0,LGPL2.1}" } }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.core)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
