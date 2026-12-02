plugins {
    id("com.android.application")
    id("kotlin-android")
}

android {
    compileSdkVersion = "31"

    defaultConfig {
        applicationId = "com.autoscan.legacyobd"
        minSdkVersion = 26
        targetSdkVersion = 31
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    kotlinOptions {
        jvmTarget = "1.8"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.7.0")
    implementation("androidx.appcompat:appcompat:1.4.1")
    implementation("com.google.android.material:material:1.5.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.3")
    implementation("com.github.PhilJay:MPAndroidChart:v3.1.0")
}
