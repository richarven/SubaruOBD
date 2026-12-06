plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.autoscan.legacyobd"
    compileSdk = 33

   defaultConfig {
    applicationId "com.autoscan.legacyobd"
    minSdkVersion 21       // 最低兼容安卓5.0，完全覆盖8.1
    targetSdkVersion 27    // 目标版本对齐安卓8.1，避免高版本权限兼容问题
    versionCode 1
    versionName "1.0"

    ndk {
        // 同时支持32/64位ARM，适配你的A53 64位CPU
        abiFilters "armeabi-v7a", "arm64-v8a"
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
