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

/**
 * `SIGNING_KEY` is the secret the owner stores in GitHub Actions. It is deliberately accepted in the
 * shapes a person might actually paste, because a build that silently produces an unsigned APK is
 * worse than a build that fails:
 *   1. base64 of a PKCS#12 file — passwords then come from the other secrets, or the properties file;
 *   2. base64 of a JSON blob `{"keystore":"<base64>","storePassword":"…","keyPassword":"…","alias":"karin"}`
 *      — one secret is enough, which is what `signing/SIGNING_KEY.txt` contains;
 *   3. base64 of a properties file (the contents of `keystore.properties`, with `storeFileBase64`).
 */
val signingKey = System.getenv("SIGNING_KEY")?.takeIf { it.isNotBlank() }
val embedded = run {
    var p12: ByteArray? = null
    var storePassword: String? = null
    var keyPassword: String? = null
    var alias: String? = null

    fun takeProperties(text: String) {
        val parsed = Properties().apply { load(text.reader()) }
        parsed.getProperty("storeFileBase64")?.takeIf { it.isNotBlank() }?.let {
            p12 = Base64.getDecoder().decode(it.trim())
        }
        storePassword = parsed.getProperty("storePassword")?.takeIf { it.isNotBlank() }
        keyPassword = parsed.getProperty("keyPassword")?.takeIf { it.isNotBlank() }
        alias = parsed.getProperty("keyAlias")?.takeIf { it.isNotBlank() }
    }

    // Local copy: a script-level val is not smart-cast inside the lambda below.
    val key = signingKey
    if (key != null) {
        // A passphrase is often valid base64 too (44 random characters decode to 33 bytes), so the
        // shape has to be checked, not just decodability: a PKCS#12 is an ASN.1 SEQUENCE starting
        // with 0x30 and it is never a few hundred bytes. Getting this wrong produces
        // "DerInputStream.getLength(): lengthTag=55, too big" at packageRelease time.
        val bytes = runCatching { Base64.getDecoder().decode(key.replace(Regex("\\s"), "")) }
            .getOrNull()
            ?.takeIf { it.size > 1_000 && it[0] == 0x30.toByte() }
        val text = bytes?.takeIf { it.isNotEmpty() }?.let { runCatching { String(it, Charsets.UTF_8) }.getOrNull() }
        when {
            // A passphrase is not a keystore: build.yml has already decrypted signing/karin-release.p12
            // with it and written signing/keystore.properties, which this script reads next.
            bytes == null -> logger.lifecycle("SIGNING_KEY is a passphrase, not a keystore blob; using signing/keystore.properties")
            text != null && text.trimStart().startsWith("{") -> {
                // Small hand-rolled field reader: three strings, no dependency on a JSON library in
                // the build script (one more thing that could fail to resolve at configuration time).
                fun field(name: String): String? {
                    val marker = "\"$name\""
                    val at = text.indexOf(marker)
                    if (at < 0) return null
                    val colon = text.indexOf(':', at + marker.length)
                    if (colon < 0) return null
                    val open = text.indexOf('"', colon)
                    if (open < 0) return null
                    val close = text.indexOf('"', open + 1)
                    return if (close > open) text.substring(open + 1, close) else null
                }
                field("keystore")?.let { p12 = runCatching { Base64.getDecoder().decode(it) }.getOrNull() }
                storePassword = field("storePassword")
                keyPassword = field("keyPassword")
                alias = field("alias")
            }
            text != null && text.contains("storePassword=") -> takeProperties(text)
            else -> p12 = bytes
        }
    }
    listOf(p12, storePassword, keyPassword, alias)
}
@Suppress("UNCHECKED_CAST")
val embeddedP12: ByteArray? = embedded[0] as ByteArray?
val embeddedStorePassword: String? = embedded[1] as String?
val embeddedKeyPassword: String? = embedded[2] as String?
val embeddedAlias: String? = embedded[3] as String?

fun signingValue(env: String, prop: String, embeddedValue: String? = null): String? =
    System.getenv(env)?.takeIf { it.isNotBlank() }
        ?: embeddedValue?.takeIf { it.isNotBlank() }
        ?: signingProps.getProperty(prop)?.takeIf { it.isNotBlank() }

val keystoreFile: File? = run {
    if (embeddedP12 != null) {
        val out = layout.buildDirectory.file("signing/release.p12").get().asFile
        out.parentFile.mkdirs()
        out.writeBytes(embeddedP12!!)
        out
    } else {
        signingProps.getProperty("storeFile")?.let { rootProject.file(it) }?.takeIf { it.exists() }
    }
}
val keystorePassword = signingValue("KARIN_KEYSTORE_PASSWORD", "storePassword", embeddedStorePassword)
val keyPasswordValue = signingValue("KARIN_KEY_PASSWORD", "keyPassword", embeddedKeyPassword)
val keyAliasValue = signingValue("KARIN_KEY_ALIAS", "keyAlias", embeddedAlias) ?: "karin"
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
    implementation(libs.androidx.work.runtime)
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
