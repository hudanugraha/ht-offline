import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    // Render layar Compose ke PNG di komputer (tanpa HP/emulator), untuk screenshot README.
    id("app.cash.paparazzi")
}

android {
    namespace = "id.ht.offline"
    compileSdk = 36

    defaultConfig {
        applicationId = "id.ht.offline"
        // Android 10+: encoder Opus bawaan (MediaCodec) baru tersedia mulai API 29.
        minSdk = 29
        targetSdk = 36
        versionCode = 2
        versionName = "0.2-prototype"
    }

    buildTypes {
        release {
            // Dikecilkan R8 supaya APK rilis ringan diunduh.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Prototipe: ditandatangani kunci debug supaya bisa langsung dipasang.
            // Ganti dengan kunci rilis sendiri sebelum disebar luas.
            signingConfig = signingConfigs.getByName("debug")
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

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2025.08.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    // Play Services membawa Fragment lama; versi ini dibutuhkan agar permintaan izin berjalan benar.
    implementation("androidx.fragment:fragment-ktx:1.8.8")

    implementation("com.google.android.gms:play-services-nearby:19.3.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.10.2")

    // Kompres video chat (maks 30 detik, 360p) sebelum dikirim.
    implementation("androidx.media3:media3-transformer:1.8.0")
    implementation("androidx.media3:media3-effect:1.8.0")
    implementation("androidx.media3:media3-common:1.8.0")
}
