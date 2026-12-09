// Karin — module graph per docs/MODULE_BOUNDARIES.md
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "karin"

include(
    ":app",

    // domain / shared
    ":core-common",
    ":core-domain",

    // infrastructure
    ":core-crypto",
    ":core-data",
    ":core-data-search",
    ":core-data-vector",
    ":core-pipeline",
    ":core-platform",

    // engines
    ":engine-llm",
    ":engine-embed",
    ":engine-speech",

    // product logic
    ":memory",
    ":agent",
    ":sync-telegram",
)
