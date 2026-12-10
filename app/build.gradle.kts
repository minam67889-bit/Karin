plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// Native code (llama.cpp + the TDLib bridge) is built only when asked for: `-Pkarin.native=true`.
// A Kotlin-only check must not need the NDK — that is the difference between a 3-minute loop and a
// 12-minute one (D-070).
val buildNative = (providers.gradleProperty("karin.native").orNull ?: "false").toBoolean()

android {
    namespace = "app.karin"
    compileSdk = 35

    defaultConfig {
        applicationId = "app.karin"
        minSdk = 31                     // ADR-0017: Pura 70 / EMUI 14.2 is API 31
        targetSdk = 35
        versionCode = 1
        versionName = "0.1.0-m1"
        vectorDrawables { useSupportLibrary = true }
        ndk { abiFilters += "arm64-v8a" }   // the only ABI the Pura 70 has (ADR-0017)
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".dev"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    buildFeatures { compose = true; buildConfig = true }

    // Off by default: a Kotlin-only check must not need the NDK, otherwise every compile iteration
    // costs an NDK install (D-070). The release build passes -Pkarin.native=true.
    if (buildNative) {
        ndkVersion = "27.0.12077973"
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
    packaging { resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}") }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation(project(":core-common"))
    implementation(project(":core-domain"))
    implementation(project(":core-crypto"))
    implementation(project(":core-data"))
    implementation(project(":core-data-search"))
    implementation(project(":core-data-vector"))
    implementation(project(":core-pipeline"))
    implementation(project(":core-platform"))
    implementation(project(":engine-llm"))
    implementation(project(":engine-speech"))
    implementation(project(":engine-embed"))
    implementation(project(":memory"))
    implementation(project(":agent"))
    implementation(project(":sync-telegram"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    debugImplementation(libs.compose.ui.tooling)

    testImplementation(libs.junit)
}
