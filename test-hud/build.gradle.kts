plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.syspulse.testhud"
    compileSdk = 37
    buildToolsVersion = "36.0.0"

    // Same pinned key as SysPulse so updates never hit signature mismatch.
    signingConfigs {
        getByName("debug") {
            storeFile = rootProject.file("app/debug.keystore")
            storePassword = "syspulse2026"
            keyAlias = "syspulse_debug"
            keyPassword = "syspulse2026"
        }
    }

    defaultConfig {
        applicationId = "com.syspulse.testhud"
        minSdk = 29
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}
