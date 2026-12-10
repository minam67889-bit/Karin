plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

// Native speech code is built only when asked for (-Pkarin.native=true), like engine-llm (D-070).
val buildNative = (providers.gradleProperty("karin.native").orNull ?: "false").toBoolean()

android {
    namespace = "app.karin.engine.speech"
    compileSdk = 35
    defaultConfig { minSdk = 31 }
    if (buildNative) {
        ndkVersion = "27.0.12077973"
        defaultConfig { ndk { abiFilters += listOf("arm64-v8a") } }
        externalNativeBuild { cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" } }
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
