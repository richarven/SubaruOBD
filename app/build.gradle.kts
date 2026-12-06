plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.autoscan.legacyobd"
    compileSdk = 33

   defaultConfig {
    applicationId = "com.autoscan.legacyobd"
    minSdk = 21
    targetSdk = 27
    versionCode = 1
    versionName = "1.0"

    ndk {
        abiFilters += listOf("armeabi-v7a", "arm64-v8a")
    }
}



    buildTypes {
        release {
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
    implementation("androidx.core:core-ktx:1.9.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.8.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")
}
