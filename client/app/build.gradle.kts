import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "it.filmografo.tv"
    compileSdk = 36

    defaultConfig {
        applicationId = "it.filmografo.tv"
        minSdk = 30 // Shield TV runs Android 11
        targetSdk = 36
        versionCode = 28
        versionName = "1.10.3"
        ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") } // Shield TV
    }

    buildTypes {
        release {
            // R8 makes Compose noticeably smoother on the Shield.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Sideloaded personal app: sign release builds with the local debug key.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // JVM unit tests (TrackRules): Media3's Format calls android.text.TextUtils, which the stub android.jar
    // only provides when stubs return default values.
    testOptions { unitTests.isReturnDefaultValues = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures { compose = true }

    lint {
        disable += "UnsafeOptInUsageError"
        checkReleaseBuilds = false
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        // Media3 renderer/decoder hooks are marked @UnstableApi; we pin the version, so opting in is fine.
        optIn.add("androidx.media3.common.util.UnstableApi")
        optIn.add("androidx.tv.material3.ExperimentalTvMaterial3Api")
        optIn.add("androidx.compose.ui.text.ExperimentalTextApi")
    }
}

val media3 = "1.9.4"

dependencies {
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.tv:tv-material:1.0.1")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.core:core-ktx:1.17.0")

    // Playback: hardware decoders + bitstream passthrough; FFmpeg only as an on-device audio fallback.
    implementation("androidx.media3:media3-exoplayer:$media3")
    implementation("androidx.media3:media3-ui:$media3")
    implementation("androidx.media3:media3-datasource-okhttp:$media3")
    implementation("org.jellyfin.media3:media3-ffmpeg-decoder:1.9.0+1")

    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("io.coil-kt.coil3:coil-compose:3.3.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    testImplementation("junit:junit:4.13.2")
}
