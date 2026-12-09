plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17); explicitApi() }
dependencies {
    api(project(":core-common"))
    api(project(":core-domain"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test.junit)
}
