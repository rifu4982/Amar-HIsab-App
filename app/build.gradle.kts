plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.rifat.amarhisab"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.rifat.amarhisab"
        minSdk = 23
        targetSdk = 34
        versionCode = 16
        versionName = "4.0.1"
    }

    signingConfigs {
        create("release") {
            storeFile = file("signing/amarhisab.jks")
            storePassword = System.getenv("KEYSTORE_PASSWORD") ?: "amarhisab2026"
            keyAlias = System.getenv("KEY_ALIAS") ?: "amarhisab"
            keyPassword = System.getenv("KEY_PASSWORD") ?: "amarhisab2026"
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.getByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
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
}

dependencies {
    // Pure Android framework WebView Activity: zero bloat, ultra-lightweight for 1GB RAM devices
}
