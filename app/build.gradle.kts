plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

android {
    namespace = "com.store.autopost"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.store.autopost"
        minSdk = 29
        targetSdk = 34                      // Android 14 (Xiaomi Pad 6)
        versionCode = 1
        versionName = "0.1.0"

        ndk { abiFilters += "arm64-v8a" }   // Snapdragon 870 = arm64 only
        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DGGML_NATIVE=OFF",                       // cross-compiling
                    "-DGGML_OPENMP=OFF",
                    "-DLLAMA_CURL=OFF",
                    // Cortex-A77 (SD870): ARMv8.2 + dotprod + fp16. No i8mm/SVE.
                    "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16",
                )
            }
        }
    }
    externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }

    buildTypes { release { isMinifyEnabled = false } }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
    kotlinOptions { jvmTarget = "17" }
    buildFeatures { compose = true }
    packaging { jniLibs { useLegacyPackaging = true } }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.activity:activity-compose:1.9.3")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")

    implementation("androidx.webkit:webkit:1.12.1")                 // WebMessageListener + document-start scripts
    implementation("androidx.security:security-crypto:1.1.0-alpha06") // Bot token storage
    implementation("com.squareup.okhttp3:okhttp:4.12.0")            // Telegram Bot API
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.9.0")
    implementation("com.google.mlkit:text-recognition:16.0.1")      // bundled Latin model (no Arabic support!)

    testImplementation("junit:junit:4.13.2")
}
