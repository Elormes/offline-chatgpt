plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.elormes.offlinechat"
    compileSdk = 35
    ndkVersion = "27.2.12479018"

    defaultConfig {
        applicationId = "com.elormes.offlinechat"
        minSdk = 26
        targetSdk = 35
        versionCode = 6
        versionName = "1.5"

        // Phones that can run a 4B model are 64-bit ARM devices.
        ndk {
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DANDROID_STL=c++_shared",
                    "-DLLAMA_CURL=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_NATIVE=OFF",
                    // Faster math on the phone: dot product and half precision.
                    // Every 8 GB phone has these. Remove these two lines if the
                    // app closes at once on an old phone.
                    "-DCMAKE_C_FLAGS=-march=armv8.2-a+dotprod+fp16",
                    "-DCMAKE_CXX_FLAGS=-march=armv8.2-a+dotprod+fp16",
                )
                cppFlags += listOf("-O3", "-fexceptions", "-frtti")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    // The model file must stay uncompressed in the APK. Copying it out then
    // is a plain read instead of a decompression of 2 GB.
    androidResources {
        noCompress += "gguf"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            // Signed with the debug key so the APK installs from the phone.
            // This APK is not for the Play Store.
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}
