import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// The release key lives outside the project. Without it, builds are signed with your own debug key.
val releaseKey = Properties().apply {
    File(System.getProperty("user.home"), ".config/flipside/signing.properties").takeIf { it.exists() }?.inputStream()?.use(::load)
}

android {
    namespace = "app.rerun.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "app.rerun.tv"
        minSdk = 23
        targetSdk = 36
        versionCode = 7
        versionName = "1.6"
    }

    signingConfigs {
        if (releaseKey.isNotEmpty()) create("release") {
            storeFile = file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("storePassword")
        }
    }

    buildTypes {
        release {
            // R8 shrinks and optimizes the code; together with the baseline profile this is
            // most of the speed difference between debug and release on a streaming box.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2026.05.01")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.animation:animation")

    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")

    val media3 = "1.10.1"
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-exoplayer-hls:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    // Installs the baseline profile at install time so the guide is compiled ahead of time.
    implementation("androidx.profileinstaller:profileinstaller:1.4.1")

    implementation("com.squareup.okhttp3:okhttp:5.4.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.4.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.4.0")

    constraints {
        // media3 asks for 33.3.1, which has GHSA-xxph-c9ww-hj94. Not reachable from this app, but free to fix.
        implementation("com.google.guava:guava:33.7.2-android")
    }

    testImplementation("junit:junit:4.13.2")
}
