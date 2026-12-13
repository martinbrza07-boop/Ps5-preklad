plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "sk.ps5preklad"
    compileSdk = 34

    defaultConfig {
        applicationId = "sk.ps5preklad"
        minSdk = 29
        targetSdk = 34
        versionCode = 40
        versionName = "1.12.0"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static", "-DCMAKE_POLICY_VERSION_MINIMUM=3.5")
            }
        }
    }

    ndkVersion = System.getenv("NDK_VERSION") ?: "27.2.12479018"

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = System.getenv("CMAKE_VERSION_SDK") ?: "3.22.1"
        }
    }

    // Pevný kľúč, aby sa nové verzie dali nainštalovať cez starú bez odinštalovania.
    signingConfigs {
        getByName("debug") {
            storeFile = file("debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    buildTypes {
        getByName("debug") {
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    // Aplikácia pre TV sa pribalí do telefónu – TV si z neho načíta vždy najnovšiu verziu.
    sourceSets["main"].assets.srcDir("../../webos")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    implementation("com.google.mlkit:text-recognition:16.0.1")
    implementation("com.google.mlkit:translate:17.0.3")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
}
