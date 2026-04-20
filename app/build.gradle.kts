plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.aiagent"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.example.aiagent"
        minSdk = 26          // Android 8.0 — needed for NotificationManager DND APIs
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // ── ABI filter ──────────────────────────────────────────────────────────
        // Every Android phone for the last decade is arm64-v8a.
        // x86_64 is only used by emulators and a handful of Intel Chromebooks.
        // Dropping it removes ~23 MB from the APK (liblitertlm_jni.so x86_64 copy).
        ndk {
            abiFilters += "arm64-v8a"
        }
    }

    buildTypes {
        release {
            // ── Minify + resource shrinking ──────────────────────────────────────
            // R8 removes unused code (dead libraries, unreachable classes) and
            // shrinkResources removes drawable/layout/string entries that are never
            // referenced.  Together they typically cut DEX size by 30–50 %.
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
        debug {
            // Keep debug builds fast — no minification, but still strip unused ABIs.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }

    // ── Strip debug symbols from release native libs ─────────────────────────
    // The .so files ship with debug symbols by default, inflating them by ~30 %.
    // 'STRIP' removes them for the final APK; full symbols remain in the build
    // tree for crash symbolication if needed.
    packaging {
        jniLibs {
            useLegacyPackaging = false   // use modern compression (API 23+)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }

    tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_1_8)
        }
    }

    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.activity:activity-ktx:1.8.2")
    implementation("androidx.cardview:cardview:1.0.0")

    // LiteRT-LM — Google's on-device LLM runtime (GPU/NPU accelerated)
    // Check https://maven.google.com for the latest stable version before building
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.10.0")

    // Coroutines for async inference
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.0")

    // ViewModel + LiveData + lifecycleScope
    implementation("androidx.lifecycle:lifecycle-viewmodel-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.7.0")
    implementation("androidx.lifecycle:lifecycle-livedata-ktx:2.7.0")

    // Baseline profile installer — proactively installs the ART compiled profile
    // at first app startup so the OS doesn't schedule it as a background job that
    // fires unexpectedly during user interactions.
    implementation("androidx.profileinstaller:profileinstaller:1.3.1")

    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}
