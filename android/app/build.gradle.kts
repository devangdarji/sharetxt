plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.sharenote.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sharenote.app"
        minSdk = 24
        targetSdk = 35
        versionCode = 2
        versionName = "2.0"

        val workspaceId = (System.getenv("WORKSPACE_ID") ?: "").replace("\"", "\\\"")
        buildConfigField("String", "WORKSPACE_ID", "\"$workspaceId\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            // Sign release with debug key for effortless sideloading when no custom keystore is configured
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

    buildFeatures {
        buildConfig = true
    }
}
