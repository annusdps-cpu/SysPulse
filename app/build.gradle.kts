plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "com.syspulse.monitor"
    // 37 is not usable with AGP 8.11: the platform installs as android-37.0 and
    // AGP only resolves android-37 ("Failed to find target with hash string").
    // 36 is the newest API AGP 8.11 supports; revisit when AGP 9 is available.
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    // Fixed debug key so every build (local or GitHub Actions) has the same signature.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "syspulse2026"
            keyAlias = "syspulse_debug"
            keyPassword = "syspulse2026"
        }
    }

    defaultConfig {
        applicationId = "com.syspulse.monitor"
        minSdk = 29
        targetSdk = 36
        versionCode = 4
        versionName = "3.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildFeatures {
        compose = true
        buildConfig = true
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
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.webkit)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.icons)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    ksp(libs.androidx.room.compiler)

    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.uiautomator)
}

// Copy the built SYSMAIN web bundle (../SYSMAIN/dist) into app assets.
// Run ../scripts/sync-web.sh first; this task only stages an existing build.
val sysmainDist = rootProject.projectDir.parentFile.resolve("SYSMAIN/dist")
tasks.register<Copy>("syncSysmainWeb") {
    onlyIf { sysmainDist.resolve("index.html").exists() }
    from(sysmainDist)
    into(layout.projectDirectory.dir("src/main/assets/sysmain"))
}

tasks.named("preBuild") {
    dependsOn("syncSysmainWeb")
}
