plugins {
    id("com.android.application")
}

android {
    namespace = "com.hidecam.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.hidecam.app"
        minSdk = 33
        targetSdk = 34
        versionCode = 2
        versionName = "2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            vcsInfo.include = false
            // signed by tools/pack.sh after maximum recompression
            signingConfig = null
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { buildConfig = false }
    dependenciesInfo { includeInApk = false; includeInBundle = false }
    packaging {
        dex { useLegacyPackaging = true }
        resources { excludes += setOf("META-INF/**", "**.properties", "**.json") }
    }
    lint { abortOnError = false; checkReleaseBuilds = false }
}
