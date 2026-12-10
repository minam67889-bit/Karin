import java.util.Base64
import java.util.Properties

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

/**
 * Release signing (D-071). The key is stable for the life of the app — Android accepts an update only
 * from the certificate that signed the previous version, so losing it ends the product.
 *
 * Order: CI secrets (environment) → local `signing/keystore.properties` (git-ignored) → none.
 * The repository is public, so nothing here may contain a key or a password.
 */
val signingProps = Properties().apply {
    val file = rootProject.file("signing/keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun signingValue(env: String, prop: String): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() } ?: signingProps.getProperty(prop)?.takeIf { it.isNotBlank() }

val keystoreFile: File? = run {
    val embedded = System.getenv("KARIN_KEYSTORE_BASE64")
    if (!embedded.isNullOrBlank()) {
        val out = layout.buildDirectory.file("signing/release.p12").get().asFile
        out.parentFile.mkdirs()
        out.writeBytes(Base64.getDecoder().decode(embedded))
        out
    } else {
        signingProps.getProperty("storeFile")?.let { rootProject.file(it) }?.takeIf { it.exists() }
    }
}
val keystorePassword = signingValue("KARIN_KEYSTORE_PASSWORD", "storePassword")
val keyPasswordValue = signingValue("KARIN_KEY_PASSWORD", "keyPassword")
val keyAliasValue = signingValue("KARIN_KEY_ALIAS", "keyAlias") ?: "karin"
val canSignRelease = keystoreFile != null && keystorePassword != null && keyPasswordValue != null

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

    signingConfigs {
        if (canSignRelease) {
            create("release") {
                storeFile = keystoreFile
                storePassword = keystorePassword
                keyAlias = keyAliasValue
                keyPassword = keyPasswordValue
                storeType = signingProps.getProperty("storeType") ?: "PKCS12"
                enableV1Signing = false   // minSdk 31: v2/v3 only, no jar signing needed
                enableV2Signing = true
                enableV3Signing = true
            }
        }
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
            if (canSignRelease) signingConfig = signingConfigs.getByName("release")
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
