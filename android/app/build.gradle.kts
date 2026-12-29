plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.malix.ps3"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.malix.ps3"
        minSdk = 26 // Android 8.0
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"

        // arm64-v8a leva o núcleo em Rust. armeabi-v7a (32 bits) só recebe as telas:
        // o app abre, mas o núcleo fica indisponível nesses aparelhos.
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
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
    implementation("androidx.core:core-ktx:1.13.1")
    // ComponentActivity e a API de seleção de arquivos (Activity Result).
    implementation("androidx.activity:activity-ktx:1.9.2")
    implementation("androidx.recyclerview:recyclerview:1.3.2")
    implementation("androidx.documentfile:documentfile:1.0.1")
}
