plugins {
    id("com.android.application") version "8.2.0"
    id("org.jetbrains.kotlin.android") version "1.9.22"
}

android {
    namespace = "com.dxnz.rawprobe"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dxnz.rawprobe"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions { jvmTarget = "11" }

    sourceSets {
        named("main") { java.srcDir("src/main/kotlin") }
    }
}

// Tanpa dependensi eksternal: hanya API framework (camera2, MediaCodec, MediaStore).
dependencies {}
