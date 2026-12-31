plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "tv.haier.ambilight"
    compileSdk = 35
    defaultConfig {
        applicationId = "tv.haier.ambilight"
        minSdk = 23
        targetSdk = 32
        versionCode = 4
        versionName = "0.4-low-load"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
