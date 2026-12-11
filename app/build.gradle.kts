plugins {
    id("com.android.application")
}

android {
    namespace = "dev.orbita.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "dev.orbita.tv"
        minSdk = 28
        targetSdk = 36
        versionCode = 2
        versionName = "2.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
