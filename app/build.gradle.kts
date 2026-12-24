plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.pocket.assistant"
    compileSdk = 36

    val ciBuildNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull() ?: 23

    defaultConfig {
        applicationId = "com.pocket.assistant"
        minSdk = 24
        targetSdk = 36
        // Every Actions build is a newer update; local builds retain the base version.
        versionCode = ciBuildNumber.coerceAtLeast(23)
        versionName = "3.0.0"
        // The phone is arm64. One ABI keeps the APK and the build small.
        // Build with -PallAbis to add x86_64 for an emulator test.
        ndk {
            abiFilters += if (project.hasProperty("allAbis")) {
                listOf("arm64-v8a", "x86_64")
            } else {
                listOf("arm64-v8a")
            }
        }
    }

    val updateKeystore = System.getenv("JARVIS_KEYSTORE_PATH")
    signingConfigs {
        if (!updateKeystore.isNullOrBlank()) {
            create("jarvisUpdate") {
                storeFile = file(updateKeystore)
                storePassword = System.getenv("JARVIS_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("JARVIS_KEY_ALIAS")
                keyPassword = System.getenv("JARVIS_KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // A repository secret keeps update signatures stable. Debug is only a fallback.
            signingConfig = if (!updateKeystore.isNullOrBlank()) {
                signingConfigs.getByName("jarvisUpdate")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    // These versions work with Android Gradle Plugin 8.13 and compileSdk 36.
    // Newer Compose and AndroidX releases need AGP 9 and compileSdk 37.
    implementation("androidx.compose.ui:ui:1.11.0")
    implementation("androidx.compose.animation:animation:1.11.0")
    implementation("androidx.compose.foundation:foundation:1.11.0")
    implementation("androidx.compose.material3:material3:1.4.0")

    implementation("androidx.activity:activity-compose:1.11.0")
    implementation("androidx.core:core-ktx:1.17.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.10.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.10.0")
    // Lets the app ask a music app's media service to search and play a song.
    implementation("androidx.media:media:1.7.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.11.0")

    // On-device model runtime (Gemma 4 E2B and friends, CPU or GPU).
    // 0.20.1 can read the external weights in the Gemma 4 E2B file.
    implementation("com.google.ai.edge.litertlm:litertlm-android:0.20.1")
    // The LiteRT library asks for a very old fragment. This newer one keeps lint happy.
    implementation("androidx.fragment:fragment:1.8.9")

    testImplementation("junit:junit:4.13.2")
    // Android ships org.json. This copy lets the unit tests read it on the JVM.
    testImplementation("org.json:json:20240303")
}
