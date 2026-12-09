plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17); explicitApi() }
dependencies {
    api(project(":core-common")); api(project(":core-domain"))
    implementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.junit); testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}
