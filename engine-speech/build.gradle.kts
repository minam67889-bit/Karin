plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "app.karin.engine.speech"
    compileSdk = 36
    defaultConfig { minSdk = 31 }
    compileOptions { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
}

dependencies {
    api(project(":core-common"))
    api(project(":core-domain"))
    implementation(libs.kotlinx.coroutines.android)
    // sherpa-onnx AAR is added by scripts/build-speech-aar.sh (pinned tag); see DEPENDENCIES.md §2.2
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
