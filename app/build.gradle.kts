plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.tado.goshbolsas"
    compileSdk = 34
    defaultConfig {
        applicationId = "com.tado.goshbolsas"
        minSdk = 24
        targetSdk = 34
        versionCode = 19
        versionName = "0.18"
    }
    signingConfigs {
        create("propia") {
            storeFile = file(System.getenv("KEYSTORE_FILE") ?: "gosh.jks")
            storePassword = System.getenv("KEYSTORE_PASS") ?: "goshbolsas"
            keyAlias = "gosh"
            keyPassword = System.getenv("KEYSTORE_PASS") ?: "goshbolsas"
            enableV1Signing = true
            enableV2Signing = true
            enableV3Signing = true
        }
    }
    buildTypes {
        release { isMinifyEnabled = false; signingConfig = signingConfigs.getByName("propia") }
    }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
}
dependencies { implementation("androidx.core:core-ktx:1.13.1") }
