plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.serialization)
}

// The native library is built only when explicitly requested:
//   ./gradlew :app:assembleDebug -Pkarin.native=true   (needs NDK 27 + CMake 3.22.1)
// CI turns it on after the JVM/Compose build is green. Without it, NativeBridge reports
// "unavailable" and the UI says so, which is the honest state until S-01 lands.
val buildNative = (providers.gradleProperty("karin.native").orNull ?: "false").toBoolean()

android {
    namespace = "app.karin.engine.llm"
    compileSdk = 35
    // Pinned so the build does not depend on whichever NDK the machine happens to have.
    ndkVersion = "27.0.12077973"
    defaultConfig {
        minSdk = 31
        if (buildNative) {
            ndk { abiFilters += listOf("arm64-v8a") }   // ADR-0002: llama.cpp refuses other ABIs
            externalNativeBuild { cmake { cppFlags += listOf("-std=c++17") } }
        }
    }
    if (buildNative) {
        externalNativeBuild {
            cmake {
                path = file("src/main/cpp/CMakeLists.txt")
                version = "3.22.1"
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(project(":core-common"))
    api(project(":core-domain"))
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
