plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.dxnz.wontbescamsunged"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dxnz.wontbescamsunged"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        // CI exports VERSION_NAME (the tag without its v, or dev.<run>).
        versionName = System.getenv("VERSION_NAME") ?: "1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    kotlinOptions {
        jvmTarget = "11"
    }

    buildFeatures {
        compose = true
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.10"
    }

    sourceSets {
        // Explicit so the Kotlin source root is obvious and never silently empty.
        named("main") {
            java.srcDir("src/main/kotlin")
        }
    }
}

dependencies {
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.activity.compose)
    // Xposed API stubs for compile time only — must NOT be packaged into
    // classes.dex, otherwise they shadow the real API and LSPosed rejects
    // the module.
    compileOnly(files("$rootDir/build/stubs.jar"))
}
