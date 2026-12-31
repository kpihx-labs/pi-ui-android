plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.piui.app"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.piui.app"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "1.3.2"
        buildConfigField("String", "STUDIO_URL", "\"https://ui.kpihx-labs.com\"")
    }

    buildFeatures {
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }
}

// Pure Android framework + Kotlin stdlib. No third-party dependencies.
