plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.luna.app"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.luna.app"
        minSdk = 31
        targetSdk = 35
        versionCode = 17
        versionName = "0.8.2"
    }
    signingConfigs {
        getByName("debug") {
            storeFile = file("luna.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
